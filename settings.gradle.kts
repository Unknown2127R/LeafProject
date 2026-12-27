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
        // libadb-android (el ADB de AppManager) se publica solo en JitPack.
        // Se limita a su grupo para que ninguna otra dependencia salga de ahí.
        maven("https://jitpack.io") {
            content {
                includeGroupByRegex("com\\.github\\.MuntashirAkon.*")
            }
        }
    }
}
rootProject.name = "LeafInstaller"
include(":app")
