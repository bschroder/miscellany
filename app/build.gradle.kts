import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "app.marginalia"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.marginalia"
        minSdk = 26
        targetSdk = 35
        versionCode = 10
        versionName = "0.7.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Personal sideloaded app: sign release builds with the local debug key.
            signingConfig = signingConfigs.getByName("debug")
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
    }
    packaging {
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*")
        }
    }
}

// Optional: copy every debug build to a folder the phone can install from (a synced Google Drive or
// Dropbox folder, say) as Miscellany-<version>.apk. Set apk.copyDir=<folder> in local.properties, or pass
// -PapkCopyDir=<folder>. Without either, nothing is copied.
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}
val apkCopyDir: String? = providers.gradleProperty("apkCopyDir").orNull ?: localProps.getProperty("apk.copyDir")
val apkVersion: String = android.defaultConfig.versionName ?: "dev"
val copyApk by tasks.registering {
    val apk = layout.buildDirectory.file("outputs/apk/debug/app-debug.apk")
    onlyIf { apkCopyDir != null }
    doLast {
        val dest = File(apkCopyDir!!)
        if (!dest.isDirectory) {
            logger.warn("APK copy folder $dest not found: the APK was not copied.")
            return@doLast
        }
        val target = File(dest, "Miscellany-$apkVersion.apk")
        apk.get().asFile.copyTo(target, overwrite = true)
        logger.lifecycle("APK copied to $target")
    }
}
tasks.matching { it.name == "assembleDebug" }.configureEach { finalizedBy(copyApk) }

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.navigation:navigation-compose:2.8.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("androidx.documentfile:documentfile:1.0.1")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jsoup:jsoup:1.17.2")
    // Preview pictures in article lists (cached on disk, so they show offline).
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("net.dankito.readability4j:readability4j:1.0.8")
    // Text from PDF files.
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    testImplementation("junit:junit:4.13.2")
}
