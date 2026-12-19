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

rootProject.name = "Rova Player"
include(":app", ":domain", ":core:designsystem", ":feature:library", ":feature:player", ":feature:studio", ":ffmpeg-decoder")
