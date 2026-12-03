package com.toastcalendar.app;

import android.Manifest;
import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.Instrumentation;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.util.AtomicFile;
import android.util.Base64;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Framework-only test of daily review against the final minified 1.3.0 APK.
 * No order is inserted or edited; every original typed SQLite field and both
 * order-reminder preference maps must remain exactly equal in every phase.
 *
 * Run capture before changing any daily settings. Set a near-future time and a
 * concrete system notification sound through the real UI, then run armed.
 * HOME + am kill preserves the real pending system alarm. Run check after wake;
 * it verifies the real notification and touches its native SystemUI title.
 * Cleanup restores only the two captured daily maps and their original alarm.
 * No direct application schedule/post method, notification send(), clear-data,
 * cancelAll(), fixture database write or fabricated permission flag is used.
 *
 * Optional arguments: expectedSoundCustom=true; channelId (normally discovered
 * from state/channel or the matching daily channel); alarmRequestCode (1300);
 * alarmAction/alarmData/alarmReceiver (production identity defaults below).
 */
public final class DailyReview130Instrumentation extends Instrumentation {
    private static final String PACKAGE = "com.toastcalendar.nativeapp";
    private static final String PREFS = "daily_review";
    private static final String STATE = "daily_review_state";
    private static final String TAG = "toast-calendar:daily-review";
    private static final int NOTIFICATION_ID = 1300;
    private static final String TITLE = "查看今天的任务，规划明天";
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
            directory = new File(getTargetContext().getExternalFilesDir(null), "verification-1.3.0/daily-review");
            check(directory.isDirectory() || directory.mkdirs(), "Cannot create daily review report directory");
            phaseFile = new File(directory, "daily-review-phase.json");
            AccessibilityServiceInfo service = getUiAutomation().getServiceInfo();
            service.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
            getUiAutomation().setServiceInfo(service);
            switch (mode) {
                case "capture": capture(); break;
                case "armed": armed(); break;
                case "check": verifyNotificationAndTap(); break;
                case "cleanup": cleanup(); break;
                default: throw new IllegalArgumentException("Use capture, armed, check or cleanup");
            }
            writeReport();
            finishWith(Activity.RESULT_OK);
        } catch (Throwable failure) {
            report.append("FAIL: ").append(android.util.Log.getStackTraceString(failure)).append('\n');
            if (directory != null) {
                try { writeReport(); } catch (Throwable ignored) { }
                try { screenshot("daily-review-" + mode + "-failure"); } catch (Throwable ignored) { }
                try { write("daily-review-" + mode + "-windows.txt", dumpWindows()); } catch (Throwable ignored) { }
            }
            finishWith(Activity.RESULT_CANCELED);
        }
    }

    private void guard() throws Exception {
        String fingerprint = Build.FINGERPRINT.toLowerCase(Locale.ROOT);
        check((fingerprint.contains("generic") || fingerprint.contains("emulator") || fingerprint.contains("emu64") || fingerprint.contains("sdk_gphone"))
            && ("ranchu".equals(Build.HARDWARE) || "goldfish".equals(Build.HARDWARE)), "Daily review probe is restricted to an Android emulator");
        check(PACKAGE.equals(getTargetContext().getPackageName()), "Unexpected target package");
        check(Build.VERSION.SDK_INT >= 31 && Build.VERSION.SDK_INT <= 36, "Probe is bounded to Android 12 through Android 16");
        PackageInfo info = getTargetContext().getPackageManager().getPackageInfo(PACKAGE, 0);
        long version = info.getLongVersionCode();
        check((version == 22L || ("capture".equals(mode) && version == 21L)) &&
            (info.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0,
            "Requires final non-debuggable 1.3.0 code 22; source code 21 allowed only for capture");
        File baseline = new File(getTargetContext().getExternalFilesDir(null), "verification/upgrade-1.3.0-before.json");
        check(baseline.isFile(), "Capture source versionCode 21 upgrade baseline first");
        JSONObject snapshot = new JSONObject(new String(Files.readAllBytes(baseline.toPath()), StandardCharsets.UTF_8));
        check(snapshot.getLong("installedVersion") == 21L && snapshot.getJSONObject("database").getInt("userVersion") == 5,
            "Wrong upgrade source version/schema");
        try (SQLiteDatabase db = database()) { check(db.getVersion() == 5, "Expected unchanged schema 5"); }
    }

    private void capture() throws Exception {
        if (phaseFile.isFile()) check(phase().optBoolean("cleaned", false), "Cleanup previous experiment before capture");
        SharedPreferences settings = preferences(PREFS);
        check(settings.getBoolean("enabled", true), "Initial daily review must be enabled by default");
        check(settings.getInt("minute", 1200) == 1200, "Initial default time must be 20:00");
        check(settings.getString("sound_uri", null) == null, "Initial sound must use the system default");
        for (StatusBarNotification item : notifications().getActiveNotifications()) {
            check(!ownNotification(item), "Refusing to overwrite or cancel an existing daily review notification; finish its UI first");
        }
        JSONObject before;
        try (SQLiteDatabase db = database()) {
            before = databaseSnapshot(db);
            check(before.getJSONObject("tasks").getJSONArray("columns").length() == 23, "Expected all 23 typed task columns");
        }
        JSONObject phase = new JSONObject().put("format", 1).put("capturedAt", System.currentTimeMillis())
            .put("sdk", Build.VERSION.SDK_INT).put("cleaned", false).put("originalDatabase", before)
            .put("originalDailySettings", snapshotPreferences(PREFS)).put("originalDailyState", snapshotPreferences(STATE))
            .put("originalAlertsUi", snapshotPreferences("alerts_ui")).put("originalAlertsState", snapshotPreferences("alerts_state"));
        savePhase(phase);
        assertOriginals(phase);
        write("daily-review-capture-settings.json", snapshotPreferences(PREFS).toString(2));
        write("daily-review-capture-state.json", snapshotPreferences(STATE).toString(2));
        report.append("PASS: enabled=true, default time=20:00 and system-default sound; captured both complete typed daily preference maps durably without writes to any order or existing reminder map\n");
        report.append("Host next: change time to 1-5 minutes ahead and select a concrete notification sound through the real app/system UI; run armed. Do not send a test notification or directly call the scheduler.\n");
    }

    private void armed() throws Exception {
        JSONObject phase = livePhase();
        assertOriginals(phase);
        SharedPreferences settings = preferences(PREFS), state = preferences(STATE);
        check(settings.getBoolean("enabled", true), "Real UI did not keep daily review enabled");
        int minute = settings.getInt("minute", 1200);
        String sound = settings.getString("sound_uri", null);
        check(minute >= 0 && minute < 1440, "Saved daily time invalid");
        if (Boolean.parseBoolean(arguments.getString("expectedSoundCustom", "true"))) {
            check(sound != null && !sound.trim().isEmpty() && !RingtoneManager.isDefault(Uri.parse(sound)),
                "Choose a concrete notification sound through the native system sound picker first");
        }
        long wake = state.getLong("wake", 0), now = System.currentTimeMillis();
        check(wake - now >= 60_000L && wake - now <= 300_000L, "Real UI must arm a future daily alarm 1-5 minutes ahead; wake=" + wake + ", now=" + now);
        ZoneId zone = ZoneId.systemDefault();
        ZonedDateTime local = Instant.ofEpochMilli(wake).atZone(zone);
        check(local.getHour() * 60 + local.getMinute() == minute && local.getSecond() == 0, "Armed alarm differs from saved local time");
        check(local.toLocalDate().toString().equals(state.getString("armed_date", "")), "Armed date does not match actual trigger date");
        check(zone.getId().equals(state.getString("armed_zone", "")), "Armed zone does not match device zone");
        check(state.getInt("armed_minute", -1) == minute, "Armed minute differs from real UI setting");
        assertSystemAccess();
        NotificationChannel channel = discoverChannel(sound);
        check(channel.getImportance() != NotificationManager.IMPORTANCE_NONE, "Daily notification channel is disabled");
        assertChannelSound(channel, sound);
        check(channel.getId().equals(state.getString("armed_sound", "")), "Armed sound channel differs from selected sound's actual channel");
        Intent intent = dailyAlarmIntent();
        PendingIntent existing = PendingIntent.getBroadcast(getTargetContext(), alarmRequestCode(), intent,
            PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        check(existing != null, "Production daily alarm PendingIntent identity is absent");
        phase.put("armedAt", now).put("armedWake", wake).put("armedDate", local.toLocalDate().toString())
            .put("armedZone", zone.getId()).put("armedMinute", minute)
            .put("armedSound", sound == null ? JSONObject.NULL : sound).put("channelId", channel.getId())
            .put("armedSettings", snapshotPreferences(PREFS)).put("armedState", snapshotPreferences(STATE));
        savePhase(phase);
        write("daily-review-armed-system-access.json", systemAccess().toString(2));
        write("daily-review-armed-settings.json", snapshotPreferences(PREFS).toString(2));
        write("daily-review-armed-state.json", snapshotPreferences(STATE).toString(2));
        report.append("PASS: real UI persisted time/sound and armed future alarm identity; runtime/app/daily-channel/exact authorization allowed; channel sound matches selected URI; wake=")
            .append(local).append("; channel=").append(channel.getId()).append("; sound=").append(sound).append('\n');
        report.append("Host next: HOME, am kill the app (never force-stop), wait until wake, then run check.\n");
    }

    private void verifyNotificationAndTap() throws Exception {
        JSONObject phase = livePhase();
        check(phase.has("armedWake"), "Run armed after real UI configuration first");
        long wake = phase.getLong("armedWake");
        check(System.currentTimeMillis() >= wake, "Wait for the real system alarm before checking");
        assertOriginals(phase);
        StatusBarNotification delivered = null;
        for (int retry = 0; retry < 150; retry++) {
            delivered = null;
            int count = 0;
            for (StatusBarNotification item : notifications().getActiveNotifications()) {
                if (ownNotification(item)) { delivered = item; count++; }
            }
            check(count <= 1, "More than one daily review notification is active");
            if (delivered != null) break;
            SystemClock.sleep(200L);
        }
        check(delivered != null, "Real background system alarm did not post the daily review notification");
        Notification notification = delivered.getNotification();
        check(TITLE.equals(notification.extras.getString(Notification.EXTRA_TITLE)), "Unexpected daily review title");
        check(notification.contentIntent != null, "Daily review notification has no destination");
        check(phase.getString("channelId").equals(notification.getChannelId()), "Delivery used a different sound channel");
        check(delivered.getPostTime() >= wake && delivered.getPostTime() <= wake + 60_000L,
            "Real alarm delivery was not within 60 seconds of armed wake");
        SharedPreferences state = preferences(STATE);
        check(phase.getString("armedDate").equals(state.getString("last_date", "")), "Delivered date was not recorded to prevent repeats");
        long nextWake = state.getLong("wake", 0);
        LocalDate nextDate = Instant.ofEpochMilli(nextWake).atZone(ZoneId.of(phase.getString("armedZone"))).toLocalDate();
        check(nextWake > wake && nextDate.isAfter(LocalDate.parse(phase.getString("armedDate"))), "Delivery did not arm a later local day");
        assertSame("Daily settings after background delivery", phase.getJSONObject("armedSettings"), snapshotPreferences(PREFS));
        String sound = phase.isNull("armedSound") ? null : phase.getString("armedSound");
        assertChannelSound(notifications().getNotificationChannel(phase.getString("channelId")), sound);
        phase.put("deliveredAt", delivered.getPostTime()).put("nextWakeAfterDelivery", nextWake);
        savePhase(phase);
        write("daily-review-delivered-state.json", snapshotPreferences(STATE).toString(2));
        report.append("PASS: one real background daily notification, correct title/channel/sound, postTime within 60 seconds; last_date recorded and next alarm moved to a later local day\n");
        tapNativeNotification(TITLE, "daily-review-01-system-shade");
        awaitReviewBoard();
        screenshot("daily-review-02-today-board");
        write("daily-review-check-board-windows.txt", dumpWindows());
        assertOriginals(phase);
        check(phase.getString("armedDate").equals(preferences(STATE).getString("last_date", "")), "Notification navigation lost the daily deduplication ledger");
        for (StatusBarNotification item : notifications().getActiveNotifications()) {
            check(!ownNotification(item), "Daily review reposted after opening its own notification");
        }
        phase.put("checked", true).put("checkedAt", System.currentTimeMillis());
        savePhase(phase);
        report.append("PASS: real finger touch on the native notification opened the board with all statuses selected and today's range; no order, furnace, SQL preference or order-reminder preference changed; no same-day repost\n");
    }

    private void cleanup() throws Exception {
        JSONObject phase = livePhase();
        assertOriginals(phase);
        AlarmManager alarm = getTargetContext().getSystemService(AlarmManager.class);
        PendingIntent wake = PendingIntent.getBroadcast(getTargetContext(), alarmRequestCode(), dailyAlarmIntent(),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        alarm.cancel(wake);
        restorePreferences(PREFS, phase.getJSONObject("originalDailySettings"));
        restorePreferences(STATE, phase.getJSONObject("originalDailyState"));
        long originalWake = preferences(STATE).getLong("wake", 0);
        if (originalWake > System.currentTimeMillis()) {
            SharedPreferences restored = preferences(STATE);
            Intent original = dailyAlarmIntent().putExtra("wake", originalWake)
                .putExtra("date", restored.getString("armed_date", null))
                .putExtra("zone", restored.getString("armed_zone", null))
                .putExtra("minute", restored.getInt("armed_minute", -1))
                .putExtra("sound", restored.getString("armed_sound", null));
            wake = PendingIntent.getBroadcast(getTargetContext(), alarmRequestCode(), original,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            if (Build.VERSION.SDK_INT < 31 || alarm.canScheduleExactAlarms()) {
                try { alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, originalWake, wake); }
                catch (SecurityException denied) { alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, originalWake, wake); }
            } else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, originalWake, wake);
        }
        notifications().cancel(TAG, NOTIFICATION_ID);
        assertSame("Daily settings restored exactly", phase.getJSONObject("originalDailySettings"), snapshotPreferences(PREFS));
        assertSame("Daily scheduler ledger restored exactly", phase.getJSONObject("originalDailyState"), snapshotPreferences(STATE));
        assertOriginals(phase);
        phase.put("cleaned", true).put("cleanedAt", System.currentTimeMillis());
        savePhase(phase);
        report.append("PASS: both complete typed daily preference maps and original future alarm restored; only daily-review tag/id cancelled; all original typed SQLite/order reminder maps remain exactly unchanged\n");
        report.append("Host next: strict UpgradeInstrumentation verify fromVersion=21 toVersion=22 label=1.3.0 before optional Main launch.\n");
    }

    private void assertSystemAccess() throws Exception {
        JSONObject access = systemAccess();
        check(access.getBoolean("runtimeNotificationGranted") && access.getBoolean("appNotificationsEnabled") && access.getBoolean("exactAlarmsAllowed"),
            "Notification runtime/app/exact authorization is missing: " + access);
    }

    private JSONObject systemAccess() throws Exception {
        return new JSONObject().put("sdk", Build.VERSION.SDK_INT)
            .put("runtimeNotificationGranted", Build.VERSION.SDK_INT < 33 || getTargetContext().checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
            .put("appNotificationsEnabled", notifications().areNotificationsEnabled())
            .put("exactAlarmsAllowed", Build.VERSION.SDK_INT < 31 || getTargetContext().getSystemService(AlarmManager.class).canScheduleExactAlarms());
    }

    private NotificationChannel discoverChannel(String sound) {
        String id = arguments.getString("channelId", preferences(STATE).getString("armed_sound", ""));
        if (!id.isEmpty()) {
            NotificationChannel selected = notifications().getNotificationChannel(id);
            check(selected != null, "Specified production channel is missing: " + id);
            return selected;
        }
        List<NotificationChannel> matches = new ArrayList<>();
        for (NotificationChannel candidate : notifications().getNotificationChannels()) {
            if ((candidate.getId().startsWith("daily_review") || String.valueOf(candidate.getName()).contains("每日回顾")) &&
                candidate.getImportance() != NotificationManager.IMPORTANCE_NONE && channelSoundMatches(candidate, sound)) matches.add(candidate);
        }
        check(matches.size() == 1, "Cannot uniquely discover daily sound channel; supply -e channelId after observing production state");
        return matches.get(0);
    }

    private static boolean channelSoundMatches(NotificationChannel channel, String selected) {
        if (channel == null) return false;
        Uri expected = selected == null ? RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) : Uri.parse(selected);
        return expected.equals(channel.getSound());
    }
    private static void assertChannelSound(NotificationChannel channel, String selected) {
        check(channelSoundMatches(channel, selected), "Actual Android NotificationChannel.sound differs from the real UI-selected sound");
    }
    private static boolean ownNotification(StatusBarNotification item) { return TAG.equals(item.getTag()) && item.getId() == NOTIFICATION_ID; }
    private SharedPreferences preferences(String name) { return getTargetContext().getSharedPreferences(name, Context.MODE_PRIVATE); }
    private NotificationManager notifications() { return getTargetContext().getSystemService(NotificationManager.class); }
    private int alarmRequestCode() { return Integer.parseInt(arguments.getString("alarmRequestCode", "1300")); }
    private Intent dailyAlarmIntent() {
        return new Intent(arguments.getString("alarmAction", "com.toastcalendar.app.DAILY_REVIEW_WAKE"))
            .setComponent(new ComponentName(PACKAGE, arguments.getString("alarmReceiver", "com.toastcalendar.app.alerts.DailyReviewReceiver")))
            .setData(Uri.parse(arguments.getString("alarmData", "toast-calendar://daily-review/wake")));
    }

    private JSONObject phase() throws Exception {
        check(phaseFile.isFile(), "Run capture first");
        JSONObject value = new JSONObject(new String(Files.readAllBytes(phaseFile.toPath()), StandardCharsets.UTF_8));
        check(value.getInt("format") == 1, "Unsupported daily phase record");
        return value;
    }
    private JSONObject livePhase() throws Exception {
        JSONObject value = phase();
        check(!value.optBoolean("cleaned", false), "Capture a live experiment first");
        return value;
    }
    private void savePhase(JSONObject phase) throws Exception {
        AtomicFile atomic = new AtomicFile(phaseFile);
        FileOutputStream output = atomic.startWrite();
        try { output.write(phase.toString(2).getBytes(StandardCharsets.UTF_8)); atomic.finishWrite(output); }
        catch (Throwable failure) { atomic.failWrite(output); throw failure; }
    }
    private SQLiteDatabase database() {
        File file = getTargetContext().getDatabasePath("toast-calendar.db");
        check(file.isFile(), "Existing database missing");
        return SQLiteDatabase.openDatabase(file.getPath(), null, SQLiteDatabase.OPEN_READONLY);
    }
    private static JSONObject databaseSnapshot(SQLiteDatabase db) throws Exception {
        return new JSONObject().put("version", db.getVersion())
            .put("tasks", query(db, "SELECT * FROM tasks ORDER BY position,id", null))
            .put("furnace", query(db, "SELECT * FROM furnace ORDER BY position,id", null))
            .put("preferences", query(db, "SELECT * FROM preferences ORDER BY key", null));
    }
    private void assertOriginals(JSONObject phase) throws Exception {
        try (SQLiteDatabase db = database()) {
            JSONObject current = databaseSnapshot(db);
            write("daily-review-" + mode + "-database-current.json", current.toString(2));
            assertSame("Every original typed task/furnace/SQL preference field", phase.getJSONObject("originalDatabase"), current);
        }
        assertSame("Original order reminder UI map", phase.getJSONObject("originalAlertsUi"), snapshotPreferences("alerts_ui"));
        assertSame("Original order reminder scheduler map", phase.getJSONObject("originalAlertsState"), snapshotPreferences("alerts_state"));
    }

    private void awaitReviewBoard() {
        for (int retry = 0; retry < 100; retry++) {
            AccessibilityNodeInfo all = findVisible("全部", false);
            if (findVisible("看板", false) != null && findVisible("今天 ▾", false) != null &&
                all != null && selectedBySelfOrParent(all) && findVisible("订单标题", true) == null) return;
            SystemClock.sleep(150L);
        }
        throw new IllegalStateException("Native daily notification did not open the all-status today board");
    }
    private static boolean selectedBySelfOrParent(AccessibilityNodeInfo node) {
        for (int depth = 0; node != null && depth < 5; depth++, node = node.getParent()) if (node.isSelected()) return true;
        return false;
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
            .append(" selected=").append(node.isSelected()).append(" clickable=").append(node.isClickable()).append(" visible=").append(node.isVisibleToUser())
            .append(" actions=").append(node.getActionList()).append(" bounds=").append(bounds).append('\n');
        for (int i = 0; i < node.getChildCount(); i++) dumpNode(node.getChild(i), out, depth + 1);
    }

    private void write(String name, String value) throws Exception {
        Files.write(new File(directory, name).toPath(), value.getBytes(StandardCharsets.UTF_8));
    }
    private void writeReport() throws Exception { write("daily-review-" + mode + "-report.txt", report.toString()); }
    private void finishWith(int code) { Bundle result = new Bundle(); result.putString("stream", report.toString()); finish(code, result); }
    private static void check(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
}
