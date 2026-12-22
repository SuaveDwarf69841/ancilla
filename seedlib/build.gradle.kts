// The shared seed library: message bus, genome, skills, governance protocol,
// background ticking and the basic screen every seed uses.
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.ancilla.seed"
    compileSdk = 36

    defaultConfig {
        minSdk = 29
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    api("androidx.core:core-ktx:1.13.1")
    api("androidx.activity:activity-ktx:1.9.3")
    api("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    api("androidx.work:work-runtime-ktx:2.9.1")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    // On-phone AI engine (LiteRT-LM): Gemma 4 for thinking, EmbeddingGemma for meaning.
    api("com.google.ai.edge.litertlm:litertlm-android:0.20.1")
    // Encrypted databases (SQLCipher): everything Leaf stores is scrambled on disk.
    api("net.zetetic:sqlcipher-android:4.21.0")
    api("androidx.sqlite:sqlite:2.7.0")
    testImplementation("junit:junit:4.13.2")
}
