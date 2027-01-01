import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The same key must sign every update, otherwise Android refuses to install it over the old app.
val signingFile = rootProject.file("signing/signing.properties")
val signing = Properties().apply { if (signingFile.exists()) signingFile.inputStream().use { load(it) } }

android {
    namespace = "app.lock.vault"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.lock.vault"
        minSdk = 26
        targetSdk = 36
        versionCode = 4
        versionName = "1.3"

        // Testing the updater: -PtestCode=99 -PtestName=9.9 -PupdateBase=http://10.0.2.2:8000
        findProperty("testCode")?.let { versionCode = it.toString().toInt() }
        findProperty("testName")?.let { versionName = it.toString() }
        val base = findProperty("updateBase")
        buildConfigField("String", "UPDATE_INFO", "\"${base ?: "https://raw.githubusercontent.com/aryan0k9/Lock/main"}\"")
        buildConfigField("String", "UPDATE_APK", "\"${base ?: "https://github.com/aryan0k9/Lock/releases/download"}\"")
    }
    signingConfigs {
        if (signingFile.exists()) create("release") {
            storeFile = rootProject.file("signing/lock.jks")
            storePassword = signing.getProperty("password")
            keyAlias = "lock"
            keyPassword = signing.getProperty("password")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.08.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-ui:1.11.1")
    testImplementation("junit:junit:4.13.2")
}
