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

rootProject.name = "SonoLink-Kiroween"

include(
    ":sonolink-core",
    ":sonolink-android",
    ":check-engine",
    ":check-games",
    ":sonoclip",
)
