plugins {
    id("com.android.application")
}

val tagVersionName = providers.environmentVariable("GITHUB_REF_NAME").orNull
    ?.removePrefix("v")
    ?.takeIf { Regex("""^\d{1,3}\.\d{1,3}\.\d{1,3}$""").matches(it) }
val tagVersionParts = tagVersionName?.split(".")?.mapNotNull(String::toIntOrNull)
    ?.takeIf { parts -> parts.size == 3 && parts.all { it in 0..999 } }
val tagVersionCode = tagVersionParts?.let { (major, minor, patch) ->
    (major.toLong() * 1_000_000L + minor * 1_000L + patch)
        .takeIf { it in 1L..2_100_000_000L }
}?.toInt()
val buildVersionName = providers.environmentVariable("ANDROID_VERSION_NAME").orNull
    ?: tagVersionName
    ?: "1.7.0"
val buildVersionCode = providers.environmentVariable("ANDROID_VERSION_CODE").orNull
    ?.toIntOrNull()
    ?: tagVersionCode
    ?: 3
require(buildVersionCode in 1..2_100_000_000) {
    "ANDROID_VERSION_CODE must be between 1 and 2,100,000,000"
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
        versionCode = buildVersionCode
        versionName = buildVersionName
    }
    buildFeatures {
        // The debug telemetry (ScanStats) reads BuildConfig.DEBUG; AGP 9 no longer generates it by default.
        buildConfig = true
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
