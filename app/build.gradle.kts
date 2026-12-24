import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    id("dev.rikka.tools.refine")
}

val keystoreProperties = Properties().apply {
    val propsFile = rootProject.file("keystore.properties")
    if (propsFile.exists()) {
        propsFile.inputStream().use { load(it) }
    }
}

android {
    namespace = "com.sovereign.app"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.sovereign.app"
        minSdk = 26
        targetSdk = 37
        versionCode = 72
        versionName = "1.1.35-kerneltest"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            if (keystoreProperties.getProperty("storeFile") != null) {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
        getByName("debug") {
            if (keystoreProperties.getProperty("storeFile") != null) {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    flavorDimensions += "channel"

    productFlavors {
        create("beta") {
            dimension = "channel"
            // 1.0.20: beta installs side-by-side with the public app as
            // its own package (com.sovereign.app.beta, "Sovereign Beta"),
            // so both channels can live on one phone.
            applicationIdSuffix = ".beta"
            versionNameSuffix = "-beta"
            buildConfigField("String", "CHANNEL", "\"beta\"")
            buildConfigField("boolean", "SECURE_VAULT_SCREEN", "false")
        }
        create("public") {
            dimension = "channel"
            buildConfigField("String", "CHANNEL", "\"public\"")
            buildConfigField("boolean", "SECURE_VAULT_SCREEN", "true")
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            // Optimization OFF for the beta: R8 repackaging crashed the
            // release build at launch (IllegalAccessError: kotlin.text.h
            // extended by an obfuscated app class, SovereignSu.kt:350,
            // 2026-11-21). Ship the debug-proven code shape; revisit with
            // proper keep rules after beta.
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    packaging {
        jniLibs {
            // Stage 3: librish.so must exist as a real file in the
            // native lib dir - Sovereign's Shizuku server loads it by
            // absolute path (System.load), which fails when the .so
            // stays compressed inside the APK.
            useLegacyPackaging = true
            // ML Kit's translation engine is ~16 MB per ABI. Ship it for arm64
            // phones only (plus x86_64 in debug, for the emulator); on other ABIs
            // AutoTranslate.available() is false and the picker hides the section.
            excludes += setOf("lib/x86/libtranslate_jni.so", "lib/armeabi-v7a/libtranslate_jni.so")
            // The Magisk binaries are prebuilt, already-stripped ELF
            // executables shipped under the lib*.so name. They must reach
            // the device byte-for-byte: never run AGP's strip over them, or
            // magiskboot / the embedded magisk payload would be corrupted.
            keepDebugSymbols += setOf(
                "**/libmagiskboot.so",
                "**/libmagiskinit.so",
                "**/libmagisk.so",
                "**/libmagiskpolicy.so",
                "**/libinit-ld.so",
                "**/libbusybox.so",
                "**/libbootctl.so"
            )
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation("com.lambdapioneer.argon2kt:argon2kt:1.6.0")
    implementation("androidx.credentials:credentials:1.5.0")
    implementation("com.flyfishxu:kadb:2.1.1")
    implementation("androidx.camera:camera-core:1.4.2")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("com.google.zxing:core:3.5.3")
    testImplementation(libs.junit)
    testImplementation("org.json:json:20240303")
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
    // Stage 3 - Shizuku compatibility (vendored contract module + server deps)
    implementation(project(":shizuku-compat"))
    implementation("com.google.code.gson:gson:2.13.1")
    // On-device translation for languages we don't ship (AutoTranslate.kt)
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("dev.rikka.rikkax.parcelablelist:parcelablelist:2.0.1")
    compileOnly("dev.rikka.hidden:stub:4.4.0")
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        variant.packaging.jniLibs.excludes.add("lib/x86_64/libtranslate_jni.so")
    }
}
