// Seed app: body. Signing is set up below and in the root build.gradle.kts (see SIGNING.md).
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.ancilla.body"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ancilla.body"
        minSdk = 29
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
    }

    // All five seeds must be signed with the same key: the seeds only talk to apps
    // holding the signature-protected permission "com.ancilla.permission.SEED".
    // Without the seed key (for example a quick local build) the standard debug key is used.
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
    implementation("androidx.health.connect:connect-client:1.1.0")
}
