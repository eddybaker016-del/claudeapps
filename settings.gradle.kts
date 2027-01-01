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
rootProject.name = "ClaudeApps"
include(":photos")
include(":dashcam")
include(":approw")
include(":roadtrace")
include(":tournee")
include(":safenotes")
include(":cleaner")
include(":news")
