plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.davidilicht.nigun"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.davidilicht.nigun"
        minSdk = 23
        targetSdk = 35
        versionCode = 4
        versionName = "4.0.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")
    implementation("androidx.media3:media3-transformer:1.5.1")
}
