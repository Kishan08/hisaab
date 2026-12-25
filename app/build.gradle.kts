import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.room)
    alias(libs.plugins.baselineprofile)
}

// Signing secrets live outside the repo: ~/.keystores/hisaab/keystore.properties
val keystoreProps = Properties().apply {
    val f = File(System.getProperty("user.home"), ".keystores/hisaab/keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "app.hisaab"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.hisaab"
        minSdk = 26
        targetSdk = 36
        // Bump both for every release (see CLAUDE.md).
        versionCode = 7
        versionName = "0.5.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (keystoreProps.getProperty("storeFile") != null) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    // Release APK is app/build/outputs/apk/release/hisaab-release.apk ("-unsigned" without the keystore, e.g. F-Droid).
    @Suppress("DEPRECATION")
    applicationVariants.all {
        val variant = this
        outputs.all {
            if (variant.buildType.name == "release") {
                val signed = variant.signingConfig != null
                (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl).outputFileName =
                    if (signed) "hisaab-release.apk" else "hisaab-release-unsigned.apk"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        // The text recognition runtime is large: compressing native libraries roughly halves the download.
        jniLibs.useLegacyPackaging = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    // Migration tests (MigrationTestHelper) read the exported schemas as assets. Robolectric only sees the
    // variant's assets, so they're in debug builds; release builds don't contain them.
    sourceSets {
        getByName("debug").assets.srcDir("$projectDir/schemas")
        getByName("androidTest").assets.srcDir("$projectDir/schemas")
        // The rendered sample receipts the unit tests use.
        getByName("androidTest").assets.srcDir("$projectDir/src/test/resources")
    }

    // F-Droid: don't embed the Google Play dependency-info signing block.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

// BillSamplesTest reads a local folder, so tests must run again when it changes.
tasks.withType<Test>().configureEach {
    inputs.files(rootProject.fileTree("bill-samples")).withPropertyName("billSamples").withPathSensitivity(PathSensitivity.RELATIVE)
}

// Exported Room schemas are checked in so every future migration can be tested.
room {
    schemaDirectory("$projectDir/schemas")
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":sms-parser"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material3.navigation.suite)
    implementation(libs.compose.material.icons.extended)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.sqlcipher.android)
    implementation(libs.androidx.sqlite)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.onnxruntime.android)
    "baselineProfile"(project(":baselineprofile"))

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    testImplementation(libs.junit)
    // The same runtime for the PC, so tests can run the real models.
    testImplementation(libs.onnxruntime.jvm)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.room.testing)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
