pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "AirCast"
include(":core", ":desktop")
// The desktop app builds without the Android SDK: ./gradlew -PdesktopOnly :desktop:run
if (!providers.gradleProperty("desktopOnly").isPresent) include(":app")
