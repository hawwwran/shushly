plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.hawwwran.shushly"
    // compileSdk 36 (Android 16 APIs to satisfy current AndroidX); targetSdk stays 35
    // (the test device's Android 15 runtime behavior, per the design analysis).
    compileSdk = 36

    defaultConfig {
        applicationId = "com.hawwwran.shushly"
        minSdk = 31
        targetSdk = 35
        versionCode = 3
        versionName = "1.0.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            // The release key stays out of git (docs/signing.md); its passwords come from
            // ~/.gradle/gradle.properties. The release script builds in a fresh clone, which has no
            // keystore, and points at the checkout's with -PSHUSHLY_KEYSTORE_FILE.
            val keystoreProperty = project.findProperty("SHUSHLY_KEYSTORE_FILE") as? String
            val keystore = rootProject.file(keystoreProperty ?: "keystore.jks")
            // Without this a wrong path would quietly give an unsigned release APK.
            if (keystoreProperty != null && !keystore.isFile) {
                throw GradleException("SHUSHLY_KEYSTORE_FILE is not a file: $keystore")
            }
            if (keystore.isFile) {
                storeFile = keystore
                storePassword = (project.findProperty("SHUSHLY_KEYSTORE_PASSWORD") as? String) ?: ""
                keyAlias = (project.findProperty("SHUSHLY_KEY_ALIAS") as? String)?.ifBlank { null } ?: "shushly"
                keyPassword = (project.findProperty("SHUSHLY_KEY_PASSWORD") as? String) ?: ""
            }
        }
    }

    buildTypes {
        // Another app next to the released one, signed with the computer's debug key: it can't
        // update the released app nor be updated by a release.
        debug {
            applicationIdSuffix = ".debug"
            isDebuggable = true
            buildConfigField("boolean", "USE_FAKE_CLASSIFIER", "true")
        }
        release {
            // Without the keystore (another computer) the APK comes out unsigned.
            signingConfig = signingConfigs.getByName("release").takeIf { it.storeFile != null }
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            buildConfigField("boolean", "USE_FAKE_CLASSIFIER", "false")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            // Let android.util.Log (and other android.jar stubs) return defaults instead of throwing,
            // so pipeline logic is testable in pure JVM without Robolectric.
            isReturnDefaultValues = true
        }
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/LICENSE*",
                "/META-INF/DEPENDENCIES",
            )
        }
    }
}

val signingCheckTask = "validateSigningRelease"

// With the keystore but without its password, packaging would stop at a "password was incorrect"
// that names neither the property nor the file it belongs in.
tasks.matching { it.name == signingCheckTask }.configureEach {
    val missing = listOf("SHUSHLY_KEYSTORE_PASSWORD", "SHUSHLY_KEY_PASSWORD")
        .filter { (project.findProperty(it) as? String).isNullOrBlank() }
    // An input, so that Gradle doesn't skip the task as up to date after the line went missing.
    inputs.property("missingSigningProperties", missing)
    doFirst {
        if (missing.isNotEmpty()) {
            throw GradleException(
                "Not set in ~/.gradle/gradle.properties: ${missing.joinToString()} (docs/signing.md)",
            )
        }
    }
}

// The task name is the Android plugin's. Without this, a plugin that renamed the task would drop
// the check above without a word.
afterEvaluate {
    val releaseIsSigned = android.buildTypes.getByName("release").signingConfig != null
    if (releaseIsSigned && signingCheckTask !in tasks.names) {
        throw GradleException(
            "No $signingCheckTask task: give the missing-password check in app/build.gradle.kts " +
                "the Android plugin's current name for it",
        )
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)

    implementation(libs.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.work.runtime.ktx)

    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.security.crypto)
    debugImplementation(libs.okhttp.logging)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver3.junit4)
    testImplementation(libs.turbine)
}
