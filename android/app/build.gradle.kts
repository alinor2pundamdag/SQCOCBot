import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// F6 permanent release signing (BLUEPRINT_V03 §10): credentials come
// from keystore/keystore.properties when present (local dev), else
// from env vars (GitHub Actions secrets). NEVER hardcode passwords
// here; the properties file and keystore are gitignored.
val keystoreProps = Properties().apply {
    // rootProject is android/ (settings.gradle.kts lives there); the
    // keystore dir is at repo root, one level up.
    val f = rootProject.file("../keystore/keystore.properties")
    if (f.isFile) f.inputStream().use { load(it) }
}
fun signingValue(prop: String, env: String): String? =
    (keystoreProps.getProperty(prop) ?: System.getenv(env))?.takeIf { it.isNotBlank() }

val releaseStoreFile = signingValue("storeFile", "KEYSTORE_PATH")
val releaseStorePassword = signingValue("storePassword", "STORE_PASSWORD")
val releaseKeyAlias = signingValue("keyAlias", "KEY_ALIAS")
val releaseKeyPassword = signingValue("keyPassword", "KEY_PASSWORD")
val hasReleaseSigning = releaseStoreFile != null && releaseStorePassword != null &&
    releaseKeyAlias != null && releaseKeyPassword != null

android {
    namespace = "com.sqcocbot.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.sqcocbot.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 5
        versionName = "0.3.2"
    }

    signingConfigs {
        create("release") {
            if (hasReleaseSigning) {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            // Signed with the permanent release key when configured
            // (local keystore.properties or CI env); falls back to the
            // debug key when absent so dev builds still work.
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            } else {
                // Never silent: a "release" APK signed with the debug
                // key cannot be updated by the permanent-key build.
                logger.warn("WARNING: release signing NOT configured (no keystore.properties/env) — release build will be DEBUG-signed and cannot update the permanent-key app. See docs/BUILD.md.")
            }
            // Minify/shrink stay OFF deliberately: the bot resolves
            // template/step names by reflection and string keys at
            // runtime (settings gates, template names, attack-plan
            // replay) — R8 obfuscation/stripping would break them.
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    // AGP 8+ no longer compiles AIDL automatically — opt in explicitly
    // (IShellScreencap.aidl, G3/G4 Shizuku binder).
    buildFeatures {
        aidl = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    implementation("androidx.drawerlayout:drawerlayout:1.2.0")
    // Template matching on-device (see docs/ARCHITECTURE.md). Optional at
    // runtime: TemplateMatcher falls back to a pure-Kotlin NCC if absent.
    implementation("org.opencv:opencv:4.10.0")
    // F3 OCR (BLUEPRINT_V03 §6): ML Kit Text Recognition v2, bundled Latin
    // model — on-device, no network at runtime, no tessdata, no own .so.
    // Honest caveat: resolves via Google Play Services at install time.
    implementation("com.google.mlkit:text-recognition:16.0.0")
    // G3 Shizuku S0/S1 (BLUEPRINT_V031 §3): optional reliability layer —
    // the app stays 100% functional without the Shizuku app installed.
    // api: rikka.shizuku.Shizuku binder helpers + UserServiceArgs (13.1.5,
    // Maven Central; newProcess was REMOVED in 13.x — shell commands go
    // through a UserService, see ShizukuScreencapService.kt).
    // provider: rikka.shizuku.ShizukuProvider, the manifest-declared
    // callback host the Shizuku app binds back to (required for the
    // Shizuku backend; also auto-inits Sui since v12.1.0).
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
