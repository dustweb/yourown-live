plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
val smokeType = providers.gradleProperty("smokeBuildType").orElse("debug").get()
require(smokeType in setOf("debug", "release", "minified"))
android {
    testBuildType = smokeType
    namespace = "io.github.dustweb.yourownlive"
    compileSdk = 35
    defaultConfig {
        applicationId = "io.github.dustweb.yourownlive"
        minSdk = 29
        targetSdk = 35
        versionCode = 10008
        versionName = "1.0.0-rc09"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildTypes {
        if (smokeType == "release") {
            getByName("release").signingConfig = signingConfigs.getByName("debug")
        }
        create("minified") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
            if (smokeType == "minified") signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            testProguardFiles("proguard-android-test.pro")
        }
    }
}
dependencies {
    val media3 = "1.5.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    implementation("androidx.core:core:1.15.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.activity:activity:1.9.3")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.mozilla:rhino:1.7.15")
    implementation("org.brotli:dec:0.1.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("com.google.errorprone:error_prone_annotations:2.28.0")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
