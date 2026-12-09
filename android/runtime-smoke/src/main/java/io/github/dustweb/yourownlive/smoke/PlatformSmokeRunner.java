package io.github.dustweb.yourownlive.smoke;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.os.Bundle;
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
 * only with a temporary emulator test key. UI tests run separately via
 * host ADB so the instrumentation cannot affect Activity startup.
 */
public final class PlatformSmokeRunner extends Instrumentation {
    private static final String TARGET = "io.github.dustweb.yourownlive";
    private final StringBuilder report = new StringBuilder();
    private Context target;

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
            progress("runtime reflection");
            runtimeReflection();
            pass("rhinoAndMedia3ReflectionOnDevice");
            report.append("PLATFORM_REFLECTION_OK\n");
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
