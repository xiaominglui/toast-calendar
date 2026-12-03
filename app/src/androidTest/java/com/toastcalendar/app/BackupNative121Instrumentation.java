package com.toastcalendar.app;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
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
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/** Framework-only real SAF probe against the final R8 APK. Never confirms an import. */
public final class BackupNative121Instrumentation extends Instrumentation {
    private static final String PACKAGE = "com.toastcalendar.nativeapp";
    private final StringBuilder report = new StringBuilder();
    private final long stamp = SystemClock.uptimeMillis();
    private final String filename = "native-backup-" + stamp + ".json";
    private File directory;
    private String originalTasks;
    private String originalFurnace;
    private String originalPreferences;
    private String originalRecovery;
    private boolean ownedDialog;

    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }

    @Override public void onStart() {
        int result = Activity.RESULT_CANCELED;
        try {
            guard();
            AccessibilityServiceInfo info = getUiAutomation().getServiceInfo();
            info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
            getUiAutomation().setServiceInfo(info);
            Intent launch = getTargetContext().getPackageManager().getLaunchIntentForPackage(PACKAGE);
            check(launch != null, "App launch intent missing");
            startActivitySync(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
            await("Board missing after R8 launch", () -> text("看板") != null);
            check(text("新增订单") == null && text("编辑订单") == null, "Refusing to navigate away from an existing editor");
            click("炉温与使用说明"); click("导出与导入"); ownedDialog = true;
            await("Data migration dialog missing", () -> text("数据迁移") != null && enabled("导出备份"));
            screenshot("01-r8-transfer-entry");
            click("导出备份");
            await("CreateDocument did not open", () -> !documents().isEmpty());
            downloads();
            await("CreateDocument filename field missing", () -> documents().stream().anyMatch(n -> n.isEditable() && n.isVisibleToUser()));
            List<AccessibilityNodeInfo> editable = filter(documents(), AccessibilityNodeInfo::isEditable);
            AccessibilityNodeInfo field = editable.stream().filter(n -> idEnds(n, "title") || idEnds(n, "edit_filename")).findFirst().orElse(null);
            if (field == null && editable.size() == 1) field = editable.get(0);
            check(field != null, "Ambiguous CreateDocument filename fields; inspect native-backup-windows.txt");
            Bundle value = new Bundle(); value.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, filename);
            check(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, value), "System filename field rejected text");
            SystemClock.sleep(250);
            if (getUiAutomation().getWindows().stream().anyMatch(w -> w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD && w.getRoot() != null && w.getRoot().isVisibleToUser())) {
                sendKeyDownUpSync(KeyEvent.KEYCODE_BACK); SystemClock.sleep(500);
            }
            screenshot("02-r8-system-save-filename");
            tapSettled("Save document", () -> systemAction(Arrays.asList("SAVE", "Save", "保存"), "button_save"));
            await("R8 export did not show success", () -> text("数据迁移") != null && first(n -> n.isVisibleToUser() && String.valueOf(n.getText()).startsWith("备份已导出")) != null);
            screenshot("03-r8-export-success");
            report.append("PASS: final non-debuggable R8 APK exported its existing records through real CreateDocument to Downloads/").append(filename).append(" and showed 备份已导出\n");
            click("导入备份");
            await("OpenDocument did not open", () -> !documents().isEmpty());
            if (systemText(filename) == null) downloads();
            await("Exported JSON file missing in Downloads", () -> systemText(filename) != null);
            // In DocumentsUI grid mode the ancestor card includes a large thumbnail
            // and a separate preview affordance. Touch the actual filename label.
            report.append("TOUCH: exported filename label bounds=").append(bounds(systemText(filename))).append('\n');
            tapSettled("Exported native JSON filename", () -> systemText(filename));
            await("Document selection did not produce preview/Open", () -> text("确认导入") != null || systemAction(Arrays.asList("OPEN", "Open", "打开"), "button_open") != null);
            if (text("确认导入") == null) tapSettled("Open document", () -> systemAction(Arrays.asList("OPEN", "Open", "打开"), "button_open"));
            await("R8 validated import preview missing", () -> text("确认导入") != null && text("合并新增") != null);
            await("Export of the same device should have no merge changes", () -> text("与当前数据没有新增变更，无需重复导入。") != null && button("确认导入") != null && !button("确认导入").isEnabled());
            screenshot("04-r8-noop-merge-preview");
            report.append("PASS: real OpenDocument reselected the exported JSON; validated merge preview contained no new changes and its actual confirmation button was disabled; no import was requested\n");
            click("替换当前数据");
            await("Replace warning/confirmation missing", () -> button("替换并导入") != null && first(n -> n.isVisibleToUser() && String.valueOf(n.getText()).startsWith("当前 ") && String.valueOf(n.getText()).endsWith("将被替换。")) != null);
            screenshot("05-r8-replace-preview-cancel");
            click("返回");
            await("Cancelling preview did not return to transfer", () -> text("数据迁移") != null && text("导入备份") != null);
            click("关闭"); ownedDialog = false;
            await("Data transfer dialog remained open", () -> text("数据迁移") == null);
            report.append("PASS: switching to replace displayed its explicit warning and action; 返回 then 关闭 cancelled the preview without invoking import or recovery\n");
            result = Activity.RESULT_OK;
        } catch (Throwable failure) {
            report.append("FAIL: ").append(android.util.Log.getStackTraceString(failure)).append('\n');
            if (directory != null) {
                try { screenshot("native-backup-failure"); } catch (Throwable ignored) { }
                try { write("native-backup-windows.txt", dumpWindows()); } catch (Throwable ignored) { }
            }
        } finally {
            if (ownedDialog) {
                try {
                    for (int i = 0; i < 4 && !documents().isEmpty(); i++) { sendKeyDownUpSync(KeyEvent.KEYCODE_BACK); SystemClock.sleep(350); }
                    if (text("确认导入") != null && text("返回") != null) click("返回");
                    if (text("数据迁移") != null && text("关闭") != null) click("关闭");
                } catch (Throwable failure) { report.append("FAIL cleanup: ").append(failure).append('\n'); result = Activity.RESULT_CANCELED; }
            }
            if (originalTasks != null) {
                try {
                    String tasks = typed("tasks", 23), furnace = typed("furnace", 7), preferences = typed("preferences", 2);
                    write("tasks-after.json", tasks); write("furnace-after.json", furnace); write("preferences-after.json", preferences);
                    check(originalTasks.equals(tasks), "A task column, typed value, NULL or row order changed");
                    check(originalFurnace.equals(furnace), "A furnace column, typed value, NULL or row order changed");
                    check(originalPreferences.equals(preferences), "SQL preferences changed");
                    check(originalRecovery.equals(recoveryFingerprint()), "Recovery file changed during read-only preview");
                    report.append("PASS: before/after typed snapshots of all 23 task columns, all furnace rows and SQL preferences are identical; the production recovery file is unchanged. No SQL write, order save, import confirmation or recovery action occurred.\n");
                } catch (Throwable failure) { report.append("FAIL data preservation: ").append(android.util.Log.getStackTraceString(failure)).append('\n'); result = Activity.RESULT_CANCELED; }
            }
            report.append("ElapsedMillis=").append(SystemClock.uptimeMillis() - stamp).append("; unique exported test JSON remains in Downloads; unrelated files were not deleted\n");
            if (directory != null) try { write("native-backup-report.txt", report.toString()); } catch (Throwable ignored) { }
            Bundle output = new Bundle(); output.putString("stream", report.toString()); finish(result, output);
        }
    }

    private void guard() throws Exception {
        String fingerprint = Build.FINGERPRINT.toLowerCase(Locale.ROOT);
        check((fingerprint.contains("generic") || fingerprint.contains("emulator") || fingerprint.contains("emu64") || fingerprint.contains("sdk_gphone")) && ("ranchu".equals(Build.HARDWARE) || "goldfish".equals(Build.HARDWARE)), "Emulator-only native backup verifier");
        check(PACKAGE.equals(getTargetContext().getPackageName()), "Unexpected target package");
        PackageInfo info = getTargetContext().getPackageManager().getPackageInfo(PACKAGE, 0);
        long version = Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
        check(version == 18, "Probe permits only 1.2.1 APK (18)");
        check((info.applicationInfo.flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0, "Final R8 probe refuses a debuggable build");
        directory = new File(getTargetContext().getExternalFilesDir(null), "verification-1.2.1/native/v18-r8-" + stamp);
        check(directory.isDirectory() || directory.mkdirs(), "Cannot create native backup verification directory");
        originalTasks = typed("tasks", 23); originalFurnace = typed("furnace", 7); originalPreferences = typed("preferences", 2); originalRecovery = recoveryFingerprint();
        write("tasks-before.json", originalTasks); write("furnace-before.json", originalFurnace); write("preferences-before.json", originalPreferences);
        report.append("Target versionCode=18 debuggable=false, schema=5; all product database access is OPEN_READONLY\n");
    }

    private String typed(String table, int columns) throws Exception {
        File path = getTargetContext().getDatabasePath("toast-calendar.db"); check(path.isFile(), "Existing production database missing");
        String order = "preferences".equals(table) ? "key" : "position,id";
        try (SQLiteDatabase database = SQLiteDatabase.openDatabase(path.getPath(), null, SQLiteDatabase.OPEN_READONLY); Cursor cursor = database.rawQuery("SELECT * FROM " + table + " ORDER BY " + order, null)) {
            check(database.getVersion() == 5 && cursor.getColumnCount() == columns, "Unexpected schema/column count for " + table);
            JSONObject result = new JSONObject().put("columns", new JSONArray(cursor.getColumnNames())); JSONArray rows = new JSONArray();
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

    private String recoveryFingerprint() throws Exception {
        File file = new File(getTargetContext().getFilesDir(), "backups/before-import.json");
        if (!file.exists()) return "absent";
        check(file.isFile(), "Recovery path is not a file");
        MessageDigest digest = MessageDigest.getInstance("SHA-256"); byte[] buffer = new byte[16 * 1024];
        try (FileInputStream input = new FileInputStream(file)) { int count; while ((count = input.read(buffer)) >= 0) if (count > 0) digest.update(buffer, 0, count); }
        return file.length() + ":" + file.lastModified() + ":" + Base64.encodeToString(digest.digest(), Base64.NO_WRAP);
    }

    private void downloads() {
        List<String> names = Arrays.asList("Downloads", "Download", "下载", "下载内容");
        if (documents().stream().anyMatch(n -> names.contains(String.valueOf(n.getText())) && (idEnds(n, "toolbar_title") || "android:id/title".equals(n.getViewIdResourceName())))) return;
        List<String> rootNames = Arrays.asList("Show roots", "显示根目录", "显示根文件夹", "打开导航抽屉", "显示导航抽屉");
        AccessibilityNodeInfo roots = documents().stream().filter(n -> rootNames.contains(String.valueOf(n.getContentDescription()))).findFirst().orElse(null);
        if (roots != null) tapSettled("Show document roots", () -> documents().stream().filter(n -> rootNames.contains(String.valueOf(n.getContentDescription()))).map(BackupNative121Instrumentation::clickable).findFirst().orElse(null));
        await("Downloads root missing", () -> documents().stream().anyMatch(n -> names.contains(String.valueOf(n.getText()))));
        tapSettled("Downloads root", () -> {
            List<AccessibilityNodeInfo> candidates = filter(documents(), n -> names.contains(String.valueOf(n.getText())));
            AccessibilityNodeInfo chosen = candidates.stream().filter(BackupNative121Instrumentation::inRootsList).findFirst().orElse(candidates.isEmpty() ? null : candidates.get(candidates.size() - 1));
            return clickable(chosen);
        });
        SystemClock.sleep(400);
    }

    private static boolean inRootsList(AccessibilityNodeInfo node) {
        for (int depth = 0; node != null && depth < 7; depth++, node = node.getParent()) if (idEnds(node, "roots_list") || idEnds(node, "roots_list_frame")) return true;
        return false;
    }
    private AccessibilityNodeInfo systemText(String value) { return documents().stream().filter(n -> value.equals(String.valueOf(n.getText())) || value.equals(String.valueOf(n.getContentDescription()))).findFirst().orElse(null); }
    private AccessibilityNodeInfo systemAction(List<String> texts, String id) { return documents().stream().filter(n -> n.isEnabled() && (texts.contains(String.valueOf(n.getText())) || idEnds(n, id))).map(BackupNative121Instrumentation::clickable).findFirst().orElse(null); }
    private List<AccessibilityNodeInfo> documents() { return nodes(n -> n.isVisibleToUser() && ("com.android.documentsui".contentEquals(n.getPackageName() == null ? "" : n.getPackageName()) || "com.google.android.documentsui".contentEquals(n.getPackageName() == null ? "" : n.getPackageName()))); }
    private static boolean idEnds(AccessibilityNodeInfo node, String id) { return node != null && node.getViewIdResourceName() != null && node.getViewIdResourceName().endsWith(":id/" + id); }
    private AccessibilityNodeInfo text(String value) { return first(n -> n.isVisibleToUser() && (value.equals(String.valueOf(n.getText())) || value.equals(String.valueOf(n.getContentDescription())))); }
    private AccessibilityNodeInfo button(String value) {
        for (AccessibilityNodeInfo match : nodes(n -> value.equals(String.valueOf(n.getText())) || value.equals(String.valueOf(n.getContentDescription())))) {
            AccessibilityNodeInfo node = match;
            for (int depth = 0; node != null && depth < 7; depth++, node = node.getParent()) if ("android.widget.Button".contentEquals(node.getClassName() == null ? "" : node.getClassName())) return node;
            // Compose can expose the label and an unlabelled Button role as siblings
            // inside one action container. The container owns enabled/clickable;
            // the decorative Button role can remain enabled when the action is not.
            // Inspect only that immediate parent so the identically labelled dialog
            // title cannot resolve to another action.
            AccessibilityNodeInfo parent = match.getParent();
            if (parent != null && parent.getChildCount() <= 3 && "android.view.View".contentEquals(parent.getClassName() == null ? "" : parent.getClassName())) {
                for (int index = 0; index < parent.getChildCount(); index++) {
                    AccessibilityNodeInfo child = parent.getChild(index);
                    if (child != null && "android.widget.Button".contentEquals(child.getClassName() == null ? "" : child.getClassName()) && bounds(child).contains(bounds(match))) return parent;
                }
            }
        }
        return null;
    }
    private boolean enabled(String value) { AccessibilityNodeInfo node = button(value); return node != null && node.isEnabled() && node.isVisibleToUser(); }
    private AccessibilityNodeInfo first(Predicate<AccessibilityNodeInfo> predicate) { List<AccessibilityNodeInfo> result = nodes(predicate); return result.isEmpty() ? null : result.get(0); }
    private List<AccessibilityNodeInfo> nodes(Predicate<AccessibilityNodeInfo> predicate) {
        if (Build.VERSION.SDK_INT >= 33) getUiAutomation().clearCache();
        List<AccessibilityNodeInfo> result = new ArrayList<>(); List<AccessibilityWindowInfo> windows = new ArrayList<>(getUiAutomation().getWindows());
        windows.sort(Comparator.comparingInt(AccessibilityWindowInfo::getLayer).reversed());
        for (AccessibilityWindowInfo window : windows) collect(window.getRoot(), predicate, result);
        return result;
    }
    private static void collect(AccessibilityNodeInfo node, Predicate<AccessibilityNodeInfo> predicate, List<AccessibilityNodeInfo> result) { if (node == null) return; if (predicate.test(node)) result.add(node); for (int i = 0; i < node.getChildCount(); i++) collect(node.getChild(i), predicate, result); }
    private static List<AccessibilityNodeInfo> filter(List<AccessibilityNodeInfo> source, Predicate<AccessibilityNodeInfo> predicate) { List<AccessibilityNodeInfo> result = new ArrayList<>(); for (AccessibilityNodeInfo node : source) if (predicate.test(node)) result.add(node); return result; }
    private interface Lookup { AccessibilityNodeInfo get(); }
    private interface Condition { boolean get(); }
    private void await(String message, Condition condition) { long until = SystemClock.uptimeMillis() + 8_000; while (SystemClock.uptimeMillis() < until) { if (condition.get()) return; SystemClock.sleep(100); } throw new IllegalStateException(message); }
    private void click(String value) { tapSettled(value, () -> clickable(text(value))); }
    private static AccessibilityNodeInfo clickable(AccessibilityNodeInfo node) { AccessibilityNodeInfo original = node; for (int i = 0; node != null && i < 8; i++, node = node.getParent()) if (node.isClickable()) return node; return original; }
    private void tapSettled(String label, Lookup lookup) {
        Rect previous = null; int stable = 0; long until = SystemClock.uptimeMillis() + 6_000;
        while (SystemClock.uptimeMillis() < until) {
            AccessibilityNodeInfo node = lookup.get(); Rect rect = node == null ? null : bounds(node);
            if (node != null && node.isVisibleToUser() && node.isEnabled() && !rect.isEmpty()) {
                stable = rect.equals(previous) ? stable + 1 : 0;
                if (stable >= 3) { tap(rect); return; }
                previous = rect;
            }
            SystemClock.sleep(100);
        }
        throw new IllegalStateException("Visible input target did not settle: " + label);
    }
    private static Rect bounds(AccessibilityNodeInfo node) { Rect rect = new Rect(); node.getBoundsInScreen(rect); return rect; }
    private void tap(Rect rect) { long down = SystemClock.uptimeMillis(); send(down, down, MotionEvent.ACTION_DOWN, rect.exactCenterX(), rect.exactCenterY()); SystemClock.sleep(65); send(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, rect.exactCenterX(), rect.exactCenterY()); SystemClock.sleep(180); }
    private void send(long down, long now, int action, float x, float y) {
        MotionEvent.PointerProperties pointer = new MotionEvent.PointerProperties();
        pointer.id = 0;
        pointer.toolType = MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords coordinates = new MotionEvent.PointerCoords();
        coordinates.x = x; coordinates.y = y; coordinates.pressure = 1f; coordinates.size = .1f;
        MotionEvent event = MotionEvent.obtain(down, now, action, 1,
            new MotionEvent.PointerProperties[] { pointer }, new MotionEvent.PointerCoords[] { coordinates },
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try { check(getUiAutomation().injectInputEvent(event, true), "OS touch rejected"); }
        finally { event.recycle(); }
    }
    private void screenshot(String name) throws Exception { Bitmap image = getUiAutomation().takeScreenshot(); check(image != null, "Screenshot unavailable"); try (FileOutputStream output = new FileOutputStream(new File(directory, name + ".png"))) { check(image.compress(Bitmap.CompressFormat.PNG, 100, output), "PNG write failed"); } finally { image.recycle(); } }
    private String dumpWindows() { StringBuilder out = new StringBuilder(); for (AccessibilityWindowInfo window : getUiAutomation().getWindows()) { out.append("WINDOW ").append(window.getId()).append(" type=").append(window.getType()).append('\n'); dump(window.getRoot(), out, 0); } return out.toString(); }
    private static void dump(AccessibilityNodeInfo node, StringBuilder out, int depth) { if (node == null) return; for (int i = 0; i < depth; i++) out.append("  "); out.append(node.getClassName()).append(" package=").append(node.getPackageName()).append(" id=").append(node.getViewIdResourceName()).append(" text=").append(node.getText()).append(" desc=").append(node.getContentDescription()).append(" enabled=").append(node.isEnabled()).append(" clickable=").append(node.isClickable()).append(" visible=").append(node.isVisibleToUser()).append(" bounds=").append(bounds(node)).append('\n'); for (int i = 0; i < node.getChildCount(); i++) dump(node.getChild(i), out, depth + 1); }
    private void write(String name, String value) throws Exception { Files.write(new File(directory, name).toPath(), value.getBytes(StandardCharsets.UTF_8)); }
    private static void check(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
}
