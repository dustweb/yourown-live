# RC09 R8 candidate only; do not change the normal release build until
# the signed candidate passes live-stream and updater smoke tests.
# Keep Rhino interpreter/runtime classes used by native JS initialization.
# Do not pin desktop shell/debugger tools: Android lacks AWT and Swing.
-keep class !org.mozilla.javascript.tools.**,org.mozilla.javascript.** { *; }
# Fail the minified build if the unused desktop debugger survives shrinking.
-checkdiscard class org.mozilla.javascript.tools.debugger.**
-keep class io.github.dustweb.yourownlive.DouyuSandbox { *; }
-keep class io.github.dustweb.yourownlive.DouyuSandbox$* { *; }

# Media3 discovers optional factories and extractors by reflection.
-keep class androidx.media3.exoplayer.hls.HlsMediaSource$Factory { public <init>(...); }
-keep class androidx.media3.extractor.** implements androidx.media3.extractor.Extractor { public <init>(...); }
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*

# Rhino's Android path uses a sealed interpreter, not JSR-223 or Java desktop.
# Only suppress known optional JVM desktop APIs; other missing classes remain fatal.
-dontwarn javax.script.**
-dontwarn java.beans.**
-dontwarn java.awt.**
-dontwarn javax.swing.**

# Persisted enum names and identities must remain stable across R8/AGP upgrades.
-keep enum io.github.dustweb.yourownlive.ThemeMode { *; }
-keep enum io.github.dustweb.yourownlive.Platform { *; }
-keep enum io.github.dustweb.yourownlive.BufferProfile { *; }
