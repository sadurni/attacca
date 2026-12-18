import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// Attacca'em'up for the phone: the shooting game of the songs Attacca plays, on the phone itself.
// It reads what plays and each song's level from Attacca's media session; no network at all.
android {
    namespace = "com.sadurni.attacca.emup"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.sadurni.attacca.emup"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
    }

    // As the app: the release key from keystore.properties when there, else the debug key.
    val unsigned = project.findProperty("unsigned")?.toString() == "true"
    val debugSign = project.findProperty("debugSign")?.toString() == "true"
    val keystore = rootProject.file("keystore.properties").takeIf { it.isFile }?.let { file ->
        Properties().apply { file.inputStream().use(::load) }
    }
    signingConfigs {
        if (keystore != null) {
            create("release") {
                storeFile = rootProject.file(keystore.getProperty("storeFile"))
                storePassword = keystore.getProperty("storePassword")
                keyAlias = keystore.getProperty("keyAlias")
                keyPassword = keystore.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = if (unsigned) null else signingConfigs.getByName(if (keystore != null && !debugSign) "release" else "debug")
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

dependencies {
    implementation(libs.media3.session)
}
