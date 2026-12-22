pluginManagement {
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/") // Google's copy of Maven Central, which doesn't turn away busy build machines
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/") // Google's copy of Maven Central, which doesn't turn away busy build machines
        mavenCentral()
    }
}

rootProject.name = "Leaf"

include(":app", ":seedlib", ":core", ":memory", ":body", ":mind", ":knowledge")
