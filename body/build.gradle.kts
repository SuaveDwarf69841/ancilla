// Seed app: body. All five seed apps must share the same signing key (keystore/seed.keystore),
// because the seeds only talk to apps holding the signature-protected permission
// "com.ancilla.permission.SEED".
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

    signingConfigs {
        create("seed") {
            storeFile = rootProject.file("keystore/seed.keystore")
            storePassword = "ancilla-seed"
            keyAlias = "seed"
            keyPassword = "ancilla-seed"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("seed")
        }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("seed")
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
