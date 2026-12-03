package com.toastcalendar.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Read-only probe for synthetic test orders already created through the shipped UI. */
public final class PrivateSpaceInstrumentation extends Instrumentation {
    private Bundle arguments;

    @Override public void onCreate(Bundle arguments) {
        this.arguments = arguments;
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            String title = arguments.getString("syntheticTitle", "");
            check(title.startsWith("SpaceFixture") && title.matches("[A-Za-z0-9]+"), "Use a synthetic SpaceFixture title");
            boolean ordinaryExpected = Boolean.parseBoolean(arguments.getString("ordinaryExpected", "false"));
            Context app = getTargetContext();
            File ordinary = app.getDatabasePath("toast-calendar.db");
            File privateFile = app.getDatabasePath("toast-private.db");
            check(ordinary.isFile() && privateFile.isFile(), "Two separate SQLite database files are required");
            try (SQLiteDatabase db = SQLiteDatabase.openDatabase(ordinary.getPath(), null, SQLiteDatabase.OPEN_READONLY);
                 Cursor cursor = db.rawQuery("SELECT COUNT(*) FROM tasks WHERE title = ?", new String[] {title})) {
                check(cursor.moveToFirst() && (cursor.getInt(0) > 0) == ordinaryExpected, "Ordinary order membership differs");
            }
            try (SQLiteDatabase db = SQLiteDatabase.openDatabase(privateFile.getPath(), null, SQLiteDatabase.OPEN_READONLY);
                 Cursor cursor = db.rawQuery("SELECT position, payload FROM orders ORDER BY position", null)) {
                check(cursor.getCount() > 0, "Private orders were not persisted");
                int index = 0;
                while (cursor.moveToNext()) {
                    check(cursor.getInt(0) == index++, "Private order position differs");
                    check(cursor.getType(1) == Cursor.FIELD_TYPE_BLOB, "Private order is not a ciphertext BLOB");
                    byte[] payload = cursor.getBlob(1);
                    check(payload.length > 29 && payload[0] == 1, "Invalid versioned ciphertext envelope");
                }
            }
            byte[] marker = title.getBytes(StandardCharsets.UTF_8);
            for (String suffix : Arrays.asList("", "-wal", "-journal")) {
                assertAbsent(new File(privateFile.getPath() + suffix), marker);
            }
            File key = new File(app.getNoBackupFilesDir(), "toast-private-key.v1");
            check(key.isFile() && key.length() == 61, "Wrapped 256-bit data key has an unexpected envelope");
            assertAbsent(new File(app.getApplicationInfo().dataDir, "shared_prefs/private_alerts_state.xml"), marker);
            result.putString("stream", "PASS: independent SQLite files, encrypted private rows, wrapped data key and expected ordinary order membership\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            result.putString("stream", "FAIL: " + failure + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private static void assertAbsent(File file, byte[] marker) throws Exception {
        if (!file.isFile()) return;
        try (FileInputStream input = new FileInputStream(file)) {
            int index = 0;
            for (int value; (value = input.read()) >= 0;) {
                index = value == (marker[index] & 255) ? index + 1 : value == (marker[0] & 255) ? 1 : 0;
                check(index < marker.length, "Synthetic private title found in " + file.getName());
            }
        }
    }
}
