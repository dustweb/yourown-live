package io.github.dustweb.yourownlive.smoke;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.ByteArrayOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * Independent in-process runtime test, built as its own APK with no
 * dependencies on the tested project's classpath. In particular, there
 * is no AndroidJUnitRunner, androidx.tracing, or AGP tested-app dependency
 * stripping. The target is either original ordinary or R8 APK, signed
 * only with a temporary emulator test key.
 */
public final class PlatformSmokeRunner extends Instrumentation {
    private static final String TARGET = "io.github.dustweb.yourownlive";
    private static final long UI_TIMEOUT = 20000L;
    private final StringBuilder report = new StringBuilder();
    private UiAutomation automation;
    private Context target;
    private SharedPreferences prefs;
    private String launcher;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override public void onStart() {
        Bundle output = new Bundle();
        int code = Activity.RESULT_CANCELED;
        try {
            target = getTargetContext();
            check(TARGET.equals(target.getPackageName()), "Wrong instrumentation target");
            prefs = target.getSharedPreferences("MainActivity", Context.MODE_PRIVATE);
            Intent intent = target.getPackageManager().getLaunchIntentForPackage(TARGET);
            check(intent != null && intent.getComponent() != null, "No launcher");
            ComponentName component = intent.getComponent();
            launcher = component.flattenToShortString();
            automation = getUiAutomation();
            check(automation != null, "UiAutomation unavailable");
            progress("runtime reflection");
            runtimeReflection();
            pass("rhinoAndMedia3ReflectionOnDevice");
            progress("launch and navigation");
            navigationThemeAndLifecycle();
            pass("navigationThemeAndLifecycle");
            report.append("PLATFORM_SMOKE_OK\n");
            code = Activity.RESULT_OK;
        } catch (Throwable failure) {
            report.append("PLATFORM_SMOKE_FAILED\n");
            StringWriter stack = new StringWriter();
            failure.printStackTrace(new PrintWriter(stack));
            report.append(stack.toString());
        } finally {
            output.putString("stream", "\n" + report);
            finish(code, output);
        }
    }

    private void progress(String name) {
        Bundle status = new Bundle();
        status.putString("stream", "\nSTEP " + name + "\n");
        sendStatus(0, status);
    }

    private void pass(String name) {
        report.append("PASS ").append(name).append('\n');
        Bundle status = new Bundle();
        status.putString("stream", "\nPASS " + name + "\n");
        sendStatus(0, status);
    }

    private static void check(boolean ok, String description) {
        if (!ok) throw new AssertionError(description);
    }

    private String shell(String command) throws Exception {
        try (ParcelFileDescriptor.AutoCloseInputStream in =
                 new ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[2048];
            for (int count; (count = in.read(buffer)) != -1;) out.write(buffer, 0, count);
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    private void launch(boolean clearTask) throws Exception {
        String response = shell("am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "
            + (clearTask ? "--activity-clear-task " : "")
            + "--activity-new-task -n " + launcher);
        check(!response.contains("Error:") && !response.contains("Exception"),
            "Activity launch failed: " + response);
    }

    /** Search only visible target-app nodes, not launcher or permission UI. */
    private AccessibilityNodeInfo find(AccessibilityNodeInfo node, String wanted, boolean description) {
        if (node == null) return null;
        CharSequence value = description ? node.getContentDescription() : node.getText();
        if (node.isVisibleToUser() && TARGET.contentEquals(
                node.getPackageName() == null ? "" : node.getPackageName())
                && value != null && wanted.contentEquals(value)) {
            return AccessibilityNodeInfo.obtain(node);
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                AccessibilityNodeInfo found = find(child, wanted, description);
                if (found != null) return found;
            } finally {
                child.recycle();
            }
        }
        return null;
    }

    private AccessibilityNodeInfo findNow(String value, boolean description) {
        AccessibilityNodeInfo root = automation.getRootInActiveWindow();
        if (root == null) return null;
        try { return find(root, value, description); }
        finally { root.recycle(); }
    }

    private AccessibilityNodeInfo await(String value, boolean description) {
        long end = SystemClock.elapsedRealtime() + UI_TIMEOUT;
        do {
            AccessibilityNodeInfo found = findNow(value, description);
            if (found != null) return found;
            SystemClock.sleep(120);
        } while (SystemClock.elapsedRealtime() < end);
        throw new AssertionError("Missing UI: " + (description ? "description=" : "text=") + value);
    }

    private void text(String value) {
        AccessibilityNodeInfo node = await(value, false);
        node.recycle();
    }

    private void gone(String value) {
        long end = SystemClock.elapsedRealtime() + UI_TIMEOUT;
        do {
            AccessibilityNodeInfo node = findNow(value, false);
            if (node == null) return;
            node.recycle();
            SystemClock.sleep(120);
        } while (SystemClock.elapsedRealtime() < end);
        throw new AssertionError("UI did not disappear: " + value);
    }

    private void click(String value, boolean description) throws Exception {
        AccessibilityNodeInfo node = await(value, description);
        Rect bounds = new Rect();
        try {
            node.getBoundsInScreen(bounds);
            check(!bounds.isEmpty(), "Empty touch target: " + value);
        } finally { node.recycle(); }
        shell("input tap " + bounds.centerX() + " " + bounds.centerY());
    }

    private void tab(String name) throws Exception { click(name, true); }

    private void theme(String label, String expected) throws Exception {
        click("主题", false);
        text("应用主题");
        click(label, false);
        gone("应用主题");
        text("主题");
        text(label);
        check(expected.equals(prefs.getString("appearanceTheme", null)),
            "Theme preference not saved: " + expected);
    }

    private void navigationThemeAndLifecycle() throws Exception {
        shell("input keyevent 82");
        shell("wm dismiss-keyguard");
        check(prefs.edit().clear().putString("appearanceTheme", "DARK")
            .putInt("startTab", 1).commit(), "Cannot initialize test preferences");
        launch(true);
        text("发现直播");
        tab("收藏"); text("关注的直播间");
        tab("播放"); text("想看哪一场直播？");
        click("添加直播间", true); text("粘贴");
        click("关闭", true); gone("粘贴");
        tab("设置"); text("主题");
        progress("light theme");
        theme("浅色", "LIGHT");
        progress("system theme");
        theme("跟随系统", "SYSTEM");
        progress("dark theme");
        theme("深色", "DARK");
        shell("input keyevent KEYCODE_BACK");
        text("发现直播");
        tab("收藏"); text("关注的直播间");
        progress("background and foreground");
        shell("input keyevent KEYCODE_HOME");
        gone("关注的直播间");
        // Return via the real launcher path; do not clear the saved Activity.
        launch(false);
        text("关注的直播间");
        launch(true);
        text("发现直播");
    }

    private Class<?> targetClass(String name) throws ClassNotFoundException {
        return Class.forName(name, true, target.getClassLoader());
    }

    private void runtimeReflection() throws Exception {
        Class<?> sandbox = targetClass(TARGET + ".DouyuSandbox");
        Object instance = sandbox.getField("INSTANCE").get(null);
        String script = "function ub98484234(r,d,t){return 'sign='+CryptoJS.MD5(r+d+t)+'&safe='+(typeof Packages)+'&java='+(typeof java);}";
        byte[] digest = MessageDigest.getInstance("MD5")
            .digest("123fixture42".getBytes(StandardCharsets.UTF_8));
        StringBuilder expected = new StringBuilder("sign=");
        for (byte b : digest) expected.append(String.format(Locale.ROOT, "%02x", b & 255));
        expected.append("&safe=undefined&java=undefined");
        Object actual = sandbox.getMethod("sign", String.class, String.class, String.class, long.class)
            .invoke(instance, script, "123", "fixture", 42L);
        check(expected.toString().equals(actual), "Rhino digest or Java isolation mismatch");
        check(targetClass("androidx.media3.exoplayer.hls.HlsMediaSource$Factory")
            .getConstructors().length > 0, "HLS factory constructors missing");
        check(targetClass(TARGET + ".MainActivity") != null, "MainActivity missing");
        check(targetClass(TARGET + ".AudioService") != null, "AudioService missing");
    }
}
