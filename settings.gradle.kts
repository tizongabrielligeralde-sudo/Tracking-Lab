pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    // If any existing module or dependency adds a repo inside build.gradle.kts,
    // change FAIL_ON_PROJECT_REPOS to PREFER_PROJECT
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Tracking-Lab"
include(":app")
// Add any extra modules here if your existing settings.gradle.kts has them, e.g.:
// include(":vr-core")
