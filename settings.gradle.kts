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

rootProject.name = "leaf-office"

include(":app")
include(":core:model")
include(":core:data")
include(":core:designsystem")
include(":core:engine")
include(":core:ai")
include(":core:pdf")
include(":feature:home")
include(":feature:workspace")
