# RC09 R8 candidate only; do not change the normal release build until
# the signed candidate passes live-stream and updater smoke tests.
# Rhino discovers native JavaScript classes/members by name.
-keep class org.mozilla.javascript.** { *; }
-keep class io.github.dustweb.yourownlive.DouyuSandbox { *; }
-keep class io.github.dustweb.yourownlive.DouyuSandbox$* { *; }

# Media3 discovers optional factories and extractors by reflection.
-keep class androidx.media3.exoplayer.hls.HlsMediaSource$Factory { public <init>(...); }
-keep class androidx.media3.extractor.** implements androidx.media3.extractor.Extractor { public <init>(...); }
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*

# Rhino's Android path uses a sealed interpreter, not JSR-223 or Java desktop.
-dontwarn javax.script.**
-dontwarn java.beans.**
