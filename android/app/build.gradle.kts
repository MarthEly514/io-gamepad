import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The release key stays out of the project. Without it, the release build comes out unsigned.
val signing = File(System.getProperty("user.home"), ".android/io-pad/signing.properties")

android {
    namespace = "dev.ely.gamepad"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.ely.gamepad"
        minSdk = 28 // first version where a phone can act as a Bluetooth gamepad
        targetSdk = 36
        versionCode = 3
        versionName = "1.2"
    }

    if (signing.exists()) {
        val secrets = Properties().apply { signing.inputStream().use(::load) }
        signingConfigs.create("release") {
            storeFile = signing.resolveSibling("release.p12")
            storePassword = secrets.getProperty("storePassword")
            keyAlias = secrets.getProperty("keyAlias")
            keyPassword = storePassword
        }
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("release")
    }
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
