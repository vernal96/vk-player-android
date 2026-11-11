pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
        maven("https://nexus-external.vkteam.ru/repository/maven/")
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://nexus-external.vkteam.ru/repository/maven/")
    }
}
rootProject.name = "VkPlayerAndroid"
include(":app")
