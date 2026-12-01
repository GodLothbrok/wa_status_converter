plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
// Versi otomatis: naik setiap run GitHub Actions (lokal: nilai default)
val runNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0
val shortSha = System.getenv("GITHUB_SHA")?.take(7)

android {
    namespace = "com.ciater.waconverter"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.ciater.waconverter"
        minSdk = 29
        targetSdk = 34
        versionCode = 10 + runNumber
        versionName = if (runNumber > 0) "1.1.$runNumber-$shortSha" else "1.1.0-local"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-ktx:1.9.0")
    implementation("androidx.media3:media3-common:1.4.1")
    implementation("androidx.media3:media3-effect:1.4.1")
    implementation("androidx.media3:media3-transformer:1.4.1")
}
