package com.toastcalendar.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Base64;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import java.util.HashSet;
import java.util.Set;

/**
 * Framework-only regression of child completion against the final, minified APK.
 * The five exact phase-recorded IDs are the only mutable order records. A real
 * accessibility search and finger taps exercise the board; raw typed SQLite
 * snapshots prove unrelated records survive. No production/Kotlin type is used.
 *
 * Modes: prepare (source version 20 or final 21), ui, reopen, check, diagnose, cleanup.
 * Capture UpgradeInstrumentation's 1.2.4 source baseline before prepare. After
 * cleanup run its strict verification before launching Main again.
 */
public final class BoardCompletion124Instrumentation extends Instrumentation {
    private static final String PACKAGE = "com.toastcalendar.nativeapp";
    private static final String PREFIX = "verification-board-124-";
    private static final String WAKE_ACTION = "com.toastcalendar.app.ALERT_WAKE";
    private static final String[] ID_FIELDS = {"parentId", "firstId", "secondId", "contextId", "contextChildId"};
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
        mode = arguments.getString("mode", "ui");
        try {
            guard();
            directory = new File(getTargetContext().getExternalFilesDir(null), "verification-1.2.4/board-completion");
            check(directory.isDirectory() || directory.mkdirs(), "Cannot create board report directory");
            phaseFile = new File(directory, "board-completion-phase.json");
            AccessibilityServiceInfo service = getUiAutomation().getServiceInfo();
            service.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
            getUiAutomation().setServiceInfo(service);
            switch (mode) {
                case "prepare": prepare(); break;
                case "ui": exerciseBoard(); break;
                case "reopen": verifyReopenedBoard(); break;
                case "check": verifyFinalState(); break;
                case "diagnose": try (SQLiteDatabase db = database(false)) { assertOriginalDatabase(db, phase()); } break;
                case "cleanup": cleanup(); break;
                default: throw new IllegalArgumentException("Use prepare, ui, reopen, check, diagnose or cleanup");
            }
            writeReport(mode);
            finishWith(Activity.RESULT_OK);
        } catch (Throwable failure) {
            report.append("FAIL: ").append(android.util.Log.getStackTraceString(failure)).append('\n');
            if (directory != null) {
                try { writeReport(mode); } catch (Throwable ignored) { }
                try { screenshot("board-" + mode + "-failure"); } catch (Throwable ignored) { }
                try { write("board-" + mode + "-windows.txt", dumpWindows()); } catch (Throwable ignored) { }
            }
            finishWith(Activity.RESULT_CANCELED);
        }
    }

    private void guard() throws Exception {
        String fingerprint = Build.FINGERPRINT.toLowerCase(Locale.ROOT);
        check((fingerprint.contains("generic") || fingerprint.contains("emulator") || fingerprint.contains("emu64") || fingerprint.contains("sdk_gphone"))
            && ("ranchu".equals(Build.HARDWARE) || "goldfish".equals(Build.HARDWARE)), "Board probe is restricted to an Android emulator");
        check(PACKAGE.equals(getTargetContext().getPackageName()), "Unexpected target package");
        check(Build.VERSION.SDK_INT >= 31 && Build.VERSION.SDK_INT <= 36, "Probe is bounded to Android 12 through Android 16");
        PackageInfo info = getTargetContext().getPackageManager().getPackageInfo(PACKAGE, 0);
        long version = info.getLongVersionCode();
        check((version == 21L || ("prepare".equals(mode) && version == 20L)) &&
            (info.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0,
            "Requires final non-debuggable 1.2.4 versionCode 21; source versionCode 20 is allowed only for prepare");
        File baseline = new File(getTargetContext().getExternalFilesDir(null), "verification/upgrade-1.2.4-before.json");
        check(baseline.isFile(), "Capture source versionCode 20 upgrade baseline first");
        JSONObject snapshot = new JSONObject(new String(Files.readAllBytes(baseline.toPath()), StandardCharsets.UTF_8));
        check(snapshot.getLong("installedVersion") == 20L && snapshot.getJSONObject("database").getInt("userVersion") == 5,
            "Wrong upgrade source version/schema");
        try (SQLiteDatabase db = database(false)) { check(db.getVersion() == 5, "Expected unchanged schema 5"); }
    }

    private void prepare() throws Exception {
        if (phaseFile.isFile()) check(phase().optBoolean("cleaned", false), "Cleanup the previous owned experiment before prepare");
        long now = System.currentTimeMillis();
        String run = Long.toString(now), titlePrefix = "B124" + run;
        JSONObject before;
        try (SQLiteDatabase db = database(false)) {
            check(count(db, "SELECT COUNT(*) FROM tasks WHERE substr(id,1," + PREFIX.length() + ")='" + PREFIX + "'") == 0,
                "Previous owned fixtures remain; cleanup first");
            before = databaseSnapshot(db, null);
            check(before.getJSONObject("tasks").getJSONArray("columns").length() == 23, "Expected all 23 typed task columns");
        }
        JSONObject phase = new JSONObject().put("format", 1).put("createdAt", now).put("cleaned", false)
            .put("parentId", PREFIX + run + "-parent").put("firstId", PREFIX + run + "-first")
            .put("secondId", PREFIX + run + "-second").put("contextId", PREFIX + run + "-context")
            .put("contextChildId", PREFIX + run + "-context-child")
            .put("groupQuery", titlePrefix + "A").put("contextQuery", titlePrefix + "B")
            .put("parentTitle", titlePrefix + "A 父订单").put("firstTitle", titlePrefix + "A 子订单一")
            .put("secondTitle", titlePrefix + "A 子订单二").put("contextTitle", titlePrefix + "B 进行中父订单")
            .put("contextChildTitle", titlePrefix + "B 唯一子订单")
            .put("originalCount", before.getJSONObject("tasks").getJSONArray("rows").length())
            .put("originalDatabase", before).put("originalAlertsUi", snapshotPreferences("alerts_ui"))
            .put("originalAlertsState", snapshotPreferences("alerts_state"));
        // The recovery record is durable before inserting even one fixture.
        Files.write(phaseFile.toPath(), phase.toString(2).getBytes(StandardCharsets.UTF_8));
        String[] ids = ownIds(phase);
        try (SQLiteDatabase db = database(true)) {
            long position = count(db, "SELECT COALESCE(MAX(position), -1) FROM tasks") + 1;
            db.beginTransaction();
            try {
                db.insertOrThrow("tasks", null, base(ids[0], phase.getString("parentTitle"), null, "PENDING", position, now));
                db.insertOrThrow("tasks", null, base(ids[1], phase.getString("firstTitle"), ids[0], "PENDING", position + 1, now));
                db.insertOrThrow("tasks", null, base(ids[2], phase.getString("secondTitle"), ids[0], "PENDING", position + 2, now));
                db.insertOrThrow("tasks", null, base(ids[3], phase.getString("contextTitle"), null, "IN_PROGRESS", position + 3, now));
                db.insertOrThrow("tasks", null, base(ids[4], phase.getString("contextChildTitle"), ids[3], "PENDING", position + 4, now));
                assertOriginalDatabase(db, phase);
                check(count(db, "SELECT COUNT(*) FROM tasks") == phase.getLong("originalCount") + 5, "Fixture row count mismatch");
                db.setTransactionSuccessful();
            } finally { db.endTransaction(); }
        }
        assertSame("prepare did not modify alerts_ui", phase.getJSONObject("originalAlertsUi"), snapshotPreferences("alerts_ui"));
        assertSame("prepare did not modify alerts_state", phase.getJSONObject("originalAlertsState"), snapshotPreferences("alerts_state"));
        report.append("PASS: inserted exactly five owned orders, all alert_settings=NULL; original 23-column typed order rows, furnace, SQL preferences and reminder preference maps unchanged\n");
        report.append("Host next: install final code 21 without clearing data if prepared on source code 20; run mode=ui. Search queries: ")
            .append(phase.getString("groupQuery")).append(" / ").append(phase.getString("contextQuery")).append('\n');
    }

    private static ContentValues base(String id, String title, String parent, String status, long position, long now) {
        ContentValues values = new ContentValues();
        values.put("id", id); values.put("title", title); values.putNull("quantity"); values.putNull("bake"); values.putNull("urgency");
        values.put("guest", "WORK"); values.putNull("deadline"); values.put("notes", "Self-owned emulator board completion verification fixture");
        if (parent == null) values.putNull("parent_id"); else values.put("parent_id", parent);
        values.put("status", status); values.putNull("schedule_date"); values.putNull("start_minute"); values.putNull("end_minute");
        values.put("all_day", 0); values.put("created_at", now); values.putNull("completed_at"); values.put("position", position);
        values.putNull("schedule_end_date"); values.putNull("repeat_rule"); values.putNull("repeat_series_id");
        values.putNull("repeat_occurrence_date"); values.put("repeat_cancelled", 0); values.putNull("alert_settings");
        return values;
    }

    private void exerciseBoard() throws Exception {
        JSONObject phase = phase();
        check(!phase.optBoolean("cleaned", false), "Prepare a live experiment first");
        try (SQLiteDatabase db = database(false)) {
            assertOriginalDatabase(db, phase);
            for (String field : ID_FIELDS) assertStatus(db, ownedId(phase, field), field.equals("contextId") ? "IN_PROGRESS" : "PENDING");
        }
        Intent main = new Intent().setComponent(new ComponentName(PACKAGE, "com.toastcalendar.app.MainActivity"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        getTargetContext().startActivity(main);
        awaitVisible("看板", false, "Main did not display board tab");
        tapLabel("看板", false);
        tapLabel("搜索订单", true);
        setSearch(phase.getString("groupQuery"));
        ensureChildrenVisible(phase.getString("parentTitle"), phase.getString("firstTitle"));
        assertBoardChildren(phase, 0, false);
        screenshot("board-initial-0-of-2");
        tapLabel("完成 " + phase.getString("firstTitle"), true);
        awaitStatus(phase.getString("firstId"), "DONE");
        assertBoardChildren(phase, 1, true);
        screenshot("board-completed-first-1-of-2");
        tapLabel("完成 " + phase.getString("secondTitle"), true);
        awaitStatus(phase.getString("secondId"), "DONE");
        assertBoardChildren(phase, 2, true);
        awaitVisible("重新打开 " + phase.getString("secondTitle"), true, "Second completed child was removed");
        screenshot("board-completed-both-2-of-2");
        tapLabel("重新打开 " + phase.getString("firstTitle"), true);
        awaitStatus(phase.getString("firstId"), "PENDING");
        assertBoardChildren(phase, 1, false);
        awaitVisible("重新打开 " + phase.getString("secondTitle"), true, "Other completed child disappeared after reopening sibling");
        screenshot("board-reopened-first-1-of-2");
        setSearch(phase.getString("contextQuery"));
        ensureChildrenVisible(phase.getString("contextTitle"), phase.getString("contextChildTitle"));
        awaitVisible("1 个子订单，已完成 0 个", true, "Context parent missing stable 0/1 progress");
        tapLabel("完成 " + phase.getString("contextChildTitle"), true);
        awaitStatus(phase.getString("contextChildId"), "DONE");
        awaitVisible(phase.getString("contextTitle"), false, "Context parent vanished after its only child completed");
        awaitVisible(phase.getString("contextChildTitle"), false, "Context child title vanished after completion");
        awaitVisible("重新打开 " + phase.getString("contextChildTitle"), true, "Completed context child cannot be reopened from its checkbox");
        awaitVisible("1 个子订单，已完成 1 个", true, "Context parent progress did not become 1/1");
        screenshot("board-context-completed-1-of-1");
        write("board-ui-final-windows.txt", dumpWindows());
        verifyFinalState();
        phase.put("uiVerified", true).put("uiVerifiedAt", System.currentTimeMillis());
        Files.write(phaseFile.toPath(), phase.toString(2).getBytes(StandardCharsets.UTF_8));
        report.append("PASS: real finger checkbox taps retained both completed child rows, advanced stable denominator 0/2→1/2→2/2, reopened one to 1/2, and retained context parent plus sole completed child at 1/1\n");
    }

    private void setSearch(String query) {
        AccessibilityNodeInfo field = null;
        for (int retry = 0; retry < 100; retry++) {
            field = findEditable();
            if (field != null) break;
            SystemClock.sleep(100);
        }
        check(field != null, "Search editable field is unavailable");
        Rect bounds = new Rect(); field.getBoundsInScreen(bounds);
        tap(bounds.exactCenterX(), bounds.exactCenterY());
        SystemClock.sleep(150);
        field = findEditable();
        check(field != null, "Search field disappeared after focus");
        Bundle value = new Bundle(); value.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, query);
        check(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, value), "System rejected setting the search text");
        SystemClock.sleep(500);
        // Search focus can open the IME; BACK hides only that keyboard, retaining search.
        if (hasInputMethodWindow()) {
            check(getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK), "Cannot hide search keyboard");
            SystemClock.sleep(300);
        }
    }

    private void verifyReopenedBoard() throws Exception {
        JSONObject phase = phase();
        check(phase.optBoolean("uiVerified", false), "Complete the initial UI experiment first");
        Intent main = new Intent().setComponent(new ComponentName(PACKAGE, "com.toastcalendar.app.MainActivity"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        getTargetContext().startActivity(main);
        awaitVisible("看板", false, "Reopened application did not display board tab");
        tapLabel("搜索订单", true);
        setSearch(phase.getString("groupQuery"));
        ensureChildrenVisible(phase.getString("parentTitle"), phase.getString("firstTitle"));
        assertBoardChildren(phase, 1, false);
        awaitVisible("重新打开 " + phase.getString("secondTitle"), true, "Reopened application lost checked child");
        screenshot("board-restarted-ordinary-1-of-2");
        setSearch(phase.getString("contextQuery"));
        ensureChildrenVisible(phase.getString("contextTitle"), phase.getString("contextChildTitle"));
        awaitVisible("重新打开 " + phase.getString("contextChildTitle"), true, "Reopened application lost completed context child");
        awaitVisible("1 个子订单，已完成 1 个", true, "Reopened context progress is not 1/1");
        screenshot("board-restarted-context-1-of-1");
        verifyFinalState();
        report.append("PASS: a fresh Main task retained both ordinary child rows and 1/2 progress, plus the completed context child and 1/1 progress, with persisted completion states unchanged\n");
    }

    private boolean hasInputMethodWindow() {
        for (AccessibilityWindowInfo window : getUiAutomation().getWindows()) if (window.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) return true;
        return false;
    }

    private void ensureChildrenVisible(String parentTitle, String childTitle) {
        awaitVisible(parentTitle, false, "Expected parent title was not found in filtered board");
        if (findVisible(childTitle, false) == null) tapLabel("展开子订单 " + parentTitle, true);
        awaitVisible(childTitle, false, "Expected child title was not visible after expansion");
    }

    private void assertBoardChildren(JSONObject phase, int done, boolean firstDone) throws Exception {
        awaitVisible(phase.getString("parentTitle"), false, "Parent disappeared from board");
        awaitVisible(phase.getString("firstTitle"), false, "First child disappeared from board");
        awaitVisible(phase.getString("secondTitle"), false, "Second child disappeared from board");
        awaitVisible((firstDone ? "重新打开 " : "完成 ") + phase.getString("firstTitle"), true, "First child checkbox did not show the expected completion state");
        awaitVisible("2 个子订单，已完成 " + done + " 个", true, "Parent progress did not keep denominator 2 and expected numerator " + done);
        try (SQLiteDatabase db = database(false)) { assertOriginalDatabase(db, phase); assertStatus(db, phase.getString("parentId"), "PENDING"); }
    }

    private void verifyFinalState() throws Exception {
        JSONObject phase = phase();
        try (SQLiteDatabase db = database(false)) {
            assertOriginalDatabase(db, phase);
            assertStatus(db, phase.getString("parentId"), "PENDING");
            assertStatus(db, phase.getString("firstId"), "PENDING");
            assertStatus(db, phase.getString("secondId"), "DONE");
            assertStatus(db, phase.getString("contextId"), "IN_PROGRESS");
            assertStatus(db, phase.getString("contextChildId"), "DONE");
            check(count(db, "SELECT COUNT(*) FROM tasks") == phase.getLong("originalCount") + 5, "Checkbox operation inserted or removed an order");
            String[] ids = ownIds(phase);
            try (Cursor cursor = db.rawQuery("SELECT COUNT(*) FROM tasks WHERE id IN (?,?,?,?,?) AND alert_settings IS NULL", ids)) {
                check(cursor.moveToFirst() && cursor.getInt(0) == 5, "Fixture checkbox toggles changed reminder settings");
            }
            try (Cursor cursor = db.rawQuery("SELECT COUNT(*) FROM tasks WHERE parent_id=?", new String[]{phase.getString("parentId")})) {
                check(cursor.moveToFirst() && cursor.getInt(0) == 2, "Root's child membership changed");
            }
            try (Cursor cursor = db.rawQuery("SELECT COUNT(*) FROM tasks WHERE parent_id=?", new String[]{phase.getString("contextId")})) {
                check(cursor.moveToFirst() && cursor.getInt(0) == 1, "Context parent's child membership changed");
            }
        }
        report.append("PASS: final SQL states are PENDING/DONE for ordinary children and DONE for sole context child; parents retain PENDING/IN_PROGRESS, all five rows/relationships retained; every unrelated typed database field and order preserved\n");
    }

    private void awaitStatus(String id, String status) {
        for (int retry = 0; retry < 100; retry++) {
            try (SQLiteDatabase db = database(false); Cursor cursor = db.rawQuery("SELECT status FROM tasks WHERE id=?", new String[]{id})) {
                if (cursor.moveToFirst() && status.equals(cursor.getString(0))) return;
            }
            SystemClock.sleep(100);
        }
        throw new IllegalStateException("Saved status did not become " + status + " for " + id);
    }

    private static void assertStatus(SQLiteDatabase db, String id, String status) {
        try (Cursor cursor = db.rawQuery("SELECT status,completed_at FROM tasks WHERE id=?", new String[]{id})) {
            check(cursor.moveToFirst() && status.equals(cursor.getString(0)), "Unexpected status for " + id + ": expected " + status);
            check("DONE".equals(status) ? !cursor.isNull(1) : cursor.isNull(1), "Completion timestamp inconsistent with status for " + id);
        }
    }

    private void cleanup() throws Exception {
        JSONObject phase = phase();
        if (phase.optBoolean("cleaned", false)) {
            try (SQLiteDatabase db = database(false)) { assertSame("Already-cleaned original database", phase.getJSONObject("originalDatabase"), databaseSnapshot(db, null)); }
            report.append("PASS: cleanup is already complete; no mutation performed\n"); return;
        }
        String[] ids = ownIds(phase);
        try (SQLiteDatabase db = database(true)) {
            db.beginTransaction();
            try {
                boolean renumbered = assertOriginalDatabase(db, phase);
                int removed = db.delete("tasks", "id IN (?,?,?,?,?)", ids);
                check(removed >= 0 && removed <= 5, "Cleanup touched unexpected rows");
                if (renumbered) {
                    JSONObject tasks = phase.getJSONObject("originalDatabase").getJSONObject("tasks");
                    JSONArray columns = tasks.getJSONArray("columns"), rows = tasks.getJSONArray("rows");
                    int idColumn = columnIndex(columns, "id"), positionColumn = columnIndex(columns, "position");
                    for (int index = 0; index < rows.length(); index++) {
                        JSONArray row = rows.getJSONArray(index); ContentValues position = new ContentValues();
                        position.put("position", row.getJSONObject(positionColumn).getLong("value"));
                        check(db.update("tasks", position, "id=?", new String[]{row.getJSONObject(idColumn).getString("value")}) == 1, "Cannot restore exact original ordering position");
                    }
                    report.append("INFO: restored original position values only after proving all other 22 fields, IDs and rank order unchanged\n");
                }
                assertSame("Original database after cleanup", phase.getJSONObject("originalDatabase"), databaseSnapshot(db, null));
                db.setTransactionSuccessful();
                report.append("PASS: precisely removed ").append(removed).append(" self-owned fixture rows; original raw SQLite snapshot matches exactly\n");
            } finally { db.endTransaction(); }
        }
        restorePreferences("alerts_ui", phase.getJSONObject("originalAlertsUi"));
        restorePreferences("alerts_state", phase.getJSONObject("originalAlertsState"));
        assertSame("alerts_ui restore", phase.getJSONObject("originalAlertsUi"), snapshotPreferences("alerts_ui"));
        assertSame("alerts_state restore", phase.getJSONObject("originalAlertsState"), snapshotPreferences("alerts_state"));
        restoreOriginalAlarm();
        phase.put("cleaned", true); Files.write(phaseFile.toPath(), phase.toString(2).getBytes(StandardCharsets.UTF_8));
        report.append("PASS: scheduler/UI preference maps restored exactly; reconstructed original future wake if present; no notification cancellation or permission mutation\n");
    }

    private JSONObject phase() throws Exception {
        check(phaseFile.isFile(), "Run mode=prepare first");
        JSONObject value = new JSONObject(new String(Files.readAllBytes(phaseFile.toPath()), StandardCharsets.UTF_8));
        check(value.getInt("format") == 1, "Unsupported phase format"); ownIds(value); return value;
    }
    private static String[] ownIds(JSONObject phase) throws Exception {
        String[] ids = new String[ID_FIELDS.length]; Set<String> unique = new HashSet<>();
        for (int index = 0; index < ID_FIELDS.length; index++) { ids[index] = ownedId(phase, ID_FIELDS[index]); check(unique.add(ids[index]), "Duplicate owned fixture ID"); }
        return ids;
    }
    private static String ownedId(JSONObject phase, String field) throws Exception {
        String id = phase.getString(field), run = Long.toString(phase.getLong("createdAt"));
        check(id.startsWith(PREFIX + run + "-") && id.matches("verification-board-124-[0-9]+-(parent|first|second|context|context-child)"), "Refusing to mutate unowned fixture ID");
        return id;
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

        // The real checkbox Save exercises the repository's longstanding bulk write:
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
        report.append("INFO: real checkbox Save renumbered original positions by unchanged row rank; all original IDs, all other 22 typed task columns, furnace and SQL preferences remain identical\n");
        return true;
    }
    private static int columnIndex(JSONArray columns, String name) throws Exception {
        for (int index = 0; index < columns.length(); index++) if (name.equals(columns.getString(index))) return index;
        throw new IllegalStateException("Required original task column missing: " + name);
    }
    private static JSONObject databaseSnapshot(SQLiteDatabase database, String[] exclude) throws Exception {
        return new JSONObject().put("version", database.getVersion())
            .put("tasks", query(database, "SELECT * FROM tasks" + (exclude == null ? "" : " WHERE id NOT IN (?,?,?,?,?)") + " ORDER BY position,id", exclude))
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
        if (Build.VERSION.SDK_INT < 33 && !node.refresh()) return null;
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
        // Compose may merge a progress description or title with a clickable
        // ancestor. Exact line matching retains unambiguous fixture identities
        // while accepting Android's newline/comma description concatenation.
        if (node.isVisibleToUser() && (semanticPartEquals(node.getContentDescription(), value) ||
            (!descriptionOnly && semanticPartEquals(node.getText(), value)))) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo result = findIn(node.getChild(i), value, descriptionOnly);
            if (result != null) return result;
        }
        return null;
    }

    private static boolean semanticPartEquals(CharSequence text, String expected) {
        if (text == null) return false;
        String value = text.toString();
        if (expected.equals(value)) return true;
        for (String part : value.split("[\\n\\r]+")) if (expected.equals(part.trim())) return true;
        // A nested contentDescription can be flattened onto a labeled row.
        return value.endsWith("; " + expected) || value.endsWith(", " + expected);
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

    private void writeReport(String mode) throws Exception { write("board-completion-" + mode + "-report.txt", report.toString()); }
    private void finishWith(int code) { Bundle result = new Bundle(); result.putString("stream", report.toString()); finish(code, result); }
    private static void check(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
}
