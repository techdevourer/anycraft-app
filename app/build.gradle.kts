import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// The Release workflow passes its own appVersion. Everything else uses the one in gradle.properties.
val appVersion = providers.gradleProperty("appVersion").get()
val repository = System.getenv("GITHUB_REPOSITORY") ?: "techdevourer/anycraft-app"
val signingKey = System.getenv("SIGNING_KEY_FILE")

/** Android compares this number: 2.1 becomes 20100 and 2.1.3 becomes 20103. */
fun versionNumber(version: String): Int {
    val parts = version.split(".").map(String::toInt) + 0
    return parts[0] * 10_000 + parts[1] * 100 + parts[2]
}

android {
    namespace = "com.techdevourer.anycraft"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.techdevourer.anycraft"
        minSdk = 26
        targetSdk = 36
        versionCode = versionNumber(appVersion)
        versionName = appVersion
        buildConfigField("String", "UPDATE_URL", "\"https://github.com/$repository/releases/latest/download/version.json\"")
        buildConfigField("String", "MAP_TILES", "\"${providers.gradleProperty("mapTiles").get()}\"")
        buildConfigField("String", "MAP_CREDIT", "\"${providers.gradleProperty("mapCredit").get()}\"")
    }

    signingConfigs {
        // Releases are signed with the private key from the GitHub secrets, which is never in this project.
        if (signingKey != null) create("release") {
            storeFile = file(signingKey)
            storeType = "pkcs12"
            storePassword = System.getenv("SIGNING_PASSWORD")
            keyAlias = "anycraft"
            keyPassword = System.getenv("SIGNING_PASSWORD")
        }
        // Test builds use this public key, so that one test build installs over another.
        getByName("debug") {
            storeFile = rootProject.file("keys/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        // "AnyCraft Test" is a separate app: it can be installed next to the released one.
        debug { applicationIdSuffix = ".test" }
        release { signingConfig = signingConfigs.findByName("release") }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    testImplementation(libs.junit)
    testImplementation(libs.json)
}
