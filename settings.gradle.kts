pluginManagement {
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/") // mirror Maven Central (hindari HTTP 429)
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/") // mirror Maven Central (hindari HTTP 429)
        mavenCentral()
    }
}

rootProject.name = "Cam2"
include(":app")
