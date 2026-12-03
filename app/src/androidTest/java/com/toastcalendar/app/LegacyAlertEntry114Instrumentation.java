package com.toastcalendar.app;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.Rect;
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
import java.util.Locale;

/** Real-touch legacy reminder-row probe; framework-only so it runs against the original R8 APK. */
public final class LegacyAlertEntry114Instrumentation extends Instrumentation {
    private static final String PACKAGE = "com.toastcalendar.nativeapp";
    private final StringBuilder report = new StringBuilder();
    private File directory;
    private String originalTasks;
    private String taskId;
    private String taskTitle;
    private boolean requestedEditor;
    private boolean confirmedDraftAlert;
    private int width;
    private int height;

    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }

    @Override public void onStart() {
        int result = Activity.RESULT_CANCELED;
        long started = SystemClock.uptimeMillis();
        try {
            guardAndSelect();
            AccessibilityServiceInfo info = getUiAutomation().getServiceInfo();
            info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
            getUiAutomation().setServiceInfo(info);
            width = getTargetContext().getResources().getDisplayMetrics().widthPixels;
            height = getTargetContext().getResources().getDisplayMetrics().heightPixels;
            Intent launch = getTargetContext().getPackageManager().getLaunchIntentForPackage(PACKAGE);
            check(launch != null, "App launch intent missing");
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivitySync(launch);
            awaitVisible("看板", false, 5_000);
            check(findVisible("新增订单", false) == null && findVisible("编辑订单", false) == null,
                "Refusing to navigate away from an existing editor");
            tapIfVisible("看板", false);
            tapIfVisible("收件箱", false);
            AccessibilityNodeInfo cardTitle = awaitVisible(taskTitle, false, 4_000);
            tapTextCenter(cardTitle);
            awaitVisible("订单标题", true, 4_000);
            requestedEditor = true;
            tapTextCenter(awaitVisible("编辑", false, 3_000));
            awaitVisible("编辑订单", false, 4_000);
            AccessibilityNodeInfo summary = scrollToSummary();
            screenshot("01-before-real-summary-touch");
            write("01-before-windows.txt", dumpWindows());
            report.append("TOUCH: actual 不提醒 text bounds=").append(bounds(summary)).append("; no ancestor ACTION_CLICK\n");
            tapTextCenter(summary);
            awaitPickerVisibleWithoutScrolling();
            screenshot("02-after-first-expand");
            write("02-expanded-windows.txt", dumpWindows());
            report.append("PASS: touching the actual 不提醒 summary exposed 修改提醒, 准时 and confirmation above the fixed footer without any test-driven scroll, for original NULL-alert order ").append(taskId).append('\n');
            tapTextCenter(revealHeaderForCollapse());
            awaitAbsent("修改提醒", false, 2_000);
            check(findVisible("展开提醒设置", true) != null, "Reminder row did not collapse");
            tapTextCenter(awaitVisible("不提醒", false, 2_000));
            awaitPickerVisibleWithoutScrolling();
            screenshot("03-expanded-again");
            report.append("PASS: the same row collapsed via its revealed header arrow and expanded again by direct summary touch; the picker controls became visible without an extra scroll after this second touch; no alert/date/text/status value was edited or saved\n");
            AccessibilityNodeInfo fiveMinutes = awaitVisible("提醒快捷选项 提前 5 分钟", true, 2_000);
            check(insideEditorBody(fiveMinutes), "The real five-minute shortcut was not fully inside the form viewport");
            tapTextCenter(fiveMinutes);
            AccessibilityNodeInfo confirm = awaitVisible("确认添加提醒", true, 2_000);
            check(insideEditorBody(confirm) && confirm.isEnabled(),
                "The real add-confirmation control was not fully visible and enabled above Save");
            confirmedDraftAlert = true;
            tapTextCenter(confirm);
            awaitAppliedSummaryVisibleWithoutScrolling();
            screenshot("04-confirmed-draft-feedback-visible");
            write("04-confirmed-draft-windows.txt", dumpWindows());
            report.append("PASS: real touches selected 提前 5 分钟 and confirmed adding it to the unsaved order draft; 已添加提前 5 分钟 · 保存订单后生效 and the full 添加提醒 button became visible above the fixed footer without any test-driven scroll; Save was never touched\n");
            result = Activity.RESULT_OK;
        } catch (Throwable failure) {
            report.append("FAIL: ").append(android.util.Log.getStackTraceString(failure)).append('\n');
            if (directory != null) {
                try { screenshot("entry-failure"); } catch (Throwable ignored) { }
                try { write("entry-failure-windows.txt", dumpWindows()); } catch (Throwable ignored) { }
            }
        } finally {
            if (requestedEditor) {
                try { closeOwnedEditor(); }
                catch (Throwable failure) {
                    report.append("FAIL cleanup: ").append(android.util.Log.getStackTraceString(failure)).append('\n');
                    result = Activity.RESULT_CANCELED;
                }
            }
            if (originalTasks != null) {
                try {
                    String after = typedTasks();
                    if (directory != null) write("tasks-after.json", after);
                    check(originalTasks.equals(after), "A typed task value, SQL NULL, row order or column changed during the unsaved reminder probe");
                    report.append("PASS: exact typed snapshots of all production task columns/rows are unchanged, including alert_settings SQL NULL; this runner never issued SQL writes or tapped Save\n");
                } catch (Throwable failure) {
                    report.append("FAIL data preservation: ").append(android.util.Log.getStackTraceString(failure)).append('\n');
                    result = Activity.RESULT_CANCELED;
                }
            }
            report.append("ElapsedMillis=").append(SystemClock.uptimeMillis() - started).append('\n');
            if (directory != null) {
                try {
                    write("native-entry-report.txt", report.toString());
                    Files.write(new File(directory.getParentFile(), "native-entry-report.txt").toPath(), report.toString().getBytes(StandardCharsets.UTF_8));
                } catch (Throwable ignored) { }
            }
            Bundle output = new Bundle();
            output.putString("stream", report.toString());
            finish(result, output);
        }
    }

    private void guardAndSelect() throws Exception {
        String fingerprint = Build.FINGERPRINT.toLowerCase(Locale.ROOT);
        check((fingerprint.contains("generic") || fingerprint.contains("emulator") || fingerprint.contains("emu64") || fingerprint.contains("sdk_gphone"))
            && ("ranchu".equals(Build.HARDWARE) || "goldfish".equals(Build.HARDWARE)), "Emulator-only native entry verifier");
        check(PACKAGE.equals(getTargetContext().getPackageName()), "Unexpected target package");
        PackageInfo info = getTargetContext().getPackageManager().getPackageInfo(PACKAGE, 0);
        long version = Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
        check(version == 16, "Probe permits only 1.1.4 APK (16)");
        boolean debug = (info.applicationInfo.flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        File base = new File(getTargetContext().getExternalFilesDir(null), "verification-1.1.4/native-entry");
        directory = new File(base, "v" + version + (debug ? "-debug-" : "-r8-") + SystemClock.uptimeMillis());
        check(directory.isDirectory() || directory.mkdirs(), "Cannot create entry verification directory");
        try (SQLiteDatabase database = database(); Cursor cursor = database.rawQuery(
            "SELECT t.id,t.title FROM tasks t WHERE alert_settings IS NULL AND status='PENDING' AND repeat_rule IS NULL " +
            "AND repeat_series_id IS NULL AND repeat_cancelled=0 AND parent_id IS NULL AND t.id NOT LIKE 'verification-%' " +
            "AND (SELECT COUNT(*) FROM tasks other WHERE other.title=t.title)=1 ORDER BY position,id LIMIT 1", null)) {
            check(database.getVersion() == 5, "Existing schema 5 required; this runner never migrates or creates data");
            check(cursor.moveToFirst(), "No unique original NULL-alert pending top-level order available");
            taskId = cursor.getString(0); taskTitle = cursor.getString(1);
        }
        originalTasks = typedTasks();
        write("tasks-before.json", originalTasks);
        report.append("Target versionCode=").append(version).append(" debuggable=").append(debug)
            .append("; selected original id=").append(taskId).append(" title=").append(taskTitle).append('\n');
    }

    private SQLiteDatabase database() {
        File path = getTargetContext().getDatabasePath("toast-calendar.db");
        check(path.isFile(), "Existing production database missing");
        return SQLiteDatabase.openDatabase(path.getPath(), null, SQLiteDatabase.OPEN_READONLY);
    }

    private String typedTasks() throws Exception {
        try (SQLiteDatabase database = database(); Cursor cursor = database.rawQuery("SELECT * FROM tasks ORDER BY position,id", null)) {
            check(cursor.getColumnCount() == 23, "Expected all 23 schema-5 task fields for the read-only snapshot");
            JSONObject result = new JSONObject();
            result.put("columns", new JSONArray(cursor.getColumnNames()));
            JSONArray rows = new JSONArray();
            while (cursor.moveToNext()) {
                JSONArray row = new JSONArray();
                for (int i = 0; i < cursor.getColumnCount(); i++) {
                    JSONObject value = new JSONObject();
                    switch (cursor.getType(i)) {
                        case Cursor.FIELD_TYPE_NULL: value.put("type", "null").put("value", JSONObject.NULL); break;
                        case Cursor.FIELD_TYPE_INTEGER: value.put("type", "integer").put("value", cursor.getLong(i)); break;
                        case Cursor.FIELD_TYPE_FLOAT: value.put("type", "float").put("value", cursor.getDouble(i)); break;
                        case Cursor.FIELD_TYPE_BLOB: value.put("type", "blob").put("value", Base64.encodeToString(cursor.getBlob(i), Base64.NO_WRAP)); break;
                        default: value.put("type", "string").put("value", cursor.getString(i));
                    }
                    row.put(value);
                }
                rows.put(row);
            }
            return result.put("rows", rows).toString(2);
        }
    }

    private AccessibilityNodeInfo scrollToSummary() {
        for (int attempt = 0; attempt < 10; attempt++) {
            AccessibilityNodeInfo summary = findVisible("不提醒", false);
            if (summary != null) {
                Rect rect = bounds(summary);
                if (insideEditorBody(summary)) return summary;
            }
            swipe(width * .52f, height * .76f, width * .52f, height * .33f);
            SystemClock.sleep(220);
        }
        throw new IllegalStateException("Legacy reminder summary 不提醒 was not reachable in editor");
    }

    /** This assertion deliberately performs no show-on-screen action or scrolling gesture. */
    private void awaitPickerVisibleWithoutScrolling() {
        long until = SystemClock.uptimeMillis() + 4_000;
        int settled = 0;
        while (SystemClock.uptimeMillis() < until) {
            AccessibilityNodeInfo picker = findVisible("修改提醒", false);
            AccessibilityNodeInfo preset = findVisible("提醒快捷选项 准时", true);
            if (preset == null) preset = findVisible("准时", false);
            AccessibilityNodeInfo confirm = findVisible("确认添加提醒", true);
            if (confirm == null) confirm = findVisible("确认修改提醒", true);
            if (confirm == null) confirm = findVisible("确认提醒", false);
            if (confirm == null) confirm = findVisible("确认添加提醒", false);
            if (confirm == null) confirm = findVisible("确认修改提醒", false);
            if (insideEditorBody(picker) && insideEditorBody(preset) && insideEditorBody(confirm)) {
                if (++settled >= 3) return;
            } else settled = 0;
            SystemClock.sleep(90);
        }
        throw new IllegalStateException("Direct 不提醒 touch did not expose 修改提醒 + 准时 + confirmation above the fixed Save footer without additional scrolling");
    }

    /** Confirmation changes only the draft; feedback must reveal itself without any test scrolling. */
    private void awaitAppliedSummaryVisibleWithoutScrolling() {
        long until = SystemClock.uptimeMillis() + 4_000;
        int settled = 0;
        while (SystemClock.uptimeMillis() < until) {
            AccessibilityNodeInfo summary = findVisible("已添加提前 5 分钟 · 保存订单后生效", false);
            AccessibilityNodeInfo add = fullClickableNode(findVisible("添加提醒", false));
            if (insideEditorBody(summary) && insideEditorBody(add)) {
                if (++settled >= 3) return;
            } else settled = 0;
            SystemClock.sleep(90);
        }
        throw new IllegalStateException("Confirmed reminder feedback and the full Add button did not reveal themselves above Save without additional scrolling");
    }

    /** Inspect the whole button for clipping while continuing to use literal physical touch input. */
    private static AccessibilityNodeInfo fullClickableNode(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo current = node;
        for (int depth = 0; current != null && depth < 6; depth++, current = current.getParent()) {
            if (current.isClickable()) return current;
        }
        return null;
    }

    private boolean insideEditorBody(AccessibilityNodeInfo node) {
        if (node == null || !node.isVisibleToUser()) return false;
        Rect rect = bounds(node);
        AccessibilityNodeInfo save = findVisible("保存修改", false);
        AccessibilityNodeInfo heading = findVisible("编辑订单", false);
        if (save == null || heading == null || rect.isEmpty()) return false;
        // The label is centered in the fixed 50dp Save button; the footer adds 12dp
        // above it. This conservative geometry does not depend on merged semantics.
        int footerTop = Math.round(bounds(save).exactCenterY() - 37 * getTargetContext().getResources().getDisplayMetrics().density);
        return rect.top >= bounds(heading).bottom && rect.bottom <= footerTop && rect.left >= 0 && rect.right <= width;
    }

    /** Only collapse navigation may scroll back to the header after the picker assertion passed. */
    private AccessibilityNodeInfo revealHeaderForCollapse() {
        for (int attempt = 0; attempt < 8; attempt++) {
            AccessibilityNodeInfo arrow = findVisible("收起提醒设置", true);
            if (insideEditorBody(arrow)) return arrow;
            AccessibilityNodeInfo anyArrow = findAny("收起提醒设置", true);
            if (anyArrow != null && anyArrow.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.getId())) {
                SystemClock.sleep(180);
            } else {
                swipe(width * .52f, height * .38f, width * .52f, height * .59f);
                SystemClock.sleep(150);
            }
        }
        throw new IllegalStateException("Expanded reminder header could not be revealed for collapse");
    }

    private void closeOwnedEditor() {
        if (findVisible("编辑订单", false) == null) return;
        tapTextCenter(awaitVisible("关闭", true, 2_000));
        SystemClock.sleep(300);
        if (confirmedDraftAlert) awaitVisible("保留这份草稿？", false, 2_000);
        if (findVisible("保留这份草稿？", false) != null) {
            report.append("INFO: the unsaved draft requested discard confirmation; explicitly discarding only this probe's temporary reminder change\n");
            tapTextCenter(awaitVisible("放弃修改", false, 2_000));
        }
        awaitAbsent("编辑订单", false, 3_000);
        if (confirmedDraftAlert) report.append("PASS: closing the edited form required discard confirmation; a real 放弃修改 touch discarded the temporary five-minute reminder instead of saving it\n");
    }

    private AccessibilityNodeInfo findVisible(String value, boolean descriptionOnly) {
        if (Build.VERSION.SDK_INT >= 33) getUiAutomation().clearCache();
        for (AccessibilityWindowInfo window : getUiAutomation().getWindows()) {
            AccessibilityNodeInfo match = findIn(window.getRoot(), value, descriptionOnly);
            if (match != null) return match;
        }
        return null;
    }

    private AccessibilityNodeInfo findAny(String value, boolean descriptionOnly) {
        if (Build.VERSION.SDK_INT >= 33) getUiAutomation().clearCache();
        for (AccessibilityWindowInfo window : getUiAutomation().getWindows()) {
            AccessibilityNodeInfo match = findAnyIn(window.getRoot(), value, descriptionOnly);
            if (match != null) return match;
        }
        return null;
    }

    private static AccessibilityNodeInfo findAnyIn(AccessibilityNodeInfo node, String value, boolean descriptionOnly) {
        if (node == null) return null;
        if (value.equals(String.valueOf(node.getContentDescription())) || !descriptionOnly && value.equals(String.valueOf(node.getText()))) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo result = findAnyIn(node.getChild(i), value, descriptionOnly);
            if (result != null) return result;
        }
        return null;
    }

    private static AccessibilityNodeInfo findIn(AccessibilityNodeInfo node, String value, boolean descriptionOnly) {
        if (node == null) return null;
        if (node.isVisibleToUser() && (value.equals(String.valueOf(node.getContentDescription())) ||
            !descriptionOnly && value.equals(String.valueOf(node.getText())))) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo result = findIn(node.getChild(i), value, descriptionOnly);
            if (result != null) return result;
        }
        return null;
    }

    private AccessibilityNodeInfo awaitVisible(String value, boolean descriptionOnly, long millis) {
        long end = SystemClock.uptimeMillis() + millis;
        while (SystemClock.uptimeMillis() < end) {
            AccessibilityNodeInfo node = findVisible(value, descriptionOnly);
            if (node != null) return node;
            SystemClock.sleep(80);
        }
        throw new IllegalStateException("Visible target missing: " + value);
    }

    private void awaitAbsent(String value, boolean descriptionOnly, long millis) {
        long end = SystemClock.uptimeMillis() + millis;
        while (SystemClock.uptimeMillis() < end) {
            if (findVisible(value, descriptionOnly) == null) return;
            SystemClock.sleep(80);
        }
        throw new IllegalStateException("Target remained visible: " + value);
    }

    private void tapIfVisible(String value, boolean descriptionOnly) {
        AccessibilityNodeInfo node = findVisible(value, descriptionOnly);
        if (node != null) { tapTextCenter(node); SystemClock.sleep(200); }
    }

    private static Rect bounds(AccessibilityNodeInfo node) { Rect rect = new Rect(); node.getBoundsInScreen(rect); return rect; }

    private void tapTextCenter(AccessibilityNodeInfo node) {
        Rect rect = bounds(node);
        check(!rect.isEmpty(), "Real touch target has empty bounds");
        long down = SystemClock.uptimeMillis();
        send(down, down, MotionEvent.ACTION_DOWN, rect.exactCenterX(), rect.exactCenterY());
        SystemClock.sleep(70);
        send(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, rect.exactCenterX(), rect.exactCenterY());
        SystemClock.sleep(180);
    }

    private void swipe(float fromX, float fromY, float toX, float toY) {
        long down = SystemClock.uptimeMillis();
        send(down, down, MotionEvent.ACTION_DOWN, fromX, fromY);
        for (int step = 1; step <= 10; step++) {
            SystemClock.sleep(25);
            send(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE,
                fromX + (toX - fromX) * step / 10f, fromY + (toY - fromY) * step / 10f);
        }
        send(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, toX, toY);
    }

    private void send(long down, long event, int action, float x, float y) {
        MotionEvent motion = MotionEvent.obtain(down, event, action, x, y, 0);
        motion.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { check(getUiAutomation().injectInputEvent(motion, true), "System rejected real-touch event"); }
        finally { motion.recycle(); }
    }

    private void screenshot(String name) throws Exception {
        Bitmap bitmap = getUiAutomation().takeScreenshot();
        check(bitmap != null, "Screenshot unavailable");
        try (java.io.FileOutputStream output = new java.io.FileOutputStream(new File(directory, name + ".png"))) {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output), "PNG write failed");
        } finally { bitmap.recycle(); }
    }

    private String dumpWindows() {
        if (Build.VERSION.SDK_INT >= 33) getUiAutomation().clearCache();
        StringBuilder out = new StringBuilder();
        for (AccessibilityWindowInfo window : getUiAutomation().getWindows()) {
            out.append("WINDOW ").append(window.getId()).append(" type=").append(window.getType()).append('\n');
            dumpNode(window.getRoot(), out, 0);
        }
        return out.toString();
    }

    private static void dumpNode(AccessibilityNodeInfo node, StringBuilder out, int depth) {
        if (node == null) return;
        for (int i = 0; i < depth; i++) out.append("  ");
        out.append(node.getClassName()).append(" package=").append(node.getPackageName()).append(" id=").append(node.getViewIdResourceName())
            .append(" text=").append(node.getText()).append(" description=").append(node.getContentDescription())
            .append(" clickable=").append(node.isClickable()).append(" visible=").append(node.isVisibleToUser())
            .append(" actions=").append(node.getActionList()).append(" bounds=").append(bounds(node)).append('\n');
        for (int i = 0; i < node.getChildCount(); i++) dumpNode(node.getChild(i), out, depth + 1);
    }

    private void write(String name, String value) throws Exception { Files.write(new File(directory, name).toPath(), value.getBytes(StandardCharsets.UTF_8)); }
    private static void check(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
}
