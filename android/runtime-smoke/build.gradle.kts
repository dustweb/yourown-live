// Standalone Android system instrumentation. No AndroidX/JUnit/Kotlin
// runtime is shared with the target or subject to its R8 configuration.
plugins {
    id("com.android.application")
}
android {
    namespace = "io.github.dustweb.yourownlive.smoke"
    compileSdk = 35
    defaultConfig {
        applicationId = "io.github.dustweb.yourownlive.smoke"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
