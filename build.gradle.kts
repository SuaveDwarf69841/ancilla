plugins {
    id("com.android.application") version "8.11.1" apply false
    id("com.android.library") version "8.11.1" apply false
    id("org.jetbrains.kotlin.android") version "2.4.21" apply false
}

// The seed signing key is never stored in this project (see SIGNING.md).
// On your computer it is read from keystore.properties, which git ignores.
// On GitHub it comes from the repository's encrypted secrets.
val signingProps = java.util.Properties().also { p ->
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { p.load(it) }
}
fun signingSetting(name: String, env: String): String? =
    (signingProps.getProperty(name) ?: System.getenv(env))?.takeIf { it.isNotBlank() }

extra["seedStoreFile"] = signingSetting("storeFile", "SEED_STORE_FILE")
extra["seedStorePassword"] = signingSetting("storePassword", "SEED_STORE_PASSWORD")
extra["seedKeyAlias"] = signingSetting("keyAlias", "SEED_KEY_ALIAS") ?: "seed"
extra["seedKeyPassword"] = signingSetting("keyPassword", "SEED_KEY_PASSWORD")
    ?: signingSetting("storePassword", "SEED_STORE_PASSWORD")
