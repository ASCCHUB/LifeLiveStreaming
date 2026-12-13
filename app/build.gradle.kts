import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.lifelive.streaming"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.lifelive.streaming"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }

    // Release signing. The key file and its password are never written in the code:
    //  - the key file is keystore/lifelive-release-v2.p12 (made once by the "Create signing key"
    //    GitHub action, see README),
    //  - the password comes from the SIGNING_PASSWORD environment variable (a GitHub secret on CI)
    //    or from signingPassword=... in your own ~/.gradle/gradle.properties when building locally.
    // Without both, the APK is signed with a throwaway debug key: fine for testing, but it can't
    // update an installed copy and is never published as a release.
    val releaseKeyFile = rootProject.file("keystore/lifelive-release-v2.p12")
    val signingPassword = System.getenv("SIGNING_PASSWORD")?.takeIf { it.isNotBlank() }
        ?: providers.gradleProperty("signingPassword").orNull?.takeIf { it.isNotBlank() }
    val hasReleaseKey = releaseKeyFile.exists() && signingPassword != null

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = releaseKeyFile
                storeType = "PKCS12"
                storePassword = signingPassword
                keyAlias = "lifelive"
                keyPassword = signingPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (hasReleaseKey) {
                signingConfigs.getByName("release")
            } else {
                logger.warn("No release signing key/password found: signing with the debug key (test build only).")
                signingConfigs.getByName("debug")
            }
        }
        debug {
            applicationIdSuffix = ".debug"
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

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE.md",
                "META-INF/NOTICE.md",
                "META-INF/INDEX.LIST",
            )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // AndroidX + Compose
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation(platform("androidx.compose:compose-bom:2025.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // WebRTC: low-latency wireless camera transport
    implementation("io.getstream:stream-webrtc-android:1.3.9")

    // RTMP / RTMPS client (Facebook Live output)
    implementation("com.github.pedroSG94.RootEncoder:library:2.8.2")

    // Local HTTPS signalling server + per-device TLS certificate
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    // Same BouncyCastle flavour/version that RootEncoder already ships (avoids duplicate classes)
    implementation("org.bouncycastle:bcprov-jdk15to18:1.84")
    implementation("org.bouncycastle:bcpkix-jdk15to18:1.84")

    // QR codes (show on director, scan on Android camera phones)
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
}
