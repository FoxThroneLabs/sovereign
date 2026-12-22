// Sovereign Power-Menu Zygisk module — Gradle/AGP library build.
//
// This is the CORRECT way to link LSPlant: its prebuilt is consumed via prefab
// (it can't be hand-compiled with the plain NDK — it needs C++20 modules + a
// custom libc++ on LSPlant's side). ShadowHook supplies the inline-hook backend
// and the libart symbol resolver LSPlant's Init() needs.
//
// NOT wired into the root settings.gradle yet, so the app build is untouched.
// To build it (in cloud CI, not while Android Studio is open):
//     settings.gradle:  include(":module:powermenu-zygisk")
//     ./gradlew :module:powermenu-zygisk:assembleRelease
// Output: zygisk/<abi>.so inside the AAR; extract + ship in the module zip.

plugins {
    id("com.android.library")
}

android {
    namespace = "com.sovereign.powermenu"
    compileSdk = 36
    ndkVersion = "27.0.12077973"

    defaultConfig {
        minSdk = 29
        externalNativeBuild {
            cmake {
                arguments += "-DANDROID_STL=c++_static"
                cppFlags += "-std=c++20"
            }
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("CMakeLists.txt")
        }
    }

    buildFeatures {
        prefab = true   // consume LSPlant + ShadowHook prebuilts
    }

    buildTypes {
        release { isMinifyEnabled = false }
    }
}

dependencies {
    // Prebuilt LSPlant (standalone = no libc++_shared in our output) + ShadowHook.
    implementation("org.lsposed.lsplant:lsplant-standalone:6.1")
    implementation("io.github.vvb2060.ndk:shadowhook:1.1.0")
}
