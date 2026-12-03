package com.toastcalendar.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Build;
import android.os.Bundle;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Framework-only upgrade probe, usable against both minified product APKs with the same certificate.
 * Java is intentional: this runner cannot depend on Kotlin helpers renamed in the original APK.
 * It never clears data and refuses to seed a nonempty database or a physical device.
 * Optional arguments: fromVersion (default 1), toVersion (default 2), label (default 1.0.1), strictViewport (default false).
 * Snapshot and verify open the existing database read-only; only explicit seed writes fixture data.
 */
public final class UpgradeInstrumentation extends Instrumentation {
    private static final String PACKAGE = "com.toastcalendar.nativeapp";
    private static final String DATABASE = "toast-calendar.db";
    private String mode = "snapshot";
    private long fromVersion = 1L;
    private long toVersion = 2L;
    private String label = "1.0.1";
    private Bundle runnerArguments;
    private File outputDirectory;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        runnerArguments = arguments == null ? new Bundle() : new Bundle(arguments);
        start();
    }

    @Override public void onStart() {
        StringBuilder report = new StringBuilder();
        try {
            readArguments();
            check(PACKAGE.equals(getTargetContext().getPackageName()), "Unexpected target package");
            requireEmulator();
            File external = getTargetContext().getExternalFilesDir(null);
            check(external != null, "External files directory is unavailable");
            outputDirectory = new File(external, "verification");
            check(outputDirectory.isDirectory() || outputDirectory.mkdirs(), "Cannot create verification output directory");
            long version = installedVersion();
            String beforeName = "upgrade-" + label + "-before.json";
            report.append("Target: ").append(PACKAGE).append(" versionCode=").append(version).append("; mode=").append(mode)
                .append("; upgrade=").append(fromVersion).append(" -> ").append(toVersion).append("; label=").append(label).append('\n');
            switch (mode) {
                case "seed":
                    check(version == fromVersion, "Seed requires source versionCode " + fromVersion + " APK");
                    seed();
                    writeJson(beforeName, snapshot());
                    report.append("PASS: seeded 5 orders, 5 furnace slots and preferences without deleting data\n");
                    report.append("PASS: saved typed baseline ").append(beforeName).append('\n');
                    break;
                case "snapshot":
                    check(version == fromVersion, "Only source versionCode " + fromVersion + " APK may create or replace the before snapshot");
                    writeJson(beforeName, snapshot());
                    report.append("PASS: saved typed baseline ").append(beforeName).append(" from existing data without seeding or database writes\n");
                    break;
                case "verify":
                case "verify-ui":
                    check(version == toVersion, "Verification requires upgraded versionCode " + toVersion + " APK");
                    File baselineFile = new File(outputDirectory, beforeName);
                    check(baselineFile.isFile(), "Missing source APK baseline; snapshot versionCode " + fromVersion + " first");
                    JSONObject before = new JSONObject(new String(Files.readAllBytes(baselineFile.toPath()), StandardCharsets.UTF_8));
                    JSONObject after = snapshot();
                    writeJson("upgrade-" + label + "-" + mode + "-after.json", after);
                    check(before.getInt("format") == 1 && PACKAGE.equals(before.getString("packageName")), "Baseline format or package mismatch");
                    if (before.has("upgrade")) {
                        JSONObject upgrade = before.getJSONObject("upgrade");
                        check(upgrade.getLong("fromVersion") == fromVersion && upgrade.getLong("toVersion") == toVersion
                            && label.equals(upgrade.getString("label")) && before.getLong("installedVersion") == fromVersion,
                            "Baseline version range or label mismatch");
                    } else {
                        check(fromVersion == 1L && toVersion == 2L && "1.0.1".equals(label),
                            "Legacy baselines are supported only for the original 1.0.0 -> 1.0.1 upgrade");
                    }
                    boolean migration104 = fromVersion == 4L && toVersion == 5L && "1.0.4".equals(label);
                    boolean migration106 = fromVersion == 6L && toVersion == 7L && "1.0.6".equals(label);
                    boolean migration120 = fromVersion == 11L && toVersion == 12L && "1.1.0".equals(label);
                    boolean migration173 = fromVersion == 43L && toVersion == 44L && "1.7.3".equals(label);
                    boolean migration170 = fromVersion == 40L && toVersion == 41L && "1.7.0".equals(label);
                    boolean migration112 = fromVersion == 13L && toVersion == 14L && "1.1.2".equals(label);
                    boolean unchanged107 = fromVersion == 7L && toVersion == 8L && "1.0.7".equals(label);
                    boolean strictViewport = "true".equals(runnerArguments.getString("strictViewport", "false"));
                    if (migration173 && "verify-ui".equals(mode)) {
                        assertAddedBooleanColumn(before.getJSONObject("database"), after.getJSONObject("database"), 6, 24, "delegated");
                    } else if (migration170 && "verify-ui".equals(mode)) {
                        assertMigration170(before.getJSONObject("database"), after.getJSONObject("database"));
                    } else if (migration104 && "verify-ui".equals(mode)) {
                        assertMigration104(before.getJSONObject("database"), after.getJSONObject("database"));
                    } else if (migration106 && "verify-ui".equals(mode)) {
                        assertMigration106(before.getJSONObject("database"), after.getJSONObject("database"));
                    } else if (migration120 && "verify-ui".equals(mode)) {
                        assertMigration120(before.getJSONObject("database"), after.getJSONObject("database"));
                    } else if (migration112 && "verify-ui".equals(mode)) {
                        assertMigration112(before.getJSONObject("database"), after.getJSONObject("database"));
                    } else {
                        assertSame("database", before.getJSONObject("database"), after.getJSONObject("database"));
                    }
                    JSONObject beforePreferences = before.getJSONObject("sharedPreferences");
                    JSONObject afterPreferences = after.getJSONObject("sharedPreferences");
                    assertSame("display preferences", beforePreferences.getJSONObject("display"), afterPreferences.getJSONObject("display"));
                    if ("verify".equals(mode) || migration104 || migration106 || unchanged107 || strictViewport) {
                        assertSame("calendar viewport preferences", beforePreferences.getJSONObject("calendar_viewport"), afterPreferences.getJSONObject("calendar_viewport"));
                    }
                    report.append(migration173 && "verify-ui".equals(mode)
                        ? "PASS: schema 6 -> 7 appends only delegated=0; existing typed rows, ordering and SQL objects preserved\n"
                        : migration170 && "verify-ui".equals(mode)
                        ? "PASS: schema migrated 5 -> 6; all original typed fields, positions, SQL objects and preferences preserved; client_vip appended as 0 for every old order\n"
                        : migration112 && "verify-ui".equals(mode)
                        ? "PASS: schema migrated 4 -> 5; all original 22 typed task fields, positions, constraints, indexes, furnace and preferences unchanged; only nullable alert_settings appended as SQL NULL; old orders acquired no alerts\n"
                        : migration120 && "verify-ui".equals(mode)
                        ? "PASS: schema migrated 3 -> 4; original 18 typed fields, positions, constraints, indexes, furnace and preferences unchanged; only three NULL recurrence columns and repeat_cancelled=0 appended\n"
                        : migration104 && "verify-ui".equals(mode)
                        ? "PASS: schema migrated 1 -> 2; only nullable quantity/bake/urgency and FULL -> DEEP changed; columns, indexes, CHECK constraints, all other typed values and row positions are preserved\n"
                        : migration106 && "verify-ui".equals(mode)
                            ? "PASS: schema migrated 2 -> 3; only nullable schedule_end_date was appended as SQL NULL; all 17 existing typed fields, positions, indexes, other tables and required/quantity/minute constraints are preserved\n"
                            : "PASS: database version, schema, every typed task/furnace/preference value and row order match the original APK\n");
                    report.append("PASS: display preferences match the original APK\n");
                    report.append(migration104 || migration106 || unchanged107 || strictViewport
                        ? "PASS: display and calendar viewport preferences remain exactly unchanged, including after the upgraded UI launch\n"
                        : "verify".equals(mode)
                            ? "PASS: calendar viewport preferences match before first upgraded UI launch\n"
                            : "PASS: database and display remain unchanged after upgraded UI launch; viewport may adapt to the new layout\n");
                    report.append("Database snapshot SHA-256: ").append(digest(canonical(after.getJSONObject("database")))).append('\n');
                    break;
                default:
                    throw new IllegalArgumentException("Unknown mode: " + mode + "; use seed, snapshot, verify or verify-ui");
            }
            writeReport(report.toString());
            finishWith(Activity.RESULT_OK, report.toString());
        } catch (Throwable failure) {
            report.append("FAIL: ").append(android.util.Log.getStackTraceString(failure)).append('\n');
            try { if (outputDirectory != null) writeReport(report.toString()); } catch (Exception ignored) { }
            finishWith(Activity.RESULT_CANCELED, report.toString());
        }
    }

    private void readArguments() {
        mode = runnerArguments.getString("mode", "snapshot");
        fromVersion = Long.parseLong(runnerArguments.getString("fromVersion", "1"));
        toVersion = Long.parseLong(runnerArguments.getString("toVersion", "2"));
        label = runnerArguments.getString("label", "1.0.1");
        check(fromVersion > 0L && toVersion > fromVersion, "Require positive fromVersion and a greater toVersion");
        check(label != null && label.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}"), "Invalid output label");
    }

    private void finishWith(int result, String text) {
        Bundle bundle = new Bundle();
        bundle.putString("stream", text);
        finish(result, bundle);
    }

    private void writeReport(String text) throws Exception {
        String safeMode = Arrays.asList("seed", "snapshot", "verify", "verify-ui").contains(mode) ? mode : "invalid";
        Files.write(new File(outputDirectory, "upgrade-" + label + "-" + safeMode + "-report.txt").toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    private static void requireEmulator() {
        String fingerprint = Build.FINGERPRINT.toLowerCase(Locale.ROOT);
        boolean emulatorFingerprint = fingerprint.contains("generic") || fingerprint.contains("emulator")
            || fingerprint.contains("emu64") || fingerprint.contains("sdk_gphone");
        String hardware = Build.HARDWARE.toLowerCase(Locale.ROOT);
        check(emulatorFingerprint && ("ranchu".equals(hardware) || "goldfish".equals(hardware)),
            "Upgrade probe is restricted to an Android emulator");
    }

    @SuppressWarnings("deprecation")
    private long installedVersion() throws Exception {
        PackageInfo info = getTargetContext().getPackageManager().getPackageInfo(PACKAGE, 0);
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    private SQLiteDatabase openDatabase(boolean writable) {
        File path = getTargetContext().getDatabasePath(DATABASE);
        check(path.isFile(), "Launch the source APK once to create its database before running this probe");
        return SQLiteDatabase.openDatabase(path.getPath(), null, writable ? SQLiteDatabase.OPEN_READWRITE : SQLiteDatabase.OPEN_READONLY);
    }

    private void seed() {
        try (SQLiteDatabase database = openDatabase(true)) {
            check(database.getVersion() == 1, "Expected original database schema version 1");
            database.beginTransaction();
            try {
                for (String table : Arrays.asList("tasks", "furnace", "preferences")) {
                    try (Cursor cursor = database.rawQuery("SELECT COUNT(*) FROM " + table, null)) {
                        check(cursor.moveToFirst() && cursor.getLong(0) == 0L, "Refusing to seed nonempty " + table + " table");
                    }
                }
                insertTask(database, "upgrade-root", "升级保留 · 项目 🍞", 4, "FULL", "WEEK", "WORK", "2026-09-30",
                    "原始备注第一行\n第二行含引号：\"保留\"，以及 emoji 🍞。", null, "PENDING", null, null, null, false, 10, null);
                insertTask(database, "upgrade-branch", "子订单 · 时间与层级", 2, "DEEP", "WEEK", "PERSONAL", "2026-09-20",
                    "保留父订单标识与具体时段", "upgrade-root", "IN_PROGRESS", "2026-09-14", 540, 660, false, 30, null);
                insertTask(database, "upgrade-leaf", "孙订单 · 已完成至24点", 1, "LIGHT", "TODAY", "FAMILY", "2026-09-14",
                    "完成时间、23:30–24:00不能改变", "upgrade-branch", "DONE", "2026-09-14", 1410, 1440, false, 20, 1770000360000L);
                insertTask(database, "upgrade-all-day", "全天订单 · 无起止分钟", 3, "MEDIUM", "LATER", "FAMILY", "2026-09-18",
                    "全天标记和空分钟字段保留", null, "IN_PROGRESS", "2026-09-15", null, null, true, 50, null);
                insertTask(database, "upgrade-inbox", "收件箱 · 不预设日期", 3, "FULL", "LATER", "WORK", null,
                    "无截止日期、无排期；同级位置40", "upgrade-root", "PENDING", null, null, null, false, 40, null);
                insertFurnace(database, "upgrade-daily-high", null, null, 540, 720, "HIGH", 10);
                insertFurnace(database, "upgrade-daily-low", null, null, 1080, 1320, "LOW", 20);
                insertFurnace(database, "upgrade-weekly", null, 3, 600, 900, "MEDIUM_HIGH", 30);
                insertFurnace(database, "upgrade-date-unset", "2026-09-15", null, 0, 1440, "UNSET", 40);
                insertFurnace(database, "upgrade-date-break", "2026-09-14", null, 720, 780, "UNAVAILABLE", 50);
                ContentValues preference = new ContentValues();
                preference.put("key", "demo_loaded"); preference.put("value", "true");
                database.insertOrThrow("preferences", null, preference);
                database.setTransactionSuccessful();
            } finally {
                database.endTransaction();
            }
        }
        check(getTargetContext().getSharedPreferences("display", Context.MODE_PRIVATE).edit().putBoolean("furnace", false).commit(), "Cannot persist display preference");
        check(getTargetContext().getSharedPreferences("calendar_viewport", Context.MODE_PRIVATE).edit()
            .putFloat("zoom", 4f)
            .putString("top", Double.toString(LocalDate.of(2026, 9, 13).toEpochDay() + .125))
            .putFloat("hourOffset", 450f)
            .putFloat("date_width", 96f)
            .commit(), "Cannot persist viewport preferences");
    }

    private static void insertTask(SQLiteDatabase database, String id, String title, int quantity, String bake, String urgency,
        String guest, String deadline, String notes, String parentId, String status, String date,
        Integer start, Integer end, boolean allDay, int position, Long completedAt) {
        ContentValues values = new ContentValues();
        values.put("id", id); values.put("title", title); values.put("quantity", quantity); values.put("bake", bake); values.put("urgency", urgency);
        values.put("guest", guest); values.put("deadline", deadline); values.put("notes", notes); values.put("parent_id", parentId);
        values.put("status", status); values.put("schedule_date", date); values.put("start_minute", start); values.put("end_minute", end);
        values.put("all_day", allDay ? 1 : 0); values.put("created_at", 1770000000000L + position);
        values.put("completed_at", completedAt); values.put("position", position);
        database.insertOrThrow("tasks", null, values);
    }

    private static void insertFurnace(SQLiteDatabase database, String id, String date, Integer weekday, int start, int end, String level, int position) {
        ContentValues values = new ContentValues();
        values.put("id", id); values.put("date", date); values.put("day_of_week", weekday); values.put("start_minute", start);
        values.put("end_minute", end); values.put("level", level); values.put("position", position);
        database.insertOrThrow("furnace", null, values);
    }

    private JSONObject snapshot() throws Exception {
        JSONObject result = new JSONObject().put("format", 1).put("packageName", PACKAGE)
            .put("installedVersion", installedVersion())
            .put("upgrade", new JSONObject().put("fromVersion", fromVersion).put("toVersion", toVersion).put("label", label));
        try (SQLiteDatabase database = openDatabase(false)) {
            JSONObject data = new JSONObject().put("userVersion", database.getVersion());
            try (Cursor cursor = database.rawQuery("PRAGMA quick_check", null)) {
                check(cursor.moveToFirst() && "ok".equals(cursor.getString(0)), "Database integrity check failed");
                data.put("integrity", "ok");
            }
            data.put("schema", query(database, "SELECT type, name, tbl_name, sql FROM sqlite_master WHERE name NOT LIKE 'sqlite_%' ORDER BY type, name"));
            data.put("tasks", query(database, "SELECT * FROM tasks ORDER BY position, id"));
            data.put("furnace", query(database, "SELECT * FROM furnace ORDER BY position, id"));
            data.put("preferences", query(database, "SELECT * FROM preferences ORDER BY key"));
            result.put("database", data);
        }
        result.put("sharedPreferences", new JSONObject()
            .put("display", snapshotPreferences("display"))
            .put("calendar_viewport", snapshotPreferences("calendar_viewport")));
        return result;
    }

    /** The only permitted database delta, gated by the exact 1.0.3 -> 1.0.4 build pair above. */
    private static void assertMigration104(JSONObject before, JSONObject after) throws Exception {
        check(before.getInt("userVersion") == 1 && after.getInt("userVersion") == 2, "1.0.4 requires schema 1 -> 2");
        check("ok".equals(before.getString("integrity")) && "ok".equals(after.getString("integrity")), "Migration integrity failure");
        assertSame("furnace including positions", before.getJSONObject("furnace"), after.getJSONObject("furnace"));
        assertSame("database preferences", before.getJSONObject("preferences"), after.getJSONObject("preferences"));
        JSONObject expectedTasks = new JSONObject(before.getJSONObject("tasks").toString());
        JSONArray columns = expectedTasks.getJSONArray("columns");
        int bake = -1;
        for (int i = 0; i < columns.length(); i++) if ("bake".equals(columns.getString(i))) bake = i;
        check(bake >= 0, "Baseline bake column missing");
        JSONArray rows = expectedTasks.getJSONArray("rows");
        for (int i = 0; i < rows.length(); i++) {
            JSONObject field = rows.getJSONArray(i).getJSONObject(bake);
            if ("string".equals(field.getString("type")) && "FULL".equals(field.getString("value"))) field.put("value", "DEEP");
        }
        assertSame("every typed task field and ordered position except FULL -> DEEP", expectedTasks, after.getJSONObject("tasks"));
        JSONObject beforeSchema = before.getJSONObject("schema");
        JSONObject afterSchema = after.getJSONObject("schema");
        check(canonical(beforeSchema.getJSONArray("columns")).equals(canonical(afterSchema.getJSONArray("columns"))), "Schema catalog columns changed");
        JSONArray oldRows = beforeSchema.getJSONArray("rows"), newRows = afterSchema.getJSONArray("rows");
        check(oldRows.length() == newRows.length(), "Schema objects were added or removed");
        String oldTasksSql = null, newTasksSql = null;
        try (SQLiteDatabase oldMemory = SQLiteDatabase.create(null); SQLiteDatabase newMemory = SQLiteDatabase.create(null)) {
            for (int i = 0; i < oldRows.length(); i++) {
                JSONArray oldRow = oldRows.getJSONArray(i), newRow = newRows.getJSONArray(i);
                for (int j = 0; j < 3; j++) check(canonical(oldRow.get(j)).equals(canonical(newRow.get(j))), "Schema object identity changed");
                String type = oldRow.getJSONObject(0).getString("value");
                String name = oldRow.getJSONObject(1).getString("value");
                String oldSql = oldRow.getJSONObject(3).getString("value");
                String newSql = newRow.getJSONObject(3).getString("value");
                if ("table".equals(type) && "tasks".equals(name)) {
                    oldTasksSql = oldSql; newTasksSql = newSql;
                } else {
                    check(normalizeSql(oldSql).equals(normalizeSql(newSql)), "Unrelated schema SQL changed: " + name);
                }
            }
            check(oldTasksSql != null && newTasksSql != null, "Tasks table schema missing");
            oldMemory.execSQL(oldTasksSql); newMemory.execSQL(newTasksSql);
            JSONObject expectedInfo = query(oldMemory, "PRAGMA table_info(tasks)");
            JSONArray infoColumns = expectedInfo.getJSONArray("columns");
            int nameColumn = -1, notNullColumn = -1;
            for (int i = 0; i < infoColumns.length(); i++) {
                if ("name".equals(infoColumns.getString(i))) nameColumn = i;
                if ("notnull".equals(infoColumns.getString(i))) notNullColumn = i;
            }
            check(nameColumn >= 0 && notNullColumn >= 0, "Missing PRAGMA metadata");
            JSONArray infoRows = expectedInfo.getJSONArray("rows");
            for (int i = 0; i < infoRows.length(); i++) {
                JSONArray row = infoRows.getJSONArray(i);
                if (Arrays.asList("quantity", "bake", "urgency").contains(row.getJSONObject(nameColumn).getString("value"))) {
                    check(row.getJSONObject(notNullColumn).getLong("value") == 1L, "Source optional field must be NOT NULL");
                    row.getJSONObject(notNullColumn).put("value", 0L);
                }
            }
            assertSame("column names, types, defaults, primary keys and only three nullability changes", expectedInfo, query(newMemory, "PRAGMA table_info(tasks)"));
            for (int i = 0; i < oldRows.length(); i++) {
                JSONArray oldRow = oldRows.getJSONArray(i), newRow = newRows.getJSONArray(i);
                if ("index".equals(oldRow.getJSONObject(0).getString("value")) && "tasks".equals(oldRow.getJSONObject(2).getString("value"))) {
                    oldMemory.execSQL(oldRow.getJSONObject(3).getString("value"));
                    newMemory.execSQL(newRow.getJSONObject(3).getString("value"));
                    String name = oldRow.getJSONObject(1).getString("value");
                    check(name.matches("[A-Za-z0-9_]+"), "Unsafe index name");
                    assertSame("index columns " + name, query(oldMemory, "PRAGMA index_info(" + name + ")"), query(newMemory, "PRAGMA index_info(" + name + ")"));
                }
            }
            assertSame("task indexes", query(oldMemory, "PRAGMA index_list(tasks)"), query(newMemory, "PRAGMA index_list(tasks)"));
            assertOptionalConstraints(newMemory);
        }
    }

    /** Exact 1.0.10 -> 1.1.0 additive migration; compare the entire expected database. */
    private static void assertMigration120(JSONObject before, JSONObject after) throws Exception {
        check(before.getInt("userVersion") == 3 && after.getInt("userVersion") == 4, "Expected schema 3 -> 4");
        JSONObject expected = new JSONObject(before.toString());
        expected.put("userVersion", 4);
        JSONObject expectedTasks = expected.getJSONObject("tasks");
        check(expectedTasks.getJSONArray("columns").length() == 18, "Source must contain 18 columns");
        for (String column : Arrays.asList("repeat_rule", "repeat_series_id", "repeat_occurrence_date", "repeat_cancelled")) {
            expectedTasks.getJSONArray("columns").put(column);
        }
        JSONArray rows = expectedTasks.getJSONArray("rows");
        for (int i = 0; i < rows.length(); i++) {
            JSONArray row = rows.getJSONArray(i);
            check(row.length() == 18, "Invalid source row");
            for (int j = 0; j < 3; j++) row.put(new JSONObject().put("type", "null").put("value", JSONObject.NULL));
            row.put(new JSONObject().put("type", "integer").put("value", 0L));
        }
        JSONArray schemaRows = expected.getJSONObject("schema").getJSONArray("rows");
        boolean found = false;
        for (int i = 0; i < schemaRows.length(); i++) {
            JSONArray row = schemaRows.getJSONArray(i);
            if (!"table".equals(row.getJSONObject(0).getString("value")) || !"tasks".equals(row.getJSONObject(1).getString("value"))) continue;
            found = true;
            try (SQLiteDatabase memory = SQLiteDatabase.create(null)) {
                memory.execSQL(row.getJSONObject(3).getString("value"));
                memory.execSQL("ALTER TABLE tasks ADD COLUMN repeat_rule TEXT");
                memory.execSQL("ALTER TABLE tasks ADD COLUMN repeat_series_id TEXT");
                memory.execSQL("ALTER TABLE tasks ADD COLUMN repeat_occurrence_date TEXT");
                memory.execSQL("ALTER TABLE tasks ADD COLUMN repeat_cancelled INTEGER NOT NULL DEFAULT 0");
                try (Cursor cursor = memory.rawQuery("SELECT sql FROM sqlite_master WHERE name='tasks'", null)) {
                    check(cursor.moveToFirst(), "Expected tasks schema missing");
                    row.getJSONObject(3).put("value", cursor.getString(0));
                }
            }
        }
        check(found, "Tasks schema missing");
        assertSame("schema, original values/positions and additive recurrence defaults", expected, after);
    }

    private static void assertMigration170(JSONObject before, JSONObject after) throws Exception {
        assertAddedBooleanColumn(before, after, 5, 23, "client_vip");
    }

    private static void assertAddedBooleanColumn(JSONObject before, JSONObject after, int sourceVersion, int columns, String column) throws Exception {
        check(before.getInt("userVersion") == sourceVersion && after.getInt("userVersion") == sourceVersion + 1, "Unexpected migration versions");
        JSONObject expected = new JSONObject(before.toString());
        expected.put("userVersion", sourceVersion + 1);
        JSONObject tasks = expected.getJSONObject("tasks");
        check(tasks.getJSONArray("columns").length() == columns, "Unexpected original columns");
        tasks.getJSONArray("columns").put(column);
        JSONArray rows = tasks.getJSONArray("rows");
        for (int i = 0; i < rows.length(); i++) {
            rows.getJSONArray(i).put(new JSONObject().put("type", "integer").put("value", 0));
        }
        JSONArray schema = expected.getJSONObject("schema").getJSONArray("rows");
        boolean found = false;
        for (int i = 0; i < schema.length(); i++) {
            JSONArray row = schema.getJSONArray(i);
            if (!"table".equals(row.getJSONObject(0).getString("value")) || !"tasks".equals(row.getJSONObject(1).getString("value"))) continue;
            found = true;
            try (SQLiteDatabase memory = SQLiteDatabase.create(null)) {
                memory.execSQL(row.getJSONObject(3).getString("value"));
                memory.execSQL("ALTER TABLE tasks ADD COLUMN " + column + " INTEGER NOT NULL DEFAULT 0 CHECK(" + column + " IN (0,1))");
                try (Cursor cursor = memory.rawQuery("SELECT sql FROM sqlite_master WHERE name='tasks'", null)) {
                    check(cursor.moveToFirst(), "Missing migrated table");
                    row.getJSONObject(3).put("value", cursor.getString(0));
                }
            }
        }
        check(found, "Missing original tasks schema");
        assertSame("all original data plus " + column, expected, after);
    }

    /** Exact 1.1.1 -> 1.1.2 additive migration; compare all existing values and SQL objects. */
    private static void assertMigration112(JSONObject before, JSONObject after) throws Exception {
        check(before.getInt("userVersion") == 4 && after.getInt("userVersion") == 5, "Expected schema 4 -> 5");
        JSONObject expected = new JSONObject(before.toString());
        expected.put("userVersion", 5);
        JSONObject expectedTasks = expected.getJSONObject("tasks");
        check(expectedTasks.getJSONArray("columns").length() == 22, "Source must contain 22 columns");
        expectedTasks.getJSONArray("columns").put("alert_settings");
        JSONArray rows = expectedTasks.getJSONArray("rows");
        for (int i = 0; i < rows.length(); i++) {
            JSONArray row = rows.getJSONArray(i);
            check(row.length() == 22, "Invalid source row");
            row.put(new JSONObject().put("type", "null").put("value", JSONObject.NULL));
        }
        JSONArray schemaRows = expected.getJSONObject("schema").getJSONArray("rows");
        boolean found = false;
        for (int i = 0; i < schemaRows.length(); i++) {
            JSONArray row = schemaRows.getJSONArray(i);
            if (!"table".equals(row.getJSONObject(0).getString("value")) || !"tasks".equals(row.getJSONObject(1).getString("value"))) continue;
            found = true;
            try (SQLiteDatabase memory = SQLiteDatabase.create(null)) {
                memory.execSQL(row.getJSONObject(3).getString("value"));
                memory.execSQL("ALTER TABLE tasks ADD COLUMN alert_settings TEXT");
                try (Cursor cursor = memory.rawQuery("SELECT sql FROM sqlite_master WHERE name='tasks'", null)) {
                    check(cursor.moveToFirst(), "Expected tasks schema missing");
                    row.getJSONObject(3).put("value", cursor.getString(0));
                }
            }
        }
        check(found, "Tasks schema missing");
        assertSame("schema, all 22 original typed fields/positions and one NULL alert_settings", expected, after);
    }

    /** Only the exact 1.0.5 -> 1.0.6 build pair permits this schema change. */
    private static void assertMigration106(JSONObject before, JSONObject after) throws Exception {
        check(before.getInt("userVersion") == 2 && after.getInt("userVersion") == 3, "1.0.6 requires schema 2 -> 3");
        check("ok".equals(before.getString("integrity")) && "ok".equals(after.getString("integrity")), "Migration integrity failure");
        assertSame("furnace including positions", before.getJSONObject("furnace"), after.getJSONObject("furnace"));
        assertSame("database preferences", before.getJSONObject("preferences"), after.getJSONObject("preferences"));
        JSONObject expectedTasks = new JSONObject(before.getJSONObject("tasks").toString());
        check(expectedTasks.getJSONArray("columns").length() == 17, "Schema 2 must contain exactly 17 task columns");
        expectedTasks.getJSONArray("columns").put("schedule_end_date");
        JSONArray taskRows = expectedTasks.getJSONArray("rows");
        for (int i = 0; i < taskRows.length(); i++) {
            check(taskRows.getJSONArray(i).length() == 17, "Malformed source task row");
            taskRows.getJSONArray(i).put(new JSONObject().put("type", "null").put("value", JSONObject.NULL));
        }
        assertSame("all 17 original typed task values and row positions plus one NULL end date", expectedTasks, after.getJSONObject("tasks"));

        JSONObject beforeSchema = before.getJSONObject("schema"), afterSchema = after.getJSONObject("schema");
        check(canonical(beforeSchema.getJSONArray("columns")).equals(canonical(afterSchema.getJSONArray("columns"))), "Schema catalog columns changed");
        JSONArray oldRows = beforeSchema.getJSONArray("rows"), newRows = afterSchema.getJSONArray("rows");
        check(oldRows.length() == newRows.length(), "Migration added or removed schema objects");
        String oldTasksSql = null, newTasksSql = null;
        try (SQLiteDatabase oldMemory = SQLiteDatabase.create(null); SQLiteDatabase newMemory = SQLiteDatabase.create(null)) {
            for (int i = 0; i < oldRows.length(); i++) {
                JSONArray oldRow = oldRows.getJSONArray(i), newRow = newRows.getJSONArray(i);
                for (int j = 0; j < 3; j++) check(canonical(oldRow.get(j)).equals(canonical(newRow.get(j))), "Schema object identity changed");
                String type = oldRow.getJSONObject(0).getString("value"), name = oldRow.getJSONObject(1).getString("value");
                String oldSql = oldRow.getJSONObject(3).getString("value"), newSql = newRow.getJSONObject(3).getString("value");
                if ("table".equals(type) && "tasks".equals(name)) { oldTasksSql = oldSql; newTasksSql = newSql; }
                else check(normalizeSql(oldSql).equals(normalizeSql(newSql)), "Unrelated schema SQL changed: " + name);
            }
            check(oldTasksSql != null && newTasksSql != null, "Tasks table schema missing");
            oldMemory.execSQL(oldTasksSql); newMemory.execSQL(newTasksSql);
            JSONObject oldInfo = query(oldMemory, "PRAGMA table_info(tasks)"), newInfo = query(newMemory, "PRAGMA table_info(tasks)");
            JSONArray oldInfoRows = oldInfo.getJSONArray("rows"), newInfoRows = newInfo.getJSONArray("rows");
            check(oldInfoRows.length() == 17 && newInfoRows.length() == 18, "Expected one appended task column");
            for (int i = 0; i < 17; i++) check(canonical(oldInfoRows.get(i)).equals(canonical(newInfoRows.get(i))), "Original task column metadata changed at " + i);
            JSONArray endInfo = newInfoRows.getJSONArray(17);
            check(endInfo.getJSONObject(0).getLong("value") == 17L && "schedule_end_date".equals(endInfo.getJSONObject(1).getString("value"))
                && "TEXT".equalsIgnoreCase(endInfo.getJSONObject(2).getString("value")) && endInfo.getJSONObject(3).getLong("value") == 0L
                && "null".equals(endInfo.getJSONObject(4).getString("type")) && endInfo.getJSONObject(5).getLong("value") == 0L,
                "New end date must be appended, nullable TEXT, without a default or primary key");
            for (int i = 0; i < oldRows.length(); i++) {
                JSONArray oldRow = oldRows.getJSONArray(i), newRow = newRows.getJSONArray(i);
                if ("index".equals(oldRow.getJSONObject(0).getString("value")) && "tasks".equals(oldRow.getJSONObject(2).getString("value"))) {
                    oldMemory.execSQL(oldRow.getJSONObject(3).getString("value")); newMemory.execSQL(newRow.getJSONObject(3).getString("value"));
                    String name = oldRow.getJSONObject(1).getString("value");
                    check(name.matches("[A-Za-z0-9_]+"), "Unsafe index name");
                    assertSame("index columns " + name, query(oldMemory, "PRAGMA index_info(" + name + ")"), query(newMemory, "PRAGMA index_info(" + name + ")"));
                }
            }
            assertSame("task indexes", query(oldMemory, "PRAGMA index_list(tasks)"), query(newMemory, "PRAGMA index_list(tasks)"));
            assertSpanConstraints106(newMemory);
        }
    }

    /** All probes mutate a disposable clone of the new schema, never the user's database. */
    private static void assertSpanConstraints106(SQLiteDatabase memory) {
        ContentValues row = new ContentValues();
        row.put("id", "span-constraint-probe"); row.put("title", "Optional start and end date probe");
        row.putNull("quantity"); row.putNull("bake"); row.putNull("urgency"); row.putNull("schedule_end_date");
        row.put("guest", "WORK"); row.put("notes", ""); row.put("status", "PENDING");
        row.put("all_day", 0); row.put("created_at", 1L); row.put("position", 0);
        check(memory.insertOrThrow("tasks", null, row) != -1L, "Title-only task with optional attributes and dates must accept NULL");
        for (String required : Arrays.asList("id", "title", "guest", "notes", "status", "all_day", "created_at", "position")) {
            ContentValues invalid = new ContentValues(); invalid.putNull(required); requireConstraintFailure(memory, invalid, "required field " + required);
        }
        for (int quantity : new int[]{0, -1}) {
            ContentValues invalid = new ContentValues(); invalid.put("quantity", quantity); requireConstraintFailure(memory, invalid, "quantity > 0");
        }
        for (int[] minutes : new int[][]{{-1, 60}, {1440, 1440}, {0, 0}, {0, 1441}, {0, -1}, {60, 60}, {61, 60}}) {
            ContentValues invalid = new ContentValues(); invalid.put("schedule_date", "2026-10-15"); invalid.putNull("schedule_end_date");
            invalid.put("start_minute", minutes[0]); invalid.put("end_minute", minutes[1]);
            requireConstraintFailure(memory, invalid, "same-day schedule " + minutes[0] + ".." + minutes[1]);
        }
        ContentValues valid = new ContentValues(); valid.put("schedule_date", "2026-10-15"); valid.put("schedule_end_date", "2026-10-16");
        valid.put("start_minute", 1320); valid.put("end_minute", 60);
        check(memory.update("tasks", valid, null, null) == 1, "A valid overnight 22:00 -> next-day 01:00 range was rejected");
        ContentValues midnight = new ContentValues(); midnight.put("end_minute", 0);
        check(memory.update("tasks", midnight, null, null) == 1, "Explicit next-day 00:00 endpoint was rejected");
        ContentValues reverse = new ContentValues(); reverse.put("schedule_end_date", "2026-10-14");
        requireConstraintFailure(memory, reverse, "end date precedes start date");
        ContentValues missingStart = new ContentValues(); missingStart.putNull("schedule_date");
        requireConstraintFailure(memory, missingStart, "end date requires start date");
        ContentValues fullDay = new ContentValues(); fullDay.putNull("schedule_end_date"); fullDay.put("start_minute", 0); fullDay.put("end_minute", 1440);
        check(memory.update("tasks", fullDay, null, null) == 1, "Legacy 00:00 -> 24:00 range was rejected");
        ContentValues startOnly = new ContentValues(); startOnly.put("start_minute", 540); startOnly.putNull("end_minute");
        check(memory.update("tasks", startOnly, null, null) == 1, "Optional start time without an end was rejected");
        ContentValues dateOnly = new ContentValues(); dateOnly.putNull("start_minute"); dateOnly.put("schedule_end_date", "2026-10-17");
        check(memory.update("tasks", dateOnly, null, null) == 1, "Date-only range was rejected");
    }

    private static String normalizeSql(String sql) {
        return sql.replace("\"", "").replace("`", "").replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
    }

    /** Constraint probes run only in a disposable in-memory clone, never in the user's database. */
    private static void assertOptionalConstraints(SQLiteDatabase memory) {
        ContentValues valid = new ContentValues();
        valid.put("id", "constraint-probe"); valid.put("title", "Optional fields probe");
        valid.putNull("quantity"); valid.putNull("bake"); valid.putNull("urgency");
        valid.put("guest", "WORK"); valid.put("notes", ""); valid.put("status", "PENDING");
        valid.put("all_day", 0); valid.put("created_at", 1L); valid.put("position", 0);
        check(memory.insertOrThrow("tasks", null, valid) != -1L, "All three optional fields must accept SQL NULL");
        for (String urgency : Arrays.asList("MONTH", "YEAR")) {
            ContentValues fields = new ContentValues(); fields.put("urgency", urgency); fields.put("quantity", 1); fields.put("bake", "DEEP");
            check(memory.update("tasks", fields, null, null) == 1, "New urgency must persist: " + urgency);
        }
        for (int quantity : new int[]{0, -1}) {
            ContentValues invalid = new ContentValues(); invalid.put("quantity", quantity);
            requireConstraintFailure(memory, invalid, "quantity > 0");
        }
        for (int[] minutes : new int[][]{{-1, 60}, {1440, 1440}, {0, 0}, {0, 1441}, {60, 60}, {61, 60}}) {
            ContentValues invalid = new ContentValues(); invalid.put("start_minute", minutes[0]); invalid.put("end_minute", minutes[1]);
            requireConstraintFailure(memory, invalid, "schedule CHECK " + minutes[0] + ".." + minutes[1]);
        }
        ContentValues bounds = new ContentValues(); bounds.put("start_minute", 0); bounds.put("end_minute", 1440);
        check(memory.update("tasks", bounds, null, null) == 1, "Valid full-day minute boundaries were rejected");
        for (String required : Arrays.asList("id", "title", "guest", "notes", "status", "all_day", "created_at", "position")) {
            ContentValues invalid = new ContentValues(); invalid.putNull(required);
            requireConstraintFailure(memory, invalid, "required field " + required);
        }
    }

    private static void requireConstraintFailure(SQLiteDatabase memory, ContentValues invalid, String label) {
        boolean rejected = false;
        try { memory.update("tasks", invalid, null, null); }
        catch (android.database.sqlite.SQLiteConstraintException expected) { rejected = true; }
        check(rejected, "Migration removed a constraint: " + label);
    }

    private static JSONObject query(SQLiteDatabase database, String sql) throws Exception {
        try (Cursor cursor = database.rawQuery(sql, null)) {
            JSONObject result = new JSONObject().put("columns", new JSONArray(Arrays.asList(cursor.getColumnNames())));
            JSONArray rows = new JSONArray();
            while (cursor.moveToNext()) {
                JSONArray row = new JSONArray();
                for (int column = 0; column < cursor.getColumnCount(); column++) {
                    String type;
                    Object value;
                    switch (cursor.getType(column)) {
                        case Cursor.FIELD_TYPE_NULL: type = "null"; value = JSONObject.NULL; break;
                        case Cursor.FIELD_TYPE_INTEGER: type = "integer"; value = cursor.getLong(column); break;
                        case Cursor.FIELD_TYPE_FLOAT: type = "float"; value = cursor.getDouble(column); break;
                        case Cursor.FIELD_TYPE_BLOB: type = "blob-base64"; value = Base64.encodeToString(cursor.getBlob(column), Base64.NO_WRAP); break;
                        default: type = "string"; value = cursor.getString(column);
                    }
                    row.put(new JSONObject().put("type", type).put("value", value));
                }
                rows.put(row);
            }
            return result.put("rows", rows);
        }
    }

    private JSONObject snapshotPreferences(String name) throws Exception {
        JSONObject result = new JSONObject();
        Map<String, ?> all = new TreeMap<>(getTargetContext().getSharedPreferences(name, Context.MODE_PRIVATE).getAll());
        for (Map.Entry<String, ?> entry : all.entrySet()) {
            Object value = entry.getValue();
            String type;
            Object encoded = value;
            if (value instanceof Boolean) type = "boolean";
            else if (value instanceof Integer) type = "int";
            else if (value instanceof Long) type = "long";
            else if (value instanceof Float) type = "float";
            else if (value instanceof String) type = "string";
            else if (value instanceof Set<?>) {
                type = "string-set";
                List<String> strings = new ArrayList<>();
                for (Object item : (Set<?>) value) strings.add(String.valueOf(item));
                Collections.sort(strings);
                encoded = new JSONArray(strings);
            } else if (value == null) { type = "null"; encoded = JSONObject.NULL; }
            else throw new IllegalStateException("Unsupported SharedPreferences type: " + value.getClass().getName());
            result.put(entry.getKey(), new JSONObject().put("type", type).put("value", encoded));
        }
        return result;
    }

    private void writeJson(String name, JSONObject value) throws Exception {
        Files.write(new File(outputDirectory, name).toPath(), value.toString(2).getBytes(StandardCharsets.UTF_8));
    }

    private static void assertSame(String label, JSONObject expected, JSONObject actual) throws Exception {
        String before = canonical(expected);
        String after = canonical(actual);
        check(before.equals(after), label + " changed across upgrade; expected SHA-256=" + digest(before)
            + ", actual=" + digest(after) + ". Inspect before/after JSON snapshots.");
    }

    private static String canonical(Object value) throws Exception {
        if (value == null || value == JSONObject.NULL) return "null";
        if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            List<String> keys = new ArrayList<>();
            for (Iterator<String> iterator = object.keys(); iterator.hasNext();) keys.add(iterator.next());
            Collections.sort(keys);
            StringBuilder result = new StringBuilder("{");
            for (String key : keys) {
                if (result.length() > 1) result.append(',');
                result.append(JSONObject.quote(key)).append(':').append(canonical(object.get(key)));
            }
            return result.append('}').toString();
        }
        if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            StringBuilder result = new StringBuilder("[");
            for (int index = 0; index < array.length(); index++) {
                if (index > 0) result.append(',');
                result.append(canonical(array.get(index)));
            }
            return result.append(']').toString();
        }
        if (value instanceof String) return JSONObject.quote((String) value);
        if (value instanceof Number) return JSONObject.numberToString((Number) value);
        return value.toString();
    }

    private static String digest(String value) throws Exception {
        byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder result = new StringBuilder();
        for (byte item : bytes) result.append(String.format(Locale.ROOT, "%02x", item & 0xff));
        return result.toString();
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
