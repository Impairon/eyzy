plugins {
    id("com.android.application")
}

android {
    namespace = "com.abo.avatarblackout"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }
    defaultConfig {
        applicationId = "com.abo.avatarblackout"
        minSdk = 24
        targetSdk = 36
        versionCode = 3
        versionName = "1.7.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    signingConfigs {
        create("release") {
            val storePath = providers.environmentVariable("ANDROID_KEYSTORE_PATH").orNull
            val storePass = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").orNull
            val keyName = providers.environmentVariable("ANDROID_KEY_ALIAS").orNull
            val keyPass = providers.environmentVariable("ANDROID_KEY_PASSWORD").orNull
            if (!storePath.isNullOrBlank() && !storePass.isNullOrBlank() &&
                !keyName.isNullOrBlank() && !keyPass.isNullOrBlank()
            ) {
                storeFile = file(storePath)
                storePassword = storePass
                keyAlias = keyName
                keyPassword = keyPass
            }
        }
    }
    buildTypes {
        getByName("release") {
            val signingValues = listOf(
                "ANDROID_KEYSTORE_PATH",
                "ANDROID_KEYSTORE_PASSWORD",
                "ANDROID_KEY_ALIAS",
                "ANDROID_KEY_PASSWORD"
            ).map { providers.environmentVariable(it).orNull }
            if (signingValues.all { !it.isNullOrBlank() }) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = false
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    implementation("androidx.biometric:biometric:1.4.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
