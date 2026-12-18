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

rootProject.name = "Attacca"
include(":app")
// Attacca TV: shows what Attacca plays on a TV (a Wii), the only part with network access.
include(":tv")
// Attacca'em'up: the shooting game of the songs Attacca plays, on the phone (no network).
include(":emup")
// The analysis and list making shared with Attacca Desktop (../core).
includeBuild("../core")
