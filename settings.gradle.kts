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
rootProject.name = "GalleryApp"
include(":app")

println("::notice::SETTINGS-EVAL-OK gradle=${gradle.gradleVersion} java=${System.getProperty("java.version")} androidHome=${System.getenv("ANDROID_HOME")} sdkRoot=${System.getenv("ANDROID_SDK_ROOT")}")

// NOTE: gradle.buildFinished was removed in Gradle 9; do not re-add it here.
// Failure details surface via the workflow's build.log tail posted to issue #1.
