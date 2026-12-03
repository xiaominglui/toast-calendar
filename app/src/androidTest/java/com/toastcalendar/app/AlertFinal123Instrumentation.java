package com.toastcalendar.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.Instrumentation;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.UiAutomation;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.util.Base64;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import java.util.HashSet;
import java.util.Set;

/**
 * Framework-only verification of the final minified 1.2.3 APK. Synthetic orders use
 * AUTO/30, with the real event thirty minutes after the near-future system alarm.
 * No app/Kotlin classes are referenced: R8 can rename them freely.
 *
 * Modes: prepare (code 19 before upgrade or code 20); prelaunch (read-only old flag
 * preservation check before first upgraded Main); permissions (read-only verification
 * after native UI authorization);
 * mark-stale; check; cleanup. Only the three exact, phase-recorded IDs may be mutated,
 * apart from restoring the original ordering positions renumbered by the test's real
 * editor Save. Their IDs, logical order and every other field must remain identical.
 * No permission preference is changed during prepare: old permission history must
 * come from real UI actions. The permissionAttempted test argument is rejected.
 * Cleanup restores the complete alerts_ui/alerts_state preferences captured before
 * the experiment, and reconstructs their original single future wake if present.
 */
public final class AlertFinal123Instrumentation extends Instrumentation {
    private static final String PACKAGE = "com.toastcalendar.nativeapp";
    private static final String PREFIX = "verification-alert-123-";
    private static final String CHANNEL = "order_reminders";
    private static final String WAKE_ACTION = "com.toastcalendar.app.ALERT_WAKE";
    private Bundle arguments;
    private String mode;
    private File directory;
    private File phaseFile;
    private final StringBuilder report = new StringBuilder();

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        arguments = args == null ? new Bundle() : new Bundle(args);
        start();
    }

    @Override public void onStart() {
        mode = arguments.getString("mode", "check");
        try {
            guard();
            directory = new File(getTargetContext().getExternalFilesDir(null), "verification-1.2.3/notifications");
            check(directory.isDirectory() || directory.mkdirs(), "Cannot create notification report directory");
            phaseFile = new File(directory, "alert-final-phase.json");
            AccessibilityServiceInfo service = getUiAutomation().getServiceInfo();
            service.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
            getUiAutomation().setServiceInfo(service);
            switch (mode) {
                case "prepare": prepare(); break;
                case "prelaunch": verifyPrelaunch(); break;
                case "permissions": verifyPermissionsAndQueue(); break;
                case "diagnose": try (SQLiteDatabase db = database(false)) { assertOriginalDatabase(db, phase()); } break;
                case "mark-stale": markStale(); break;
                case "check": verifyNotificationsAndTap(); break;
                case "cleanup": cleanup(); break;
                default: throw new IllegalArgumentException("Use prepare, prelaunch, permissions, mark-stale, check or cleanup");
            }
            writeReport(mode);
            finishWith(Activity.RESULT_OK);
        } catch (Throwable failure) {
            report.append("FAIL: ").append(android.util.Log.getStackTraceString(failure)).append('\n');
            if (directory != null) {
                try { writeReport(mode); } catch (Throwable ignored) { }
                try { screenshot("alert-final-" + mode + "-failure"); } catch (Throwable ignored) { }
                try { write("alert-final-" + mode + "-windows.txt", dumpWindows()); } catch (Throwable ignored) { }
            }
            finishWith(Activity.RESULT_CANCELED);
        }
    }

    private void guard() throws Exception {
        String fingerprint = Build.FINGERPRINT.toLowerCase(Locale.ROOT);
        check((fingerprint.contains("generic") || fingerprint.contains("emulator") || fingerprint.contains("emu64") || fingerprint.contains("sdk_gphone"))
            && ("ranchu".equals(Build.HARDWARE) || "goldfish".equals(Build.HARDWARE)), "Notification probe is restricted to an Android emulator");
        check(PACKAGE.equals(getTargetContext().getPackageName()), "Unexpected target package");
        check(Build.VERSION.SDK_INT >= 31 && Build.VERSION.SDK_INT <= 36, "This regression is bounded to Android 12 through Android 16");
        PackageInfo info = getTargetContext().getPackageManager().getPackageInfo(PACKAGE, 0);
        long version = Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
        boolean preparingOnSource = "prepare".equals(mode) && version == 19L;
        check((version == 20L || preparingOnSource) && (info.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0,
            "Notification probe requires final non-debuggable 1.2.3 versionCode 20, or source code 19 for prepare only");
        check(!arguments.containsKey("permissionAttempted"), "Permission flags must originate from the real old/new app UI; never configure permissionAttempted in this probe");
        File baseline = new File(getTargetContext().getExternalFilesDir(null), "verification/upgrade-1.2.3-before.json");
        check(baseline.isFile(), "Capture source 1.2.2 upgrade baseline first");
        JSONObject snapshot = new JSONObject(new String(Files.readAllBytes(baseline.toPath()), StandardCharsets.UTF_8));
        check(snapshot.getLong("installedVersion") == 19L && snapshot.getJSONObject("database").getInt("userVersion") == 5,
            "Wrong source version/schema baseline");
        try (SQLiteDatabase database = database(false)) { check(database.getVersion() == 5, "Expected unchanged schema 5"); }
    }

    private void prepare() throws Exception {
        if (phaseFile.isFile()) check(phase().optBoolean("cleaned", false), "Cleanup the previous owned experiment before prepare");
        long now = System.currentTimeMillis();
        int delayMinutes = Integer.parseInt(arguments.getString("delayMinutes", "4"));
        check(delayMinutes >= 3 && delayMinutes <= 10, "Use a bounded emulator alarm delay of 3 to 10 minutes");
        long targetMillis = Math.multiplyExact(now / 60_000L + delayMinutes, 60_000L);
        long eventMillis = Math.addExact(targetMillis, 30L * 60_000L);
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        ZonedDateTime event = Instant.ofEpochMilli(eventMillis).atZone(zone);
        int minute = event.getHour() * 60 + event.getMinute();
        String run = Long.toString(now);
        String ordinaryId = PREFIX + run + "-end", repeatingId = PREFIX + run + "-repeat", staleId = PREFIX + run + "-stale";
        JSONObject before;
        try (SQLiteDatabase database = database(false)) {
            check(count(database, "SELECT COUNT(*) FROM tasks WHERE substr(id,1," + PREFIX.length() + ")='" + PREFIX + "'") == 0,
                "Previous owned fixtures remain; cleanup first");
            before = databaseSnapshot(database, null);
        }
        JSONObject phase = new JSONObject().put("format", 1).put("createdAt", now).put("targetMillis", targetMillis).put("eventMillis", eventMillis)
            .put("today", today.toString()).put("zone", zone.getId()).put("originalCount", before.getJSONObject("tasks").getJSONArray("rows").length())
            .put("ordinaryId", ordinaryId).put("repeatId", repeatingId).put("staleId", staleId)
            .put("repeatOccurrenceId", repeatingId + "@repeat:" + today)
            .put("ordinaryTitle", "默认30分钟验证 · 订单 " + run).put("repeatTitle", "默认30分钟验证 · 重复 " + run)
            .put("staleTitle", "默认30分钟验证 · 已完成不提醒 " + run)
            .put("originalDatabase", before).put("originalAlertsUi", snapshotPreferences("alerts_ui"))
            .put("originalAlertsState", snapshotPreferences("alerts_state")).put("cleaned", false);
        // Persist recovery information before making any database mutation.
        Files.write(phaseFile.toPath(), phase.toString(2).getBytes(StandardCharsets.UTF_8));
        try (SQLiteDatabase database = database(true)) {
            long position = count(database, "SELECT COALESCE(MAX(position), -1) FROM tasks") + 1L;
            database.beginTransaction();
            try {
                ContentValues ordinary = base(ordinaryId, phase.getString("ordinaryTitle"), position, now);
                addEnd(ordinary, today, event.toLocalDate(), minute);
                ordinary.put("alert_settings", alertJson());
                database.insertOrThrow("tasks", null, ordinary);
                ContentValues repeating = base(repeatingId, phase.getString("repeatTitle"), position + 1L, now);
                addEnd(repeating, today, event.toLocalDate(), minute);
                repeating.put("repeat_rule", new JSONObject().put("version", 1).put("unit", "DAY").put("interval", 1).put("count", 2).toString());
                repeating.put("alert_settings", alertJson());
                database.insertOrThrow("tasks", null, repeating);
                ContentValues stale = base(staleId, phase.getString("staleTitle"), position + 2L, now);
                addEnd(stale, today, event.toLocalDate(), minute);
                stale.put("alert_settings", alertJson());
                database.insertOrThrow("tasks", null, stale);
                assertOriginalDatabase(database, phase);
                check(count(database, "SELECT COUNT(*) FROM tasks") == phase.getLong("originalCount") + 3L, "Fixture row count mismatch");
                database.setTransactionSuccessful();
            } finally { database.endTransaction(); }
        }
        assertSame("prepare must not modify alerts_ui", phase.getJSONObject("originalAlertsUi"), snapshotPreferences("alerts_ui"));
        assertSame("prepare must not modify scheduler ledger", phase.getJSONObject("originalAlertsState"), snapshotPreferences("alerts_state"));
        write("alert-final-prepare-system-access.json", systemAccess().toString(2));
        report.append("PASS: appended exactly three uniquely owned AUTO/30-minute orders; original 23-column typed order rows, furnace and SQL preferences unchanged; scheduler/UI preferences captured and strictly unchanged; no permission flag configured\n");
        report.append("Alarm target=").append(Instant.ofEpochMilli(targetMillis).atZone(zone)).append("; targetMillis=").append(targetMillis)
            .append("; END event=").append(event).append("; waitMillis=").append(targetMillis - now).append('\n');
        report.append("Host next: if prepared on source code 19, install code 20 without clearing app data; run mode=prelaunch before Main. Launch Main, exercise real notification/exact UI, mode=permissions, HOME, mode=mark-stale, am kill; wait until target then mode=check. Never force-stop after arming.\n");
    }

    private JSONObject systemAccess() throws Exception {
        NotificationManager manager = getTargetContext().getSystemService(NotificationManager.class);
        JSONObject access = new JSONObject().put("sdk", Build.VERSION.SDK_INT)
            .put("runtimeNotificationGranted", Build.VERSION.SDK_INT < 33 || getTargetContext().checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
            .put("appNotificationsEnabled", manager.areNotificationsEnabled())
            .put("exactAlarmsAllowed", Build.VERSION.SDK_INT < 31 || getTargetContext().getSystemService(AlarmManager.class).canScheduleExactAlarms());
        access.put("channelImportance", manager.getNotificationChannel(CHANNEL) == null ? JSONObject.NULL : manager.getNotificationChannel(CHANNEL).getImportance());
        return access;
    }

    /** Execute immediately after APK replacement, before launching Main or pressing Enable. */
    private void verifyPrelaunch() throws Exception {
        JSONObject phase = phase();
        check(!phase.optBoolean("cleaned", false), "Prepare a live experiment before prelaunch");
        assertSame("Upgrade preserved every legacy alerts_ui key before Main", phase.getJSONObject("originalAlertsUi"), snapshotPreferences("alerts_ui"));
        try (SQLiteDatabase database = database(false)) {
            assertOriginalDatabase(database, phase);
            check(count(database, "SELECT COUNT(*) FROM tasks") == phase.getLong("originalCount") + 3L, "Upgrade lost an owned reminder fixture");
        }
        write("alert-final-prelaunch-system-access.json", systemAccess().toString(2));
        write("alert-final-prelaunch-legacy-alerts-ui.json", snapshotPreferences("alerts_ui").toString(2));
        report.append("PASS: APK replacement preserved the actual legacy alerts_ui map exactly; no test reset or request-history injection; all original typed records and three future reminder fixtures remain intact\n");
        report.append("Host next: launch Main once and capture real onboarding/runtime permission UI without opening editor or migration. This read-only mode does not itself prove a prompt was shown.\n");
    }

    private static ContentValues base(String id, String title, long position, long now) {
        ContentValues values = new ContentValues();
        values.put("id", id); values.put("title", title); values.putNull("quantity"); values.putNull("bake"); values.putNull("urgency");
        values.put("guest", "WORK"); values.putNull("deadline"); values.put("notes", "Self-owned emulator default-30-minute notification verification fixture");
        values.putNull("parent_id"); values.put("status", "PENDING"); values.putNull("schedule_date"); values.putNull("start_minute"); values.putNull("end_minute");
        values.put("all_day", 0); values.put("created_at", now); values.putNull("completed_at"); values.put("position", position);
        values.putNull("schedule_end_date"); values.putNull("repeat_rule"); values.putNull("repeat_series_id"); values.putNull("repeat_occurrence_date"); values.put("repeat_cancelled", 0);
        return values;
    }

    private static void addEnd(ContentValues values, LocalDate first, LocalDate last, int minute) {
        values.put("schedule_date", first.toString()); values.put("start_minute", 0); values.put("end_minute", minute);
        if (!first.equals(last)) values.put("schedule_end_date", last.toString());
    }
    private static String alertJson() throws Exception {
        return new JSONObject().put("version", 1).put("dateOnlyMinute", 1439).put("alerts", new JSONArray()
            .put(new JSONObject().put("anchor", "AUTO").put("minutesBefore", 30))).toString();
    }

    private void verifyPermissionsAndQueue() throws Exception {
        JSONObject phase = phase();
        check(System.currentTimeMillis() < phase.getLong("targetMillis"), "Alarm target passed before permission verification");
        NotificationManager notifications = getTargetContext().getSystemService(NotificationManager.class);
        boolean runtime = Build.VERSION.SDK_INT < 33 || getTargetContext().checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        boolean exact = Build.VERSION.SDK_INT < 31 || getTargetContext().getSystemService(AlarmManager.class).canScheduleExactAlarms();
        check(runtime && notifications.areNotificationsEnabled() && notifications.getNotificationChannel(CHANNEL) != null
            && notifications.getNotificationChannel(CHANNEL).getImportance() != NotificationManager.IMPORTANCE_NONE, "Notification runtime/app/channel authorization missing");
        check(exact, "Exact alarm special access missing");
        JSONArray plans = new JSONArray(getTargetContext().getSharedPreferences("alerts_state", Context.MODE_PRIVATE).getString("plans", "[]"));
        Set<String> expected = new HashSet<>(); expected.add(phase.getString("ordinaryId")); expected.add(phase.getString("repeatOccurrenceId")); expected.add(phase.getString("staleId"));
        for (int i = 0; i < plans.length(); i++) {
            JSONObject plan = plans.getJSONObject(i);
            if (!expected.remove(plan.getString("taskId"))) continue;
            check("END".equals(plan.getString("anchor")) && plan.getLong("minutesBefore") == 30
                && plan.getLong("triggerAt") == phase.getLong("targetMillis") && plan.getLong("eventAt") == phase.getLong("eventMillis"), "Default AUTO/30 queue did not resolve to intended END event");
        }
        check(expected.isEmpty(), "Authorization did not rebuild all three expected future plans: " + expected);
        SharedPreferences state = getTargetContext().getSharedPreferences("alerts_state", Context.MODE_PRIVATE);
        check(!state.contains("error"), "Scheduler recorded an error: " + state.getString("error", ""));
        long minimumWake = Long.MAX_VALUE;
        for (int index = 0; index < plans.length(); index++) minimumWake = Math.min(minimumWake, plans.getJSONObject(index).getLong("triggerAt"));
        check(state.getLong("wake", 0L) == minimumWake && state.getBoolean("exact", false), "Scheduler ledger does not record the actual earliest precise wake");
        write("alert-final-permissions-system-access.json", systemAccess().toString(2));
        try (SQLiteDatabase database = database(false)) { assertOriginalDatabase(database, phase); }
        screenshot("alert-final-permissions-granted");
        write("alert-final-permissions-windows.txt", dumpWindows());
        report.append("PASS: actual runtime notification, app/channel and precise-alarm access are enabled; all three AUTO/30 orders acquired the exact expected future END event and wake timestamp; original data unchanged\n");
    }

    private void markStale() throws Exception {
        JSONObject phase = phase();
        check(System.currentTimeMillis() < phase.getLong("targetMillis"), "Alarm deadline passed; cleanup then prepare fresh fixtures");
        String id = ownedId(phase, "staleId");
        JSONArray plans = new JSONArray(getTargetContext().getSharedPreferences("alerts_state", Context.MODE_PRIVATE).getString("plans", "[]"));
        boolean armed = false;
        for (int i = 0; i < plans.length(); i++) if (id.equals(plans.getJSONObject(i).getString("taskId"))) armed = true;
        check(armed, "Stale fixture must first be armed through authorization/resume");
        try (SQLiteDatabase database = database(true)) {
            ContentValues values = new ContentValues(); values.put("status", "DONE"); values.put("completed_at", System.currentTimeMillis());
            check(database.update("tasks", values, "id=? AND status='PENDING'", new String[]{id}) == 1, "Expected only the owned stale fixture to become DONE");
            assertOriginalDatabase(database, phase);
        }
        report.append("PASS: only the third exact owned ID was marked DONE after arming; background receiver must suppress its stale due plan\n");
    }

    private void verifyNotificationsAndTap() throws Exception {
        JSONObject phase = phase();
        check(System.currentTimeMillis() >= phase.getLong("targetMillis"), "Wait for real target before checking notifications");
        NotificationManager manager = getTargetContext().getSystemService(NotificationManager.class);
        StatusBarNotification ordinary = null, repeat = null;
        for (int retry = 0; retry < 150; retry++) {
            ordinary = null; repeat = null;
            for (StatusBarNotification item : manager.getActiveNotifications()) {
                String tag = item.getTag();
                check(!ownTag(tag, phase.getString("staleId")), "Completed stale fixture posted a notification");
                if (ownTag(tag, phase.getString("ordinaryId"))) ordinary = item;
                if (ownTag(tag, phase.getString("repeatOccurrenceId"))) repeat = item;
            }
            if (ordinary != null && repeat != null) break;
            SystemClock.sleep(200);
        }
        check(ordinary != null && repeat != null, "Real background alarm failed to post both AUTO/30 notifications");
        for (StatusBarNotification item : new StatusBarNotification[]{ordinary, repeat}) {
            check(item.getNotification().contentIntent != null, "Notification content intent missing");
            check(item.getNotification().when == phase.getLong("eventMillis"), "Notification event time differs from END time thirty minutes after wake");
            check(item.getPostTime() >= phase.getLong("targetMillis") && item.getPostTime() <= phase.getLong("targetMillis") + 60_000L, "Notification was not posted within 60 seconds of the real target");
        }
        report.append("PASS: final R8 APK posted ordinary and virtual recurring AUTO/30 notifications from a real background system alarm; END event is thirty minutes after trigger; completed stale fixture stayed quiet\n");
        tapNativeNotification(phase.getString("repeatTitle"), "alert-final-01-repeat-system-shade");
        awaitDetail(phase.getString("repeatTitle"), "Native recurring notification failed to open corresponding detail");
        screenshot("alert-final-02-repeat-detail");
        tapLabel("返回", true);
        awaitBoard("Returning from recurring detail failed");
        tapNativeNotification(phase.getString("ordinaryTitle"), "alert-final-03-ordinary-system-shade");
        awaitDetail(phase.getString("ordinaryTitle"), "Native ordinary notification failed to open corresponding detail");
        screenshot("alert-final-04-ordinary-detail");
        tapLabel("返回", true);
        awaitBoard("Returning from ordinary detail failed");
        try (SQLiteDatabase database = database(false)) {
            assertOriginalDatabase(database, phase);
            check(count(database, "SELECT COUNT(*) FROM tasks") == phase.getLong("originalCount") + 3L, "Navigation persisted an extra occurrence or draft");
        }
        report.append("PASS: actual finger taps in SystemUI opened both exact corresponding details; no virtual occurrence, draft or original-row change was persisted\n");
    }

    private void cleanup() throws Exception {
        JSONObject phase = phase();
        check(!phase.optBoolean("cleaned", false), "Experiment has already been cleaned");
        String[] ids = ownIds(phase);
        try (SQLiteDatabase database = database(true)) {
            database.beginTransaction();
            try {
                boolean renumbered = assertOriginalDatabase(database, phase);
                int removed = database.delete("tasks", "id IN (?,?,?)", ids);
                check(removed >= 0 && removed <= 3, "Cleanup touched unexpected rows");
                if (renumbered) {
                    JSONObject tasks = phase.getJSONObject("originalDatabase").getJSONObject("tasks");
                    JSONArray columns = tasks.getJSONArray("columns"), rows = tasks.getJSONArray("rows");
                    int idColumn = columnIndex(columns, "id"), positionColumn = columnIndex(columns, "position");
                    for (int index = 0; index < rows.length(); index++) {
                        JSONArray row = rows.getJSONArray(index);
                        ContentValues values = new ContentValues();
                        values.put("position", row.getJSONObject(positionColumn).getLong("value"));
                        check(database.update("tasks", values, "id=?", new String[]{row.getJSONObject(idColumn).getString("value")}) == 1,
                            "Cannot restore the exact original ID's ordering position");
                    }
                    report.append("INFO: restored original position values for exactly ").append(rows.length())
                        .append(" original IDs after proving only rank renumbering occurred during the test's real editor Save\n");
                }
                assertSame("Original database after cleanup", phase.getJSONObject("originalDatabase"), databaseSnapshot(database, null));
                database.setTransactionSuccessful();
                report.append("PASS: removed exactly ").append(removed).append(" owned rows; every original typed task/furnace/SQL-preference field and order is identical\n");
            } finally { database.endTransaction(); }
        }
        NotificationManager manager = getTargetContext().getSystemService(NotificationManager.class);
        for (StatusBarNotification item : manager.getActiveNotifications()) {
            String tag = item.getTag();
            if (tag != null && tag.startsWith("order:" + PREFIX)) manager.cancel(tag, item.getId());
            // Optional dedicated test-notification tag must be explicitly supplied by host.
            String testTag = arguments.getString("testNotificationTag", "");
            if (!testTag.isEmpty() && testTag.equals(tag)) manager.cancel(tag, item.getId());
        }
        restorePreferences("alerts_ui", phase.getJSONObject("originalAlertsUi"));
        restorePreferences("alerts_state", phase.getJSONObject("originalAlertsState"));
        assertSame("alerts_ui restore", phase.getJSONObject("originalAlertsUi"), snapshotPreferences("alerts_ui"));
        assertSame("alerts_state restore", phase.getJSONObject("originalAlertsState"), snapshotPreferences("alerts_state"));
        restoreOriginalAlarm();
        phase.put("cleaned", true);
        Files.write(phaseFile.toPath(), phase.toString(2).getBytes(StandardCharsets.UTF_8));
        report.append("PASS: both scheduler/UI preference maps restored exactly; only own-prefix notifications (and optional explicit test tag) cancelled; original future single alarm restored when applicable\n");
        report.append("Host next: run strict UpgradeInstrumentation verify against source version 19 baseline before optional Main launch\n");
    }

    private static boolean ownTag(String tag, String id) { return tag != null && tag.equals("order:" + id + ":END"); }
    private JSONObject phase() throws Exception {
        check(phaseFile.isFile(), "Run mode=prepare first");
        JSONObject value = new JSONObject(new String(Files.readAllBytes(phaseFile.toPath()), StandardCharsets.UTF_8));
        check(value.getInt("format") == 1, "Unsupported phase record"); ownIds(value); return value;
    }
    private static String[] ownIds(JSONObject phase) throws Exception {
        return new String[]{ownedId(phase, "ordinaryId"), ownedId(phase, "repeatId"), ownedId(phase, "staleId")};
    }
    private static String ownedId(JSONObject phase, String field) throws Exception {
        String id = phase.getString(field);
        check(id.startsWith(PREFIX) && id.matches("verification-alert-123-[0-9]+-(end|repeat|stale)"), "Refusing to mutate unowned fixture ID"); return id;
    }
    private SQLiteDatabase database(boolean writable) {
        File path = getTargetContext().getDatabasePath("toast-calendar.db"); check(path.isFile(), "Existing app database missing");
        return SQLiteDatabase.openDatabase(path.getPath(), null, writable ? SQLiteDatabase.OPEN_READWRITE : SQLiteDatabase.OPEN_READONLY);
    }
    private static long count(SQLiteDatabase database, String sql) {
        try (Cursor cursor = database.rawQuery(sql, null)) { check(cursor.moveToFirst(), "No query row"); return cursor.getLong(0); }
    }
    private boolean assertOriginalDatabase(SQLiteDatabase database, JSONObject phase) throws Exception {
        JSONObject current = databaseSnapshot(database, ownIds(phase));
        write("original-database-current.json", current.toString(2));
        JSONObject expected = phase.getJSONObject("originalDatabase");
        if (canonical(expected).equals(canonical(current))) return false;

        // The real editor Save exercises the repository's longstanding bulk write:
        // it numbers task positions by rank, preserving their logical order. Permit
        // only that exact representation change; never normalize another field or
        // permit partial/arbitrary positions, different IDs, or a reordered task.
        JSONObject expectedTasks = expected.getJSONObject("tasks"), currentTasks = current.getJSONObject("tasks");
        assertSame("Original task columns", expectedTasks.getJSONArray("columns"), currentTasks.getJSONArray("columns"));
        JSONArray columns = expectedTasks.getJSONArray("columns");
        int idColumn = columnIndex(columns, "id"), positionColumn = columnIndex(columns, "position");
        JSONArray expectedRows = expectedTasks.getJSONArray("rows"), currentRows = currentTasks.getJSONArray("rows");
        check(expectedRows.length() == currentRows.length(), "Original task row count changed");
        JSONObject normalized = new JSONObject(current.toString());
        JSONArray normalizedRows = normalized.getJSONObject("tasks").getJSONArray("rows");
        for (int index = 0; index < expectedRows.length(); index++) {
            JSONArray before = expectedRows.getJSONArray(index), after = currentRows.getJSONArray(index);
            assertSame("Original task ID/order at rank " + index, before.getJSONObject(idColumn), after.getJSONObject(idColumn));
            JSONObject position = after.getJSONObject(positionColumn);
            check("integer".equals(position.getString("type")) && position.getLong("value") == index,
                "Original task position differs from both baseline and exact rank at " + index);
            normalizedRows.getJSONArray(index).put(positionColumn, new JSONObject(before.getJSONObject(positionColumn).toString()));
        }
        assertSame("All original SQLite records except exact position renumbering", expected, normalized);
        report.append("INFO: real editor Save renumbered original positions by unchanged row rank; all original IDs, all other 22 typed task columns, furnace and SQL preferences remain identical\n");
        return true;
    }
    private static int columnIndex(JSONArray columns, String name) throws Exception {
        for (int index = 0; index < columns.length(); index++) if (name.equals(columns.getString(index))) return index;
        throw new IllegalStateException("Required original task column missing: " + name);
    }
    private static JSONObject databaseSnapshot(SQLiteDatabase database, String[] exclude) throws Exception {
        return new JSONObject().put("version", database.getVersion())
            .put("tasks", query(database, "SELECT * FROM tasks" + (exclude == null ? "" : " WHERE id NOT IN (?,?,?)") + " ORDER BY position,id", exclude))
            .put("furnace", query(database, "SELECT * FROM furnace ORDER BY position,id", null))
            .put("preferences", query(database, "SELECT * FROM preferences ORDER BY key", null));
    }
    private static JSONObject query(SQLiteDatabase database, String sql, String[] args) throws Exception {
        try (Cursor cursor = database.rawQuery(sql, args)) {
            JSONObject value = new JSONObject(); JSONArray columns = new JSONArray(), rows = new JSONArray();
            for (String column : cursor.getColumnNames()) columns.put(column);
            while (cursor.moveToNext()) {
                JSONArray row = new JSONArray();
                for (int col = 0; col < cursor.getColumnCount(); col++) {
                    String type; Object item;
                    switch (cursor.getType(col)) {
                        case Cursor.FIELD_TYPE_NULL: type = "null"; item = JSONObject.NULL; break;
                        case Cursor.FIELD_TYPE_INTEGER: type = "integer"; item = cursor.getLong(col); break;
                        case Cursor.FIELD_TYPE_FLOAT: type = "float"; item = cursor.getDouble(col); break;
                        case Cursor.FIELD_TYPE_BLOB: type = "blob"; item = Base64.encodeToString(cursor.getBlob(col), Base64.NO_WRAP); break;
                        default: type = "string"; item = cursor.getString(col);
                    }
                    row.put(new JSONObject().put("type", type).put("value", item));
                }
                rows.put(row);
            }
            return value.put("columns", columns).put("rows", rows);
        }
    }
    private JSONObject snapshotPreferences(String name) throws Exception {
        JSONObject result = new JSONObject();
        for (Map.Entry<String, ?> entry : new TreeMap<>(getTargetContext().getSharedPreferences(name, Context.MODE_PRIVATE).getAll()).entrySet()) {
            Object value = entry.getValue(), encoded; String type;
            if (value instanceof String) { type = "string"; encoded = value; }
            else if (value instanceof Integer) { type = "int"; encoded = value; }
            else if (value instanceof Long) { type = "long"; encoded = value; }
            else if (value instanceof Float) { type = "float"; encoded = value.toString(); }
            else if (value instanceof Boolean) { type = "boolean"; encoded = value; }
            else if (value instanceof Set) {
                type = "set"; List<String> sorted = new ArrayList<>(); for (Object item : (Set<?>) value) sorted.add(String.valueOf(item)); Collections.sort(sorted); encoded = new JSONArray(sorted);
            } else throw new IllegalStateException("Unsupported preference type");
            result.put(entry.getKey(), new JSONObject().put("type", type).put("value", encoded));
        }
        return result;
    }
    private void restorePreferences(String name, JSONObject snapshot) throws Exception {
        SharedPreferences.Editor edit = getTargetContext().getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear();
        for (java.util.Iterator<String> it = snapshot.keys(); it.hasNext();) {
            String key = it.next(); JSONObject value = snapshot.getJSONObject(key);
            switch (value.getString("type")) {
                case "string": edit.putString(key, value.getString("value")); break;
                case "int": edit.putInt(key, value.getInt("value")); break;
                case "long": edit.putLong(key, value.getLong("value")); break;
                case "float": edit.putFloat(key, Float.parseFloat(value.getString("value"))); break;
                case "boolean": edit.putBoolean(key, value.getBoolean("value")); break;
                case "set": Set<String> values = new HashSet<>(); JSONArray array = value.getJSONArray("value"); for (int i = 0; i < array.length(); i++) values.add(array.getString(i)); edit.putStringSet(key, values); break;
                default: throw new IllegalStateException("Unknown preference type");
            }
        }
        check(edit.commit(), "Could not durably restore " + name);
    }
    private void restoreOriginalAlarm() {
        AlarmManager manager = getTargetContext().getSystemService(AlarmManager.class);
        Intent intent = new Intent(WAKE_ACTION).setComponent(new ComponentName(PACKAGE, "com.toastcalendar.app.alerts.AlertReceiver"))
            .setData(Uri.parse("toast-calendar://alerts/wake"));
        PendingIntent wake = PendingIntent.getBroadcast(getTargetContext(), 0, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        manager.cancel(wake);
        long at = getTargetContext().getSharedPreferences("alerts_state", Context.MODE_PRIVATE).getLong("wake", 0);
        if (at <= System.currentTimeMillis()) return;
        if (Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()) {
            try { manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, wake); return; } catch (SecurityException ignored) { }
        }
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, wake);
    }
    private static void assertSame(String label, Object expected, Object actual) throws Exception {
        check(canonical(expected).equals(canonical(actual)), label + " differ; inspect phase snapshot");
    }
    private static String canonical(Object value) throws Exception {
        if (value == null || value == JSONObject.NULL) return "null";
        if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value; List<String> keys = new ArrayList<>(); for (java.util.Iterator<String> it = object.keys(); it.hasNext();) keys.add(it.next()); Collections.sort(keys);
            StringBuilder out = new StringBuilder("{"); for (String key : keys) { if (out.length() > 1) out.append(','); out.append(JSONObject.quote(key)).append(':').append(canonical(object.get(key))); } return out.append('}').toString();
        }
        if (value instanceof JSONArray) { JSONArray array = (JSONArray) value; StringBuilder out = new StringBuilder("["); for (int i = 0; i < array.length(); i++) { if (i > 0) out.append(','); out.append(canonical(array.get(i))); } return out.append(']').toString(); }
        if (value instanceof String) return JSONObject.quote((String) value); return value.toString();
    }

    private AccessibilityNodeInfo findVisible(String value, boolean descriptionOnly) {
        if (Build.VERSION.SDK_INT >= 33) getUiAutomation().clearCache();
        for (AccessibilityWindowInfo window : getUiAutomation().getWindows()) {
            AccessibilityNodeInfo result = findIn(window.getRoot(), value, descriptionOnly);
            if (result != null) return result;
        }
        return null;
    }

    /** Never match the app's board behind the shade or tap an auto-group's summary row. */
    private void tapNativeNotification(String expectedTitle, String screenshotName) throws Exception {
        check(getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS), "System rejected opening notification shade");
        SystemClock.sleep(450);
        write(screenshotName + "-before-windows.txt", dumpWindows());
        AccessibilityNodeInfo title = null;
        for (int retry = 0; retry < 80; retry++) {
            title = findSystemNotificationTitle(expectedTitle);
            if (title != null) break;
            // Android 16 may auto-group two reminders. Its inbox summary previews
            // contain both titles but its click opens the app's launcher intent.
            // Expand only the group containing our unique owned notification title.
            if (retry % 5 == 0) expandOwnedGroup(expectedTitle);
            SystemClock.sleep(180);
        }
        check(title != null, "Actual native notification child title missing after group expansion: " + expectedTitle);
        title.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.getId());
        SystemClock.sleep(250);
        title = findSystemNotificationTitle(expectedTitle);
        check(title != null, "Native notification child disappeared before touch: " + expectedTitle);
        screenshot(screenshotName);
        write(screenshotName + "-expanded-windows.txt", dumpWindows());
        // The exact native child title lies inside its own content area. Walking
        // to a clickable ancestor can instead select the surrounding group summary.
        Rect bounds = new Rect(); title.getBoundsInScreen(bounds);
        check(!bounds.isEmpty(), "Native notification title has empty touch bounds");
        tap(bounds.exactCenterX(), bounds.exactCenterY());
    }

    private AccessibilityNodeInfo findSystemNotificationTitle(String expectedTitle) {
        if (Build.VERSION.SDK_INT >= 33) getUiAutomation().clearCache();
        for (AccessibilityWindowInfo window : getUiAutomation().getWindows()) {
            AccessibilityNodeInfo title = findSystemTitleIn(window.getRoot(), expectedTitle);
            if (title != null) return title;
        }
        return null;
    }

    private static AccessibilityNodeInfo findSystemTitleIn(AccessibilityNodeInfo node, String expectedTitle) {
        if (node == null) return null;
        String id = node.getViewIdResourceName();
        if (node.isVisibleToUser() && isNotificationPackage(node)
            && expectedTitle.equals(String.valueOf(node.getText())) && id != null && id.endsWith("/title")) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo result = findSystemTitleIn(node.getChild(i), expectedTitle);
            if (result != null) return result;
        }
        return null;
    }

    private void expandOwnedGroup(String expectedTitle) {
        if (Build.VERSION.SDK_INT >= 33) getUiAutomation().clearCache();
        AccessibilityNodeInfo summary = null;
        for (AccessibilityWindowInfo window : getUiAutomation().getWindows()) {
            summary = findSystemSummaryIn(window.getRoot(), expectedTitle);
            if (summary != null) break;
        }
        if (summary == null) return;
        AccessibilityNodeInfo ancestor = summary;
        for (int depth = 0; ancestor != null && depth < 14; depth++, ancestor = ancestor.getParent()) {
            // Never search a common shade/stack container: it can contain expansion
            // controls belonging to unrelated notifications from another application.
            String id = ancestor.getViewIdResourceName();
            if (id != null && (id.endsWith("/notification_stack_scroller") || id.endsWith("/notification_shade") ||
                id.endsWith("/notification_panel") || id.endsWith("/shade_root"))) return;
            if (ancestor.getActionList().stream().anyMatch(action -> action.getId() == AccessibilityNodeInfo.ACTION_EXPAND)) {
                if (ancestor.performAction(AccessibilityNodeInfo.ACTION_EXPAND)) {
                    report.append("INFO: expanded owned notification group using ACTION_EXPAND on ").append(id).append('\n');
                    SystemClock.sleep(450); return;
                }
            }
            AccessibilityNodeInfo arrow = findNativeExpandControl(ancestor);
            if (arrow != null) {
                // A non-clickable arrow's clickable ancestor can be the summary row,
                // whose content intent opens the launcher. Touch only this arrow.
                if (!arrow.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    Rect bounds = new Rect(); arrow.getBoundsInScreen(bounds);
                    if (bounds.isEmpty()) continue;
                    tap(bounds.exactCenterX(), bounds.exactCenterY());
                }
                report.append("INFO: expanded owned notification group using native ").append(arrow.getViewIdResourceName()).append('\n');
                SystemClock.sleep(450); return;
            }
        }
    }

    private static AccessibilityNodeInfo findSystemSummaryIn(AccessibilityNodeInfo node, String expectedTitle) {
        if (node == null) return null;
        String id = node.getViewIdResourceName();
        // RemoteViews can expose the framework/app package on native descendants.
        // Require a resource ID so the Compose board behind the shade cannot match.
        if (node.isVisibleToUser() && isNotificationPackage(node) && id != null
            && String.valueOf(node.getText()).contains(expectedTitle)) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo result = findSystemSummaryIn(node.getChild(i), expectedTitle);
            if (result != null) return result;
        }
        return null;
    }

    private static boolean isNotificationPackage(AccessibilityNodeInfo node) {
        String name = String.valueOf(node.getPackageName());
        return "com.android.systemui".equals(name) || "android".equals(name) || PACKAGE.equals(name);
    }

    private static AccessibilityNodeInfo findNativeExpandControl(AccessibilityNodeInfo node) {
        if (node == null) return null;
        String id = node.getViewIdResourceName();
        String description = String.valueOf(node.getContentDescription()).toLowerCase(Locale.ROOT);
        if (node.isVisibleToUser() && id != null && id.endsWith("/expand_button") &&
            !description.contains("collapse") && !description.contains("收起")) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo result = findNativeExpandControl(node.getChild(i));
            if (result != null) return result;
        }
        return null;
    }

    private AccessibilityNodeInfo findEditable() {
        if (Build.VERSION.SDK_INT >= 33) getUiAutomation().clearCache();
        for (AccessibilityWindowInfo window : getUiAutomation().getWindows()) {
            AccessibilityNodeInfo result = findEditableIn(window.getRoot());
            if (result != null) return result;
        }
        return null;
    }

    private static AccessibilityNodeInfo findEditableIn(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isVisibleToUser() && node.isEditable()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo result = findEditableIn(node.getChild(i));
            if (result != null) return result;
        }
        return null;
    }

    private AccessibilityNodeInfo awaitVisible(String value, boolean descriptionOnly, String message) {
        for (int retry = 0; retry < 100; retry++) {
            AccessibilityNodeInfo node = findVisible(value, descriptionOnly);
            if (node != null) return node;
            SystemClock.sleep(150);
        }
        throw new IllegalStateException(message);
    }

    private void awaitDetail(String expectedTitle, String message) {
        for (int retry = 0; retry < 100; retry++) {
            AccessibilityNodeInfo heading = findVisible("订单标题", true);
            if (heading != null && expectedTitle.equals(String.valueOf(heading.getText()))) return;
            SystemClock.sleep(150);
        }
        throw new IllegalStateException(message);
    }

    private void awaitBoard(String message) {
        for (int retry = 0; retry < 100; retry++) {
            if (findVisible("订单标题", true) == null && findVisible("看板", false) != null && findVisible("新增订单", false) == null) return;
            SystemClock.sleep(150);
        }
        throw new IllegalStateException(message);
    }

    private void tapLabel(String value, boolean descriptionOnly) {
        Rect previous = null;
        int stable = 0;
        for (int retry = 0; retry < 100; retry++) {
            AccessibilityNodeInfo node = findVisible(value, descriptionOnly);
            if (node != null) {
                Rect bounds = new Rect(); clickableOwner(node).getBoundsInScreen(bounds);
                if (!bounds.isEmpty()) {
                    stable = bounds.equals(previous) ? stable + 1 : 0;
                    if (stable >= 3) { tap(bounds.exactCenterX(), bounds.exactCenterY()); SystemClock.sleep(250); return; }
                    previous = bounds;
                }
            }
            SystemClock.sleep(100);
        }
        throw new IllegalStateException("Visible stable touch target missing: " + value);
    }

    private static AccessibilityNodeInfo findIn(AccessibilityNodeInfo node, String value, boolean descriptionOnly) {
        if (node == null) return null;
        // API 31/32 lack UiAutomation.clearCache(). Compose can replace the screen
        // while the accessibility cache still exposes the previous detail subtree.
        if (Build.VERSION.SDK_INT < 33 && !node.refresh()) return null;
        if (node.isVisibleToUser() && (value.equals(String.valueOf(node.getContentDescription())) ||
            (!descriptionOnly && value.equals(String.valueOf(node.getText()))))) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo result = findIn(node.getChild(i), value, descriptionOnly);
            if (result != null) return result;
        }
        return null;
    }

    private static AccessibilityNodeInfo clickableOwner(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo current = node;
        for (int i = 0; current != null && i < 8; i++, current = current.getParent()) if (current.isClickable()) return current;
        return node;
    }

    private void tap(float x, float y) {
        long down = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties pointer = new MotionEvent.PointerProperties(); pointer.id = 0; pointer.toolType = MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords coordinate = new MotionEvent.PointerCoords(); coordinate.x = x; coordinate.y = y; coordinate.pressure = 1; coordinate.size = 1;
        MotionEvent.PointerProperties[] properties = new MotionEvent.PointerProperties[]{pointer};
        MotionEvent.PointerCoords[] coordinates = new MotionEvent.PointerCoords[]{coordinate};
        MotionEvent first = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, 1, properties, coordinates, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        MotionEvent last = MotionEvent.obtain(down, down + 70L, MotionEvent.ACTION_UP, 1, properties, coordinates, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try { check(getUiAutomation().injectInputEvent(first, true), "System rejected finger DOWN"); SystemClock.sleep(70L); check(getUiAutomation().injectInputEvent(last, true), "System rejected finger UP"); }
        finally { first.recycle(); last.recycle(); }
    }

    private void screenshot(String name) throws Exception {
        Bitmap bitmap = getUiAutomation().takeScreenshot();
        check(bitmap != null, "Screenshot unavailable");
        try (java.io.FileOutputStream output = new java.io.FileOutputStream(new File(directory, name + ".png"))) {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output), "Screenshot encoding failed");
        } finally { bitmap.recycle(); }
    }

    private String dumpWindows() {
        if (Build.VERSION.SDK_INT >= 33) getUiAutomation().clearCache();
        StringBuilder result = new StringBuilder();
        for (AccessibilityWindowInfo window : getUiAutomation().getWindows()) { result.append("WINDOW ").append(window.getId()).append('\n'); dumpNode(window.getRoot(), result, 0); }
        return result.toString();
    }

    private static void dumpNode(AccessibilityNodeInfo node, StringBuilder out, int depth) {
        if (node == null) return;
        Rect bounds = new Rect(); node.getBoundsInScreen(bounds);
        for (int i = 0; i < depth; i++) out.append("  ");
        out.append(node.getClassName()).append(" package=").append(node.getPackageName()).append(" id=").append(node.getViewIdResourceName())
            .append(" text=").append(node.getText()).append(" description=").append(node.getContentDescription())
            .append(" clickable=").append(node.isClickable()).append(" visible=").append(node.isVisibleToUser())
            .append(" actions=").append(node.getActionList()).append(" bounds=").append(bounds).append('\n');
        for (int i = 0; i < node.getChildCount(); i++) dumpNode(node.getChild(i), out, depth + 1);
    }

    private void write(String name, String value) throws Exception {
        Files.write(new File(directory, name).toPath(), value.getBytes(StandardCharsets.UTF_8));
    }

    private void writeReport(String mode) throws Exception { write("alert-final-" + mode + "-report.txt", report.toString()); }
    private void finishWith(int code) { Bundle result = new Bundle(); result.putString("stream", report.toString()); finish(code, result); }
    private static void check(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
}
