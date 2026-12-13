// Plain imports: in Gradle Kotlin DSL the identifier "java" resolves to the
// java extension, so "java.io.File" style qualified names do not work.
import java.io.File
import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.chargeseparation"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.chargeseparation"
        minSdk = 29
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    signingConfigs {
        create("release") {
            // CI signs the release APK through environment variables:
            //   KEYSTORE_PATH       - path to an already decoded keystore file, or
            //   KEYSTORE_BASE64     - base64 of the keystore (decoded here as fallback)
            //   KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD
            // Without any keystore info the release build is left unsigned.
            val keystorePath = System.getenv("KEYSTORE_PATH")
            val keystoreBase64 = System.getenv("KEYSTORE_BASE64")
            val resolvedStoreFile: File? =
                if (!keystorePath.isNullOrBlank()) {
                    project.file(keystorePath.orEmpty())
                } else if (!keystoreBase64.isNullOrBlank()) {
                    val decoded = File(
                        project.layout.buildDirectory.get().asFile,
                        "keystore/release.keystore"
                    )
                    decoded.parentFile.mkdirs()
                    decoded.writeBytes(
                        Base64.getDecoder()
                            .decode(keystoreBase64.filterNot { it.isWhitespace() })
                    )
                    decoded
                } else {
                    null
                }
            if (resolvedStoreFile != null && resolvedStoreFile.exists()) {
                storeFile = resolvedStoreFile
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Sign when a keystore is available (CI); otherwise build unsigned.
            signingConfig = signingConfigs.getByName("release").takeIf { it.storeFile != null }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    // Compose (BOM pins all Compose library versions)
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // AndroidX core / activity / lifecycle
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")

    // DataStore for settings, selected apps and bubble positions
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // Root shell (Magisk / APatch)
    implementation("com.github.topjohnwu.libsu:core:6.0.0")
}
