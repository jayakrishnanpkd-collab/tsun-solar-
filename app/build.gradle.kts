plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Signing key: the GitHub workflow writes it from the KEYSTORE_B64 secret.
// The same key must sign every build, or the phone refuses to update the app in place.
val ksFile = System.getenv("KEYSTORE_FILE")?.let { file(it) }?.takeIf { it.exists() }
    ?: file("../signing/tsun.keystore").takeIf { it.exists() }
val ksPass = System.getenv("KEYSTORE_PASS") ?: (project.findProperty("KEYSTORE_PASS") as String?) ?: ""

android {
    namespace = "com.tsun.solardash"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.tsun.solardash"
        minSdk = 26
        targetSdk = 34
        versionCode = 30
        versionName = "4.2"
    }
    signingConfigs {
        if (ksFile != null && ksPass.isNotEmpty()) {
            create("tsun") {
                storeFile = ksFile
                storePassword = ksPass
                keyAlias = "tsun"
                keyPassword = ksPass
            }
        }
    }
    buildTypes {
        debug {
            signingConfigs.findByName("tsun")?.let { signingConfig = it }
        }
        release {
            isMinifyEnabled = false
            isDebuggable = false
            signingConfigs.findByName("tsun")?.let { signingConfig = it }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

// Name the installable file plainly: SolarMonitor-<version>.apk
android.applicationVariants.all {
    outputs.all {
        (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl).outputFileName = "SolarMonitor-${versionName}.apk"
    }
}
