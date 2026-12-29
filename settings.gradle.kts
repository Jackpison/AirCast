pluginManagement {
    repositories {
        google()
        // GitHub's machines share addresses that Maven Central turns away now and then. CI asks a copy of it first.
        providers.gradleProperty("mavenMirror").orNull?.let { maven(it) }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        providers.gradleProperty("mavenMirror").orNull?.let { maven(it) }
        mavenCentral()
    }
}
rootProject.name = "AirCast"
include(":core", ":desktop")
// The desktop app builds without the Android SDK: ./gradlew -PdesktopOnly :desktop:run
if (!providers.gradleProperty("desktopOnly").isPresent) include(":app")
