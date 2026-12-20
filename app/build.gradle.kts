@file:OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)

import com.android.build.api.variant.HasHostTestsBuilder
import com.android.build.api.variant.HostTestBuilder
import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("io.github.takahirom.roborazzi")
}

android {
    namespace = "com.inspira.app"
    compileSdk = 37

    // Only OCR ships by default. A private seed is available to local debug builds.
    sourceSets.getByName("main").assets.setSrcDirs(listOf(file("src/main/ocr-assets")))
    val privateAssets = providers.gradleProperty("recoveryPrivateAssetsDir").orNull
    if (privateAssets != null && providers.gradleProperty("excludeRecoveryArchives").orNull != "true") {
        val supplied = File(privateAssets)
        require(supplied.isAbsolute) { "recoveryPrivateAssetsDir must be an absolute path." }
        val directory = supplied.canonicalFile
        require(!directory.toPath().startsWith(rootProject.projectDir.canonicalFile.toPath())) {
            "Keep private recovery assets outside the Git checkout."
        }
        val delivery = directory.resolve("delivery")
        val archives = delivery.listFiles().orEmpty()
        val permitted = setOf("requested-library.zip", "requested-library-2026-11-23.zip")
        require(directory.listFiles()?.map { it.name } == listOf("delivery") && archives.isNotEmpty() &&
            archives.all { it.isFile && it.name in permitted }) {
            "recoveryPrivateAssetsDir must contain only delivery/ with supported recovery archives."
        }
        sourceSets.getByName("debug").assets.srcDir(directory)
    }

    defaultConfig {
        applicationId = "com.inspira.app.recovery"
        minSdk = 26
        targetSdk = 37
        versionCode = 88
        versionName = "0.79.4-recovery"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        if (providers.gradleProperty("recoveryArmOnly").orNull == "true") {
            ndk.abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        create("recovery") {
            storeFile = file(providers.environmentVariable("RECOVERY_KEYSTORE").orElse(rootProject.layout.projectDirectory.file(".local/recovery.jks").asFile.absolutePath).get())
            storePassword = providers.environmentVariable("RECOVERY_STORE_PASSWORD").orElse("android").get()
            keyAlias = "recovery"
            keyPassword = providers.environmentVariable("RECOVERY_KEY_PASSWORD").orElse("android").get()
        }
    }
    buildTypes {
        debug {
            if (providers.gradleProperty("recoverySignDebug").orNull == "true") {
                signingConfig = signingConfigs.getByName("recovery")
            }
        }
        // The historical fidelity harness measures a variant of its own. Its
        // media lives in `src/harness/res`, so it reaches the harness tests
        // but never rides along in a distributable APK. The rule "no fixtures
        // in runtime" has to hold for resources as well as for code.
        create("harness") {
            initWith(getByName("debug"))
            matchingFallbacks += "debug"
        }
        release {
            signingConfig = signingConfigs.getByName("recovery")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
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

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

// The fidelity harness measures the `harness` variant, because only that
// variant carries the media of the accepted reference. A unit test takes the
// resources of the tested variant, so the product variants must not run the
// harness tests: they would compile against an R class without the media and
// would render the reference screens without their pictures.
//
// AGP 9 took `enableUnitTest` away from the plain variant builder, so the
// tests of a host are switched through the map of the host tests now. This is
// the way the sample "disableTests" of Google's gradle-recipes does it.
androidComponents {
    beforeVariants(selector().withBuildType("debug")) {
        (it as? HasHostTestsBuilder)?.hostTests?.get(HostTestBuilder.UNIT_TEST_TYPE)?.enable = false
    }
    beforeVariants(selector().withBuildType("release")) {
        (it as? HasHostTestsBuilder)?.hostTests?.get(HostTestBuilder.UNIT_TEST_TYPE)?.enable = false
    }
}

roborazzi {
    // This directory contains ACTUAL run output only. It is intentionally outside
    // design/reference and must never be promoted to a canonical reference automatically.
    outputDir.set(layout.buildDirectory.dir("outputs/roborazzi/actual"))
    compare {
        outputDir.set(layout.buildDirectory.dir("outputs/roborazzi/compare"))
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.08.00")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-text")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-ui-compose:1.11.1")
    implementation("io.coil-kt.coil3:coil:3.4.0")
    implementation("me.saket.telephoto:zoomable-image-coil3:0.19.0")

    implementation("androidx.work:work-runtime-ktx:2.11.0")
    implementation("org.jsoup:jsoup:1.21.2")
    implementation("net.dankito.readability4j:readability4j:1.0.8")
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.23.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.compose.material:material-icons-core:1.7.8")

    debugImplementation(composeBom)
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")

    testImplementation(composeBom)
    testImplementation("junit:junit:4.13.2")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test.ext:junit:1.3.0")
    testImplementation("org.robolectric:robolectric:4.16.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.74.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.74.0")
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

// Portable override for restricted/offline runners; no machine path in source.
tasks.withType<Test>().configureEach {
    providers.gradleProperty("robolectricSdkDir").orNull?.let {
        systemProperty("robolectric.offline", "true")
        systemProperty("robolectric.dependency.dir", it)
    }
    maxHeapSize = "3g"
}
