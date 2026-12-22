// Sovereign Power-Menu Xposed/LSPosed module.
//
// Standalone APK, intentionally NOT wired into the root project's
// settings.gradle yet, so the main Sovereign app build stays untouched until
// this is Cuttlefish-proven. To build it, add to settings.gradle:
//
//     include(":module:powermenu")
//
// then:  ./gradlew :module:powermenu:assembleRelease
// (run it in cloud CI, not while Android Studio is open — see the
//  gradle-conflicts-with-android-studio note.)

plugins {
    id("com.android.application")
}

android {
    namespace = "com.sovereign.powermenu"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.sovereign.powermenu"
        minSdk = 29          // runs inside SystemUI; keep broad
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false   // Xposed entry class must survive; keep it simple
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Xposed API is provided by the framework at runtime — compile against it,
    // never bundle it.
    compileOnly("de.robv.android.xposed:api:82")
}
