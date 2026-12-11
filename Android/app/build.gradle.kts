
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Every commit gets its own build number, so CI APKs between version bumps
// still install over each other. Needs full history: a shallow clone counts 1,
// and a tarball without .git counts 0. Both still sort above the old scheme.
val gitCommitCount = runCatching {
    providers.exec { commandLine("git", "rev-list", "--count", "HEAD") }
        .standardOutput.asText.get().trim().toInt()
}.getOrDefault(0)

// Same string as GIT_REV in the Makefile, so the About row and the backend's
// help name the same commit
val gitRev = runCatching {
    providers.exec { commandLine("git", "describe", "--always", "--dirty", "--exclude=*") }
        .standardOutput.asText.get().trim().ifEmpty { null }
}.getOrNull() ?: "unknown"

// One version for the app and the backend it ships: DS_VERSION from the C header
val dsVersionName = Regex("#define\\s+DS_VERSION\\s+\"([^\"]+)\"")
    .find(file("../../src/include/droidspaces.h").readText())?.groupValues?.get(1) ?: "1.0.0"
// ponytail: 10000 commits per release before the suffix spills into the next slot; still monotonic, just ugly
val dsVersionCodeVal = dsVersionName.split(".").let { parts ->
    try {
        val major = parts.getOrNull(0)?.toInt() ?: 1
        val minor = parts.getOrNull(1)?.toInt() ?: 0
        val patch = parts.getOrNull(2)?.toInt() ?: 0
        major * 1000 + minor * 100 + patch * 10
    } catch (e: Exception) {
        1
    }
} * 10000 + gitCommitCount

android {
    namespace = "com.droidspaces.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.droidspaces.app"
        minSdk = 26
        targetSdk = 34
        versionCode = dsVersionCodeVal
        versionName = dsVersionName
        buildConfigField("String", "GIT_REV", "\"$gitRev\"")
    }

    signingConfigs {
        // droidspaces.keystore signs debug and release alike. The passwords come
        // from -P, gradle.properties or ~/.gradle/gradle.properties.
        val keystoreFile = file("../../droidspaces.keystore")
        val keystorePassword = providers.gradleProperty("KEYSTORE_PASSWORD").orNull ?: ""
        if (keystorePassword.isEmpty() &&
            rootProject.file("local.properties").let { it.exists() && it.readText().contains("KEYSTORE_PASSWORD") }
        ) logger.warn("KEYSTORE_PASSWORD in local.properties is no longer read: move it, KEY_ALIAS and KEY_PASSWORD to ~/.gradle/gradle.properties or pass them with -P, or the release APK comes out unsigned")
        val keyAliasName = providers.gradleProperty("KEY_ALIAS").orNull ?: "droidspaces"
        val actualKeyPassword = providers.gradleProperty("KEY_PASSWORD").orNull ?: keystorePassword

        if (keystoreFile.exists() && keystorePassword.isNotEmpty()) {
            getByName("debug") {
                storeFile = keystoreFile
                storePassword = keystorePassword
                keyAlias = keyAliasName
                keyPassword = actualKeyPassword
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = true
            }
            create("release") {
                storeFile = keystoreFile
                storePassword = keystorePassword
                keyAlias = keyAliasName
                keyPassword = actualKeyPassword
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = true
            }
        }
        // No release key (a fork, a pull request): the release build type signs with
        // the debug config below. AGP creates ~/.android/debug.keystore when that
        // config's file is missing, as on a fresh runner, but only for the config
        // named "debug", not for a copy of it under another name.
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    // res/xml/_generated_res_locale_config.xml, one entry per values-<locale>
    // folder (a folder holding only a dimens override would count too) plus
    // res/resources.properties' unqualifiedResLocale, wired into the manifest by
    // AGP. LocaleHelper reads the same file for the language picker.
    androidResources {
        generateLocaleConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf(
            "-Xno-param-assertions", // Remove parameter assertions in release builds
            "-Xno-call-assertions", // Remove call assertions in release builds
            "-Xno-receiver-assertions", // Remove receiver assertions in release builds
            "-Xbackend-threads=0" // Use all available threads for compilation
        )
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

// This fork ships no native backend: PRoot is an aarch64 binary copied out of
// assets at first run, so the build has no make step and no generated assets.

dependencies {
    // Compose BOM
    // 2026.06.01 is the last BOM on the Compose 1.11 line; 1.12 wants compileSdk 37 and AGP 9.
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    // material3 1.4.0 stable stripped every Expressive API (wavy progress, LoadingIndicator,
    // ButtonGroup). 1.5.0-alpha18 is the alpha that promoted the wavy indicator to stable
    // and the last one built against Compose 1.11; alpha20 onward needs Compose 1.12.
    implementation("androidx.compose.material3:material3:1.5.0-alpha18")
    implementation("androidx.compose.material:material-icons-extended")

    // Core Android
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.7.0")
    implementation("androidx.lifecycle:lifecycle-process:2.7.0")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.11.0")

    // Removed App Startup library - direct initialization in Application.onCreate() is faster
    // Eliminates ContentProvider overhead (~5-10ms saved)

    // Navigation
    implementation("androidx.navigation:navigation-compose:2.7.7")

    // ViewModel
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.7.0")

    // Coroutines - latest version for better performance
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")

    // Unpacking a PRoot rootfs. A helper binary cannot do it: the app sandbox
    // kills the bundled busybox with SIGSYS, and PRoot needs a rootfs to exist
    // before it can run anything. Pure Java is the only path that needs no root.
    implementation("org.apache.commons:commons-compress:1.26.2")
    implementation("org.tukaani:xz:1.9")

    // Terminal emulator (ported from LXC-Manager / termux-app)
    // 0.118.3 consumes unsupported CSI private-parameter sequences (ESC [ = / ESC [ <)
    // instead of leaking them to the screen — fish 4.x probes with ESC[=5u.
    implementation("com.github.termux.termux-app:terminal-view:0.118.3")
    implementation("com.github.termux.termux-app:terminal-emulator:0.118.3")

    // Debug
    debugImplementation("androidx.compose.ui:ui-tooling")
}
