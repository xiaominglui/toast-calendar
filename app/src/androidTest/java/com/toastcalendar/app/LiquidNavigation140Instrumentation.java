package com.toastcalendar.app;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.AtomicFile;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Framework-only interaction probe for the final R8 1.4.0 APK (code 25).
 * No Kotlin/product class, application method, order database write or permission
 * mutation is used. All gestures are real touchscreen events; a gesture shares
 * one downTime until UP/CANCEL. Tab selection is read from its semantic owner,
 * rather than assuming that its child TextView is selected or the selected tab
 * still exposes a redundant click action.
 *
 * Modes: run (default), cleanup. A durable, complete typed calendar_viewport map
 * is captured before launching Main. Finally, the owned Activity is finished and
 * detach callbacks drained BEFORE restoring that map. cleanup recovers the map
 * after an externally interrupted run without force-stopping the application or
 * affecting its pending reminders. Outer UpgradeInstrumentation independently
 * checks all original SQLite fields and preferences after this probe.
 */
public final class LiquidNavigation140Instrumentation extends Instrumentation {
    private static final String PACKAGE = "com.toastcalendar.nativeapp";
    private static final String VIEWPORT = "calendar_viewport";
    private final StringBuilder report = new StringBuilder();
    private final JSONArray checks = new JSONArray();
    private Bundle arguments;
    private File directory;
    private File phaseFile;
    private JSONObject phase;
    private Activity activity;
    private long activeDown;
    private float activeX, activeY;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        arguments = args == null ? new Bundle() : new Bundle(args);
        start();
    }

    @Override public void onStart() {
        Throwable failure = null;
        boolean restored = false;
        String mode = arguments.getString("mode", "run");
        try {
            guard();
            directory = new File(getTargetContext().getExternalFilesDir(null), "verification-1.4.0/liquid-navigation");
            check(directory.isDirectory() || directory.mkdirs(), "Cannot create liquid-navigation evidence directory");
            phaseFile = new File(directory, "viewport-phase.json");
            AccessibilityServiceInfo service = getUiAutomation().getServiceInfo();
            service.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
            getUiAutomation().setServiceInfo(service);
            if ("cleanup".equals(mode)) {
                JSONObject recovery = readPhase();
                check(recovery.getInt("sdk") == Build.VERSION.SDK_INT && recovery.getInt("versionCode") == 25,
                    "Recovery phase belongs to another SDK or app version");
                if (recovery.optBoolean("restored", false)) {
                    // Idempotent recovery must not overwrite later intentional changes.
                    same("Already-restored viewport", recovery.getJSONObject("originalViewport"), snapshotViewport());
                    restored = true;
                    pass("Recovery phase is already restored; no Activity or preference mutation performed");
                } else {
                    phase = recovery;
                    // Clear an interrupted run's Activity through normal lifecycle dispatch.
                    // No force-stop: existing system reminder alarms are left intact.
                    launchMain();
                }
            } else {
                check("run".equals(mode), "Use mode run or cleanup");
                if (phaseFile.exists()) check(readPhase().optBoolean("restored", false), "Run cleanup before replacing an interrupted phase");
                phase = new JSONObject().put("format", 1).put("package", PACKAGE).put("versionCode", 25)
                    .put("sdk", Build.VERSION.SDK_INT).put("capturedAt", System.currentTimeMillis())
                    .put("restored", false).put("originalViewport", snapshotViewport());
                writePhase();
                write("viewport-original.json", phase.getJSONObject("originalViewport").toString(2));
                launchMain();
                runNavigationChecks();
            }
        } catch (Throwable error) {
            failure = error;
            report.append("FAIL: ").append(android.util.Log.getStackTraceString(error)).append('\n');
            if (directory != null) {
                try { screenshot("failure"); } catch (Throwable ignored) { }
                try { write("failure-windows.xml", dumpWindows()); } catch (Throwable ignored) { }
            }
        } finally {
            try {
                try { cancelActiveGesture(); }
                catch (Throwable cancelError) { report.append("INFO: pointer cancellation unavailable; finishing owned Activity: ").append(cancelError).append('\n'); }
                finishOwnedActivity();
                if (phase != null) {
                    restoreViewport(phase.getJSONObject("originalViewport"));
                    same("Complete typed viewport map after lifecycle cleanup", phase.getJSONObject("originalViewport"), snapshotViewport());
                    phase.put("restored", true).put("restoredAt", System.currentTimeMillis());
                    writePhase();
                    restored = true;
                    pass("Owned Main finished; detach callbacks drained; complete original typed calendar_viewport map restored exactly");
                }
            } catch (Throwable cleanupError) {
                if (failure == null) failure = cleanupError;
                report.append("CLEANUP FAIL: ").append(android.util.Log.getStackTraceString(cleanupError)).append('\n');
            }
            if (directory != null) {
                try {
                    JSONObject summary = new JSONObject().put("mode", mode).put("versionCode", 25).put("sdk", Build.VERSION.SDK_INT)
                        .put("success", failure == null).put("viewportRestored", restored).put("checks", checks)
                        .put("orderDatabaseWrittenByProbe", false).put("usesProductClassCalls", false);
                    if (failure != null) summary.put("failure", failure.toString());
                    write("navigation-" + mode + "-summary.json", summary.toString(2));
                    write("navigation-" + mode + "-report.txt", report.toString());
                } catch (Throwable writeError) {
                    if (failure == null) failure = writeError;
                    report.append("REPORT FAIL: ").append(writeError).append('\n');
                }
            }
            Bundle result = new Bundle();
            result.putString("stream", report.toString());
            result.putBoolean("success", failure == null);
            result.putBoolean("viewportRestored", restored);
            finish(failure == null ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
        }
    }

    private void guard() throws Exception {
        String fingerprint = Build.FINGERPRINT.toLowerCase(Locale.ROOT);
        check((fingerprint.contains("generic") || fingerprint.contains("emulator") || fingerprint.contains("emu64") || fingerprint.contains("sdk_gphone"))
            && ("ranchu".equals(Build.HARDWARE) || "goldfish".equals(Build.HARDWARE)), "Probe is restricted to an Android emulator");
        check(Build.VERSION.SDK_INT == 31 || Build.VERSION.SDK_INT == 36, "Probe supports only API 31 and API 36 test images");
        check(PACKAGE.equals(getTargetContext().getPackageName()), "Unexpected target package");
        PackageInfo info = getTargetContext().getPackageManager().getPackageInfo(PACKAGE, 0);
        check(info.getLongVersionCode() == 25L && (info.applicationInfo.flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0,
            "Requires the final non-debuggable R8 1.4.0 code 25 APK");
        report.append("Target: ").append(PACKAGE).append(" code 25; emulator API ").append(Build.VERSION.SDK_INT).append('\n');
    }

    private void launchMain() {
        activity = startActivitySync(new Intent(Intent.ACTION_MAIN)
            .setComponent(new ComponentName(PACKAGE, "com.toastcalendar.app.MainActivity"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        check(activity != null, "Main Activity did not launch");
        waitForIdleSync();
    }

    private void runNavigationChecks() throws Exception {
        awaitSelected(0);
        check(find("搜索订单") != null, "Board's search action is missing");
        check(findCalendar() == null, "Calendar view should not exist on initial board");
        screenshot("01-board-idle");
        write("01-board-windows.xml", dumpWindows());
        JSONObject beforeDrag = snapshotViewport();
        Tab board = tab("看板"), calendar = tab("日历");

        // Drag across the threshold while retaining DOWN. The lens may preview the
        // other tab, but the actual page and CalendarView must remain unchanged.
        dragStart(board.bounds.exactCenterX(), board.bounds.exactCenterY());
        dragMoves(calendar.bounds.exactCenterX(), calendar.bounds.exactCenterY(), 12);
        SystemClock.sleep(260L);
        check(selected(0), "Horizontal drag selected calendar before finger release");
        check(find("搜索订单") != null && findCalendar() == null, "Calendar was created before the drag committed");
        same("Viewport while horizontal finger is held", beforeDrag, snapshotViewport());
        screenshot("02-drag-held-board-logical");
        write("02-drag-held-windows.xml", dumpWindows());
        pass("Horizontal drag previews glass while held; board remains selected, native Calendar absent and viewport map unchanged before UP");
        endGesture(MotionEvent.ACTION_UP);
        awaitSelected(1);
        awaitCalendar();
        check(find("回到今天") != null, "Calendar's today action is missing");
        SystemClock.sleep(400L);
        screenshot("03-calendar-release");
        write("03-calendar-windows.xml", dumpWindows());
        pass("UP commits calendar selection; native Calendar and today action are visible");

        // Cancel a genuine reverse horizontal drag. The selected state and native
        // page must stay on Calendar rather than following the decorative preview.
        JSONObject beforeCancel = snapshotViewport();
        board = tab("看板"); calendar = tab("日历");
        dragStart(calendar.bounds.exactCenterX(), calendar.bounds.exactCenterY());
        dragMoves(board.bounds.exactCenterX(), board.bounds.exactCenterY(), 12);
        SystemClock.sleep(160L);
        check(selected(1), "Reverse drag selected board before CANCEL");
        screenshot("04-reverse-held");
        endGesture(MotionEvent.ACTION_CANCEL);
        SystemClock.sleep(450L);
        check(selected(1) && findCalendar() != null, "ACTION_CANCEL committed a different page");
        same("Viewport after cancelled reverse drag", beforeCancel, snapshotViewport());
        pass("Reverse horizontal ACTION_CANCEL restores the lens without changing selected page or viewport");

        // Start on the UNSELECTED board tab so an accidental selectable click would
        // be observable. A vertical gesture must cancel that pending tab click.
        board = tab("看板");
        dragStart(board.bounds.exactCenterX(), board.bounds.exactCenterY());
        dragMoves(board.bounds.exactCenterX(), board.bounds.exactCenterY() + Math.max(40f, board.bounds.height() * .42f), 8);
        endGesture(MotionEvent.ACTION_UP);
        SystemClock.sleep(400L);
        check(selected(1) && findCalendar() != null, "Vertical gesture activated the unselected board tab");
        pass("Vertical gesture on the unselected tab does not switch pages");

        tapNamed("回到今天");
        SystemClock.sleep(500L);
        check(selected(1) && findCalendar() != null, "Today action changed the selected page");
        screenshot("05-calendar-today-glass");
        pass("Calendar today action remains available and keeps calendar selected");

        tapTab(0);
        awaitSelected(0);
        tapNamed("搜索订单");
        awaitText("取消");
        screenshot("06-search");
        tapNamed("取消");
        awaitSelected(0);
        check(find("搜索订单") != null, "Search cancel did not restore the dock");
        pass("Board tap, search action and cancel preserve the existing search flow");

        tapNamed("新建订单");
        awaitText("新增订单");
        screenshot("07-empty-editor");
        tapNamed("关闭");
        awaitSelected(0);
        check(find("新增订单") == null, "Untouched blank editor did not close");
        pass("Create action opens the existing blank editor and closes without saving an order");

        tapTab(1);
        awaitSelected(1);
        awaitCalendar();
        SystemClock.sleep(400L);
        screenshot("08-calendar-tap");
        write("08-final-windows.xml", dumpWindows());
        pass("Normal tap selects calendar as well as the committed horizontal gesture");
    }

    private void finishOwnedActivity() {
        if (activity == null) return;
        runOnMainSync(() -> { if (!activity.isFinishing() && !activity.isDestroyed()) activity.finish(); });
        waitForIdleSync();
        SystemClock.sleep(900L);
        activity = null;
    }

    private void awaitSelected(int index) {
        for (int i = 0; i < 90; i++) {
            if (selected(index)) return;
            SystemClock.sleep(100L);
        }
        throw new IllegalStateException("Selected navigation tab did not become " + index);
    }

    private boolean selected(int index) {
        Tab board = tabOrNull("看板"), calendar = tabOrNull("日历");
        return board != null && calendar != null && board.selected == (index == 0) && calendar.selected == (index == 1);
    }

    private void awaitCalendar() {
        for (int i = 0; i < 70; i++) {
            if (findCalendar() != null) return;
            SystemClock.sleep(100L);
        }
        throw new IllegalStateException("Native Calendar accessibility node did not appear");
    }

    private void awaitText(String text) {
        for (int i = 0; i < 70; i++) {
            if (find(text) != null) return;
            SystemClock.sleep(100L);
        }
        throw new IllegalStateException("Expected UI text missing: " + text);
    }

    private Tab tab(String label) {
        Tab value = tabOrNull(label);
        check(value != null, "Cannot find enabled semantic tab: " + label);
        return value;
    }

    private Tab tabOrNull(String label) {
        AccessibilityNodeInfo text = find(label);
        if (text == null) return null;
        boolean selected = false;
        AccessibilityNodeInfo current = text;
        for (int depth = 0; current != null && depth < 10; depth++, current = current.getParent()) {
            boolean currentSelected = nodeSelected(current);
            selected |= currentSelected;
            // Compose can omit ACTION_CLICK on the currently selected Tab. Its
            // selected/Tab semantic owner still supplies the full touch bounds.
            if (current.isClickable() || currentSelected || isTabSemanticOwner(current)) {
                Rect bounds = new Rect(); current.getBoundsInScreen(bounds);
                return current.isEnabled() && !bounds.isEmpty() ? new Tab(bounds, selected) : null;
            }
        }
        return null;
    }

    private static boolean isTabSemanticOwner(AccessibilityNodeInfo node) {
        String className = String.valueOf(node.getClassName());
        if ("android.app.ActionBar$Tab".equals(className) || "android.widget.TabWidget".equals(className)) return true;
        if (node.getCollectionItemInfo() != null) return true;
        CharSequence role = node.getExtras().getCharSequence("AccessibilityNodeInfo.roleDescription");
        return role != null && ("tab".equalsIgnoreCase(role.toString()) || "标签页".contentEquals(role) || "标签".contentEquals(role));
    }

    private static boolean nodeSelected(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo.CollectionItemInfo item = node.getCollectionItemInfo();
        return node.isSelected() || (item != null && item.isSelected());
    }

    private AccessibilityNodeInfo find(String value) {
        clearAccessibilityCache();
        for (AccessibilityWindowInfo window : getUiAutomation().getWindows()) {
            AccessibilityNodeInfo result = findIn(window.getRoot(), value, false);
            if (result != null) return result;
        }
        return null;
    }

    private AccessibilityNodeInfo findCalendar() {
        clearAccessibilityCache();
        for (AccessibilityWindowInfo window : getUiAutomation().getWindows()) {
            AccessibilityNodeInfo result = findIn(window.getRoot(), null, true);
            if (result != null) return result;
        }
        return null;
    }

    private static AccessibilityNodeInfo findIn(AccessibilityNodeInfo node, String value, boolean calendar) {
        if (node == null) return null;
        if (Build.VERSION.SDK_INT < 33 && !node.refresh()) return null;
        if (node.isVisibleToUser() && PACKAGE.equals(String.valueOf(node.getPackageName()))) {
            String text = String.valueOf(node.getText()), description = String.valueOf(node.getContentDescription());
            if (calendar ? description.contains("视图。双指捏合缩放") : value.equals(text) || value.equals(description)) return node;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo match = findIn(node.getChild(i), value, calendar);
            if (match != null) return match;
        }
        return null;
    }

    private void clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= 33) getUiAutomation().clearCache();
    }

    private void tapTab(int index) {
        Rect bounds = tab(index == 0 ? "看板" : "日历").bounds;
        tap(bounds.exactCenterX(), bounds.exactCenterY());
    }

    private void tapNamed(String text) {
        AccessibilityNodeInfo node = find(text);
        check(node != null, "Missing touch target: " + text);
        AccessibilityNodeInfo owner = node;
        for (int depth = 0; !owner.isClickable() && depth < 10; depth++) {
            AccessibilityNodeInfo parent = owner.getParent();
            if (parent == null) break;
            owner = parent;
        }
        Rect bounds = new Rect(); owner.getBoundsInScreen(bounds);
        check(owner.isClickable() && owner.isEnabled() && !bounds.isEmpty(), "Target is not an enabled clickable control: " + text);
        tap(bounds.exactCenterX(), bounds.exactCenterY());
    }

    private void tap(float x, float y) {
        dragStart(x, y);
        SystemClock.sleep(65L);
        endGesture(MotionEvent.ACTION_UP);
    }

    private void dragStart(float x, float y) {
        check(activeDown == 0L, "Previous touch gesture is still active");
        activeDown = SystemClock.uptimeMillis();
        activeX = x; activeY = y;
        sendPointer(MotionEvent.ACTION_DOWN, x, y);
    }

    private void dragMoves(float endX, float endY, int count) {
        float startX = activeX, startY = activeY;
        for (int i = 1; i <= count; i++) {
            SystemClock.sleep(26L);
            sendPointer(MotionEvent.ACTION_MOVE, startX + (endX - startX) * i / count, startY + (endY - startY) * i / count);
        }
    }

    private void endGesture(int action) {
        check(activeDown != 0L, "No active gesture to finish");
        try { sendPointer(action, activeX, activeY); }
        finally { activeDown = 0L; }
    }

    private void cancelActiveGesture() {
        if (activeDown != 0L) endGesture(MotionEvent.ACTION_CANCEL);
    }

    private void sendPointer(int action, float x, float y) {
        MotionEvent.PointerProperties properties = new MotionEvent.PointerProperties();
        properties.id = 0; properties.toolType = MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords coordinates = new MotionEvent.PointerCoords();
        coordinates.x = x; coordinates.y = y; coordinates.size = 1f;
        coordinates.pressure = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL ? 0f : 1f;
        MotionEvent event = MotionEvent.obtain(activeDown, SystemClock.uptimeMillis(), action, 1,
            new MotionEvent.PointerProperties[]{properties}, new MotionEvent.PointerCoords[]{coordinates},
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try { check(getUiAutomation().injectInputEvent(event, true), "System rejected touchscreen action " + action); }
        finally { event.recycle(); }
        activeX = x; activeY = y;
    }

    private SharedPreferences viewport() { return getTargetContext().getSharedPreferences(VIEWPORT, Context.MODE_PRIVATE); }

    private JSONObject snapshotViewport() throws Exception {
        JSONObject result = new JSONObject();
        for (Map.Entry<String, ?> entry : new TreeMap<>(viewport().getAll()).entrySet()) {
            Object value = entry.getValue();
            JSONObject item = new JSONObject();
            if (value instanceof String) item.put("type", "string").put("value", value);
            else if (value instanceof Boolean) item.put("type", "boolean").put("value", value);
            else if (value instanceof Integer) item.put("type", "int").put("value", value);
            else if (value instanceof Long) item.put("type", "long").put("value", value.toString());
            else if (value instanceof Float) item.put("type", "floatBits").put("value", Integer.toHexString(Float.floatToRawIntBits((Float) value)));
            else if (value instanceof Set) {
                List<String> values = new ArrayList<>();
                for (Object text : (Set<?>) value) { check(text instanceof String, "Unexpected preference set member"); values.add((String) text); }
                Collections.sort(values);
                item.put("type", "stringSet").put("value", new JSONArray(values));
            } else throw new IllegalStateException("Unsupported viewport preference type: " + value);
            result.put(entry.getKey(), item);
        }
        return result;
    }

    private void restoreViewport(JSONObject snapshot) throws Exception {
        SharedPreferences.Editor editor = viewport().edit().clear();
        java.util.Iterator<String> keys = snapshot.keys();
        while (keys.hasNext()) {
            String key = keys.next(); JSONObject item = snapshot.getJSONObject(key);
            switch (item.getString("type")) {
                case "string": editor.putString(key, item.getString("value")); break;
                case "boolean": editor.putBoolean(key, item.getBoolean("value")); break;
                case "int": editor.putInt(key, item.getInt("value")); break;
                case "long": editor.putLong(key, Long.parseLong(item.getString("value"))); break;
                case "floatBits": editor.putFloat(key, Float.intBitsToFloat((int) Long.parseLong(item.getString("value"), 16))); break;
                case "stringSet": {
                    Set<String> values = new HashSet<>(); JSONArray list = item.getJSONArray("value");
                    for (int i = 0; i < list.length(); i++) values.add(list.getString(i));
                    editor.putStringSet(key, values); break;
                }
                default: throw new IllegalStateException("Unsupported captured preference type");
            }
        }
        check(editor.commit(), "Failed to restore viewport preferences");
    }

    private static String canonical(Object value) throws Exception {
        if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value; List<String> keys = new ArrayList<>();
            java.util.Iterator<String> iterator = object.keys(); while (iterator.hasNext()) keys.add(iterator.next());
            Collections.sort(keys); StringBuilder out = new StringBuilder("{");
            for (String key : keys) out.append(JSONObject.quote(key)).append(':').append(canonical(object.get(key))).append(',');
            return out.append('}').toString();
        }
        if (value instanceof JSONArray) {
            JSONArray list = (JSONArray) value; StringBuilder out = new StringBuilder("[");
            for (int i = 0; i < list.length(); i++) out.append(canonical(list.get(i))).append(',');
            return out.append(']').toString();
        }
        return value instanceof String ? JSONObject.quote((String) value) : String.valueOf(value);
    }

    private static void same(String label, JSONObject before, JSONObject after) throws Exception {
        check(canonical(before).equals(canonical(after)), label + " changed; expected=" + before + "; actual=" + after);
    }

    private JSONObject readPhase() throws Exception {
        check(phaseFile.isFile(), "Missing viewport phase; no recovery writes performed");
        JSONObject value = new JSONObject(new String(Files.readAllBytes(phaseFile.toPath()), StandardCharsets.UTF_8));
        check(PACKAGE.equals(value.getString("package")), "Captured phase belongs to another package");
        return value;
    }

    private void writePhase() throws Exception {
        AtomicFile file = new AtomicFile(phaseFile); FileOutputStream stream = null;
        try { stream = file.startWrite(); stream.write(phase.toString(2).getBytes(StandardCharsets.UTF_8)); file.finishWrite(stream); }
        catch (Exception error) { if (stream != null) file.failWrite(stream); throw error; }
    }

    private void screenshot(String name) throws Exception {
        Bitmap bitmap = getUiAutomation().takeScreenshot();
        check(bitmap != null, "Screenshot unavailable: " + name);
        try (FileOutputStream stream = new FileOutputStream(new File(directory, name + ".png"))) {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream), "Screenshot encoding failed: " + name);
        } finally { bitmap.recycle(); }
    }

    private String dumpWindows() {
        clearAccessibilityCache(); StringBuilder out = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><windows>\n");
        for (AccessibilityWindowInfo window : getUiAutomation().getWindows()) {
            out.append("<window id=\"").append(window.getId()).append("\">\n");
            dumpNode(window.getRoot(), out, 0); out.append("</window>\n");
        }
        return out.append("</windows>\n").toString();
    }

    private static void dumpNode(AccessibilityNodeInfo node, StringBuilder out, int depth) {
        if (node == null || depth > 70) return;
        Rect bounds = new Rect(); node.getBoundsInScreen(bounds);
        out.append("<node class=\"").append(xml(node.getClassName())).append("\" package=\"").append(xml(node.getPackageName()))
            .append("\" text=\"").append(xml(node.getText())).append("\" description=\"").append(xml(node.getContentDescription()))
            .append("\" selected=\"").append(nodeSelected(node)).append("\" clickable=\"").append(node.isClickable())
            .append("\" visible=\"").append(node.isVisibleToUser()).append("\" bounds=\"[").append(bounds.left).append(',').append(bounds.top)
            .append("][").append(bounds.right).append(',').append(bounds.bottom).append("]\">\n");
        for (int i = 0; i < node.getChildCount(); i++) dumpNode(node.getChild(i), out, depth + 1);
        out.append("</node>\n");
    }

    private static String xml(CharSequence value) {
        return value == null ? "" : value.toString().replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private void write(String name, String value) throws Exception {
        Files.write(new File(directory, name).toPath(), value.getBytes(StandardCharsets.UTF_8));
    }

    private void pass(String message) { report.append("PASS: ").append(message).append('\n'); checks.put(message); }
    private static void check(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }

    private static final class Tab {
        final Rect bounds; final boolean selected;
        Tab(Rect bounds, boolean selected) { this.bounds = bounds; this.selected = selected; }
    }
}
