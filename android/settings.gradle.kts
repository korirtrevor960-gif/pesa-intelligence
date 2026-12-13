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

rootProject.name = "PesaIntelligence"

include(":app")
include(":core:common")
include(":core:model")
include(":core:parser")
include(":core:ledger")
include(":core:analytics")
include(":core:webhook")
