plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.ely.gamepad"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.ely.gamepad"
        minSdk = 28 // first version where a phone can act as a Bluetooth gamepad
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
