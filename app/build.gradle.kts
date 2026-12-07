// Leaf: the one app that holds all five parts (Core, Memory, Body, Mind, Knowledge).
// Signing is set up below and in the root build.gradle.kts (see SIGNING.md).
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.seedling.leaf"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.seedling.leaf"
        minSdk = 29
        targetSdk = 34
        // Every build gets a higher number, so each new leaf.apk installs as an update and keeps your data.
        versionCode = 100 + (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0)
        versionName = "0.3.0"
    }

    // Signed with the seed key when it is available (on GitHub, from the encrypted secrets).
    // Without it (for example a quick local build) the standard debug key is used.
    val seedStore = rootProject.extra["seedStoreFile"] as String?
    signingConfigs {
        if (seedStore != null) {
            create("seed") {
                storeFile = rootProject.file(seedStore)
                storePassword = rootProject.extra["seedStorePassword"] as String?
                keyAlias = rootProject.extra["seedKeyAlias"] as String?
                keyPassword = rootProject.extra["seedKeyPassword"] as String?
            }
        }
    }

    buildTypes {
        val signing = signingConfigs.findByName("seed") ?: signingConfigs.getByName("debug")
        getByName("debug") {
            signingConfig = signing
        }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signing
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":seedlib"))
    implementation(project(":core"))
    implementation(project(":memory"))
    implementation(project(":body"))
    implementation(project(":mind"))
    implementation(project(":knowledge"))
}
