plugins {
    id("com.android.application") version "8.7.3"
    id("org.jetbrains.kotlin.android") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}

val releaseSigningEnv = listOf(
    "RELEASE_KEYSTORE_PATH", "RELEASE_KEYSTORE_PASSWORD", "RELEASE_KEY_ALIAS", "RELEASE_KEY_PASSWORD",
).associateWith { System.getenv(it)?.takeIf(String::isNotEmpty) }
val missingReleaseSigningEnv = releaseSigningEnv.filterValues { it == null }.keys.joinToString()

tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    val missing = missingReleaseSigningEnv
    doFirst {
        if (missing.isNotEmpty()) {
            throw GradleException("release builds are signed with the release key only; set $missing")
        }
    }
}

android {
    namespace = "com.diego.stepsapp"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.diego.stepsapp"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    // Debug builds use the local ~/.android/debug.keystore, so anyone can build and install
    // without a secret. Pinned because AGP would otherwise follow XDG_CONFIG_HOME elsewhere.
    signingConfigs.getByName("debug") {
        storeFile = file("${System.getProperty("user.home")}/.android/debug.keystore")
        storePassword = "android"
        keyAlias = "androiddebugkey"
        keyPassword = "android"
    }

    // Release builds are signed only with the dedicated release key, given by environment
    // variables. Without them a release build fails (see preReleaseBuild below) instead of
    // falling back to the debug key.
    signingConfigs.create("release") {
        storeFile = releaseSigningEnv["RELEASE_KEYSTORE_PATH"]?.let(::file)
        storePassword = releaseSigningEnv["RELEASE_KEYSTORE_PASSWORD"]
        keyAlias = releaseSigningEnv["RELEASE_KEY_ALIAS"]
        keyPassword = releaseSigningEnv["RELEASE_KEY_PASSWORD"]
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // F-Droid and IzzyOnDroid reject the Google-encrypted dependency block AGP adds by default.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { it.systemProperty("roborazzi.test.record", "true") }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.43.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.43.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
}
