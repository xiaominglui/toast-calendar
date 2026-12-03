package com.toastcalendar.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.UiAutomation;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageInfo;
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

/**
 * Framework-only final-product alarm/notification probe. It works against the minified APK.
 * prepare adds exactly three self-owned rows to an already upgrade-verified emulator database;
 * mark-stale changes only its own third row, check is read-only except system notification input,
 * and cleanup deletes only those exact rows. No source rows or preferences are changed.
 * The host explicitly cold-launches Main and backgrounds/kills it between these phases.
 */
public final class AlertFinal112Instrumentation extends Instrumentation {
    private static final String PACKAGE = "com.toastcalendar.nativeapp";
    private static final String PREFIX = "verification-alert-112-";
    private Bundle arguments;
    private File directory;
    private File phaseFile;
    private final StringBuilder report = new StringBuilder();

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        arguments = args == null ? new Bundle() : new Bundle(args);
        start();
    }

    @Override public void onStart() {
        String mode = arguments.getString("mode", "check");
        try {
            guard();
            directory = new File(getTargetContext().getExternalFilesDir(null), "verification-1.1.2/notifications");
            check(directory.isDirectory() || directory.mkdirs(), "Cannot create notification report directory");
            phaseFile = new File(directory, "alert-final-phase.json");
            switch (mode) {
                case "prepare": prepare(); break;
                case "mark-stale": markStale(); break;
                case "check": verifyNotificationsAndTap(); break;
                case "cleanup": cleanup(); break;
                default: throw new IllegalArgumentException("Use prepare, mark-stale, check or cleanup");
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
        PackageInfo info = getTargetContext().getPackageManager().getPackageInfo(PACKAGE, 0);
        long version = Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
        check(version == 14L, "Notification probe requires final 1.1.2 versionCode 14");
        File baseline = new File(getTargetContext().getExternalFilesDir(null), "verification/upgrade-1.1.2-before.json");
        check(baseline.isFile(), "Run source 1.1.1 snapshot and complete the 1.1.2 upgrade check first");
        JSONObject snapshot = new JSONObject(new String(Files.readAllBytes(baseline.toPath()), StandardCharsets.UTF_8));
        check(snapshot.getLong("installedVersion") == 13L && snapshot.getJSONObject("database").getInt("userVersion") == 4,
            "Wrong source baseline for the 1.1.1 -> 1.1.2 probe");
        try (SQLiteDatabase database = database(false)) {
            check(database.getVersion() == 5, "Launch/verify the upgraded schema 5 before notification fixtures");
        }
    }

    private void prepare() throws Exception {
        long now = System.currentTimeMillis();
        long targetMillis = Math.multiplyExact(now / 60_000L + 2L, 60_000L);
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        ZonedDateTime target = Instant.ofEpochMilli(targetMillis).atZone(zone);
        int minute = target.getHour() * 60 + target.getMinute();
        String run = Long.toString(now);
        String ordinaryId = PREFIX + run + "-deadline";
        String repeatingId = PREFIX + run + "-repeat";
        String staleId = PREFIX + run + "-stale";
        String ordinaryTitle = "提醒管线验证 · 截止日期 " + run;
        String repeatTitle = "提醒管线验证 · 重复订单 " + run;
        String staleTitle = "提醒管线验证 · 已完成不通知 " + run;
        File baselineFile = new File(getTargetContext().getExternalFilesDir(null), "verification/upgrade-1.1.2-before.json");
        JSONObject baseline = new JSONObject(new String(Files.readAllBytes(baselineFile.toPath()), StandardCharsets.UTF_8));
        long originalCount = baseline.getJSONObject("database").getJSONObject("tasks").getJSONArray("rows").length();
        try (SQLiteDatabase database = database(true)) {
            check(count(database, "SELECT COUNT(*) FROM tasks") == originalCount, "Unexpected row count; refusing to append to changed data");
            check(count(database, "SELECT COUNT(*) FROM tasks WHERE id LIKE 'verification-alert-112-%'") == 0,
                "Clean up previous owned notification fixtures before preparing another run");
            long position = count(database, "SELECT COALESCE(MAX(position), -1) FROM tasks") + 1L;
            database.beginTransaction();
            try {
                ContentValues ordinary = base(ordinaryId, ordinaryTitle, position, now);
                ordinary.put("deadline", target.toLocalDate().toString());
                ordinary.put("alert_settings", alertJson("DEADLINE", minute));
                database.insertOrThrow("tasks", null, ordinary);

                ContentValues repeating = base(repeatingId, repeatTitle, position + 1L, now);
                addEnd(repeating, today, target.toLocalDate(), minute);
                repeating.put("repeat_rule", new JSONObject().put("version", 1).put("unit", "DAY").put("interval", 1).put("count", 2).toString());
                repeating.put("alert_settings", alertJson("AUTO", minute));
                database.insertOrThrow("tasks", null, repeating);

                ContentValues stale = base(staleId, staleTitle, position + 2L, now);
                addEnd(stale, today, target.toLocalDate(), minute);
                stale.put("alert_settings", alertJson("END", minute));
                database.insertOrThrow("tasks", null, stale);
                check(count(database, "SELECT COUNT(*) FROM tasks") == originalCount + 3L, "Fixture row count mismatch");
                database.setTransactionSuccessful();
            } finally { database.endTransaction(); }
        }
        JSONObject phase = new JSONObject().put("format", 1).put("createdAt", now).put("targetMillis", targetMillis)
            .put("today", today.toString()).put("zone", zone.getId()).put("originalCount", originalCount)
            .put("ordinaryId", ordinaryId).put("repeatId", repeatingId).put("staleId", staleId)
            .put("repeatOccurrenceId", repeatingId + "@repeat:" + today)
            .put("ordinaryTitle", ordinaryTitle).put("repeatTitle", repeatTitle).put("staleTitle", staleTitle);
        Files.write(phaseFile.toPath(), phase.toString(2).getBytes(StandardCharsets.UTF_8));
        report.append("PASS: appended exactly 3 uniquely owned emulator fixtures; no original row, position, preference or baseline was changed\n");
        report.append("Target: ").append(target).append("; targetMillis=").append(targetMillis).append("; waitMillis=").append(targetMillis - now).append('\n');
        report.append("Host next: force-stop, cold-launch Main, HOME, mode=mark-stale, am kill, then wait for the real system alarm before mode=check\n");
    }

    private static ContentValues base(String id, String title, long position, long now) {
        ContentValues values = new ContentValues();
        values.put("id", id); values.put("title", title); values.putNull("quantity"); values.putNull("bake"); values.putNull("urgency");
        values.put("guest", "WORK"); values.putNull("deadline"); values.put("notes", "Self-owned emulator notification verification fixture");
        values.putNull("parent_id"); values.put("status", "PENDING"); values.putNull("schedule_date"); values.putNull("start_minute"); values.putNull("end_minute");
        values.put("all_day", 0); values.put("created_at", now); values.putNull("completed_at"); values.put("position", position);
        values.putNull("schedule_end_date"); values.putNull("repeat_rule"); values.putNull("repeat_series_id"); values.putNull("repeat_occurrence_date"); values.put("repeat_cancelled", 0);
        return values;
    }

    private static void addEnd(ContentValues values, LocalDate first, LocalDate last, int minute) {
        values.put("schedule_date", first.toString()); values.put("start_minute", 0); values.put("end_minute", minute);
        if (!first.equals(last)) values.put("schedule_end_date", last.toString());
    }

    private static String alertJson(String anchor, int minute) throws Exception {
        return new JSONObject().put("version", 1).put("dateOnlyMinute", minute).put("alerts", new JSONArray()
            .put(new JSONObject().put("anchor", anchor).put("minutesBefore", 0))).toString();
    }

    private void markStale() throws Exception {
        JSONObject phase = phase();
        check(System.currentTimeMillis() < phase.getLong("targetMillis"), "Alarm deadline already passed; cleanup and prepare a fresh run");
        String id = ownedId(phase, "staleId");
        try (SQLiteDatabase database = database(true)) {
            ContentValues values = new ContentValues(); values.put("status", "DONE"); values.put("completed_at", System.currentTimeMillis());
            check(database.update("tasks", values, "id=? AND status='PENDING'", new String[]{id}) == 1,
                "Expected exactly the owned stale fixture to transition to DONE");
        }
        report.append("PASS: marked only the third self-owned fixture DONE by raw SQL after the alarm had been queued; receiver must reload and suppress its stale candidate\n");
    }

    private void verifyNotificationsAndTap() throws Exception {
        JSONObject phase = phase();
        check(System.currentTimeMillis() >= phase.getLong("targetMillis"), "Wait until the real alarm target before checking notifications");
        NotificationManager manager = (NotificationManager) getTargetContext().getSystemService(Context.NOTIFICATION_SERVICE);
        StatusBarNotification deadline = null, repeat = null;
        for (int retry = 0; retry < 150; retry++) {
            deadline = null; repeat = null;
            for (StatusBarNotification item : manager.getActiveNotifications()) {
                String title = String.valueOf(item.getNotification().extras.getCharSequence(Notification.EXTRA_TITLE));
                check(!phase.getString("staleTitle").equals(title), "A stale completed fixture incorrectly posted a notification");
                if (phase.getString("ordinaryTitle").equals(title)) deadline = item;
                if (phase.getString("repeatTitle").equals(title)) repeat = item;
            }
            if (deadline != null && repeat != null) break;
            SystemClock.sleep(200);
        }
        check(deadline != null && repeat != null, "Real background alarm did not post both ordinary deadline and recurring-instance notifications");
        check(deadline.getNotification().contentIntent != null && repeat.getNotification().contentIntent != null, "Notification content intent missing");
        report.append("PASS: NotificationManager reports real deadline and recurring-instance notifications after the app was backgrounded/killed; completed stale fixture posted none\n");

        AccessibilityServiceInfo service = getUiAutomation().getServiceInfo();
        service.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        getUiAutomation().setServiceInfo(service);
        tapNativeNotification(phase.getString("repeatTitle"), "alert-final-01-system-notification-shade");
        boolean detail = false;
        for (int retry = 0; retry < 100; retry++) {
            AccessibilityNodeInfo heading = findVisible("订单标题", true);
            if (heading != null && phase.getString("repeatTitle").equals(String.valueOf(heading.getText()))) { detail = true; break; }
            SystemClock.sleep(150);
        }
        check(detail, "Tapping the real recurring notification did not open its order detail");
        screenshot("alert-final-02-recurring-notification-detail");
        report.append("PASS: actual touch in the system notification shade opened Main's detail for the recurring order, resolving virtual occurrence ")
            .append(phase.getString("repeatOccurrenceId")).append(" without a persisted occurrence row\n");

        tapLabel("返回", true);
        awaitBoard("Returning from the recurring notification did not show the board");
        tapLabel("新建订单", true);
        AccessibilityNodeInfo title = null;
        for (int retry = 0; retry < 80; retry++) {
            title = findEditable();
            if (title != null && findVisible("新增订单", false) != null) break;
            SystemClock.sleep(150);
        }
        check(title != null, "New-order draft title field missing");
        String draftTitle = "通知导航保留的未保存草稿 " + phase.getLong("createdAt");
        Bundle text = new Bundle();
        text.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, draftTitle);
        check(title.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, text), "New-order title rejected the owned unsaved draft");
        SystemClock.sleep(600);
        check(findVisible(draftTitle, false) != null, "Owned draft text did not appear before notification navigation");

        tapNativeNotification(phase.getString("ordinaryTitle"), "alert-final-03-deadline-system-shade");
        awaitVisible("先完成当前编辑", false, "Notification navigation did not defer while the draft was open");
        screenshot("alert-final-03-deferred-notification-draft");
        tapLabel("继续编辑", false);
        awaitVisible(draftTitle, false, "Continuing edit lost the owned draft text");
        check(findVisible("新增订单", false) != null, "Continuing edit closed the owned draft");
        tapLabel("关闭", true);
        awaitVisible("保留这份草稿？", false, "Closing the dirty draft did not request an explicit discard decision");
        tapLabel("放弃修改", false);
        awaitDetail(phase.getString("ordinaryTitle"), "Closing the owned draft did not automatically open the pending deadline notification");
        screenshot("alert-final-04-deadline-after-owned-draft-discard");
        report.append("PASS: while an owned new-order draft was unsaved, touching the remaining deadline notification showed the explicit editing notice; Continue editing preserved the exact draft text; only explicitly discarding that owned draft opened the pending deadline detail\n");

        tapLabel("返回", true);
        awaitBoard("Returning from the deadline notification did not show the board");
        try {
            check(getUiAutomation().setRotation(UiAutomation.ROTATION_FREEZE_90), "System rejected landscape rotation for Activity recreation");
            SystemClock.sleep(1_800);
            awaitBoard("Activity recreation reopened a previously consumed notification instead of retaining the board");
            for (int retry = 0; retry < 8; retry++) {
                check(findVisible("订单标题", true) == null, "A consumed notification reopened during Activity recreation");
                SystemClock.sleep(200);
            }
            screenshot("alert-final-05-consumed-notification-after-rotation");
        } finally {
            check(getUiAutomation().setRotation(UiAutomation.ROTATION_FREEZE_0), "System rejected restoring portrait rotation");
            SystemClock.sleep(1_000);
        }
        awaitBoard("Restoring portrait reopened a previously consumed notification");
        try (SQLiteDatabase database = database(false)) {
            check(count(database, "SELECT COUNT(*) FROM tasks") == phase.getLong("originalCount") + 3L, "Navigation unexpectedly saved a draft or occurrence row");
            try (Cursor cursor = database.rawQuery("SELECT COUNT(*) FROM tasks WHERE title=?", new String[]{draftTitle})) {
                check(cursor.moveToFirst() && cursor.getLong(0) == 0L, "The owned navigation draft was persisted despite explicit discard");
            }
        }
        report.append("PASS: after returning to the board, real 90-degree and portrait Activity recreations did not reopen either consumed notification; neither a draft nor a virtual occurrence was persisted\n");
    }

    private void cleanup() throws Exception {
        JSONObject phase = phase();
        String ordinaryId = ownedId(phase, "ordinaryId"), repeatId = ownedId(phase, "repeatId"), staleId = ownedId(phase, "staleId");
        try (SQLiteDatabase database = database(true)) {
            database.beginTransaction();
            try {
                int removed = database.delete("tasks", "id IN (?,?,?)", new String[]{ordinaryId, repeatId, staleId});
                check(removed == 3, "Cleanup must delete exactly its own three fixture rows");
                check(count(database, "SELECT COUNT(*) FROM tasks") == phase.getLong("originalCount"), "Original row count was not restored");
                check(count(database, "SELECT COUNT(*) FROM tasks WHERE id LIKE 'verification-alert-112-%'") == 0, "Owned fixtures remain after cleanup");
                database.setTransactionSuccessful();
            } finally { database.endTransaction(); }
        }
        NotificationManager manager = (NotificationManager) getTargetContext().getSystemService(Context.NOTIFICATION_SERVICE);
        for (StatusBarNotification item : manager.getActiveNotifications()) {
            String title = String.valueOf(item.getNotification().extras.getCharSequence(Notification.EXTRA_TITLE));
            if (phase.getString("ordinaryTitle").equals(title) || phase.getString("repeatTitle").equals(title) || phase.getString("staleTitle").equals(title)) {
                manager.cancel(item.getTag(), item.getId());
            }
        }
        report.append("PASS: deleted exactly the three owned fixture rows and their remaining notifications, restored original row count, and left all other rows and preferences untouched\n");
        report.append("Host next: cold-launch Main to reconcile pending alarms, then rerun strict UpgradeInstrumentation verify-ui against the unchanged source snapshot\n");
    }

    private JSONObject phase() throws Exception {
        check(phaseFile.isFile(), "Run mode=prepare first");
        JSONObject value = new JSONObject(new String(Files.readAllBytes(phaseFile.toPath()), StandardCharsets.UTF_8));
        check(value.getInt("format") == 1, "Unsupported phase record");
        ownedId(value, "ordinaryId"); ownedId(value, "repeatId"); ownedId(value, "staleId");
        return value;
    }

    private static String ownedId(JSONObject phase, String field) throws Exception {
        String id = phase.getString(field);
        check(id.startsWith(PREFIX) && id.matches("verification-alert-112-[0-9]+-(deadline|repeat|stale)"), "Refusing to touch an unowned fixture id");
        return id;
    }

    private SQLiteDatabase database(boolean writable) {
        File path = getTargetContext().getDatabasePath("toast-calendar.db");
        check(path.isFile(), "Existing app database is missing");
        return SQLiteDatabase.openDatabase(path.getPath(), null, writable ? SQLiteDatabase.OPEN_READWRITE : SQLiteDatabase.OPEN_READONLY);
    }

    private static long count(SQLiteDatabase database, String sql) {
        try (Cursor cursor = database.rawQuery(sql, null)) { check(cursor.moveToFirst(), "Query returned no row"); return cursor.getLong(0); }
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
        MotionEvent first = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0);
        MotionEvent last = MotionEvent.obtain(down, down + 70L, MotionEvent.ACTION_UP, x, y, 0);
        first.setSource(InputDevice.SOURCE_TOUCHSCREEN); last.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { check(getUiAutomation().injectInputEvent(first, true), "System rejected notification DOWN"); SystemClock.sleep(70L); check(getUiAutomation().injectInputEvent(last, true), "System rejected notification UP"); }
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
