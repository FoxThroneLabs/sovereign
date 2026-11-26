// Stage 3 — Shizuku compatibility contract, vendored from RikkaApps/Shizuku-API
// (Apache-2.0, see LICENSE in this module) plus IContentProviderUtils from
// RikkaApps/Shizuku. Contains the AIDL surface, the client API, the provider
// contract, the abstract server core (server-shared), and the rish shell
// protocol classes. Sovereign's own server implementation lives in the app
// module (rikka.shizuku.server.Sovereign* classes).
plugins {
    alias(libs.plugins.android.library)
    id("dev.rikka.tools.refine")
}

android {
    namespace = "com.sovereign.shizukucompat"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        minSdk = 26
    }

    buildFeatures {
        aidl = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api("androidx.annotation:annotation:1.3.0")
    api("dev.rikka.hidden:compat:4.4.0")
    compileOnly("dev.rikka.hidden:stub:4.4.0")
    api("dev.rikka.tools.refine:runtime:4.4.0")
}
