pluginManagement {
  repositories {
    maven { url = uri("/home/hatch/workspace/android-toolchain/local-maven") }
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
  repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
  repositories {
    maven { url = uri("/home/hatch/workspace/android-toolchain/local-maven") }
    google()
    mavenCentral()
  }
}

rootProject.name = "Multi Agent"

include(":app")
