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

// CI posts only the last 200 log lines to issue #1; keep stack traces off so the
// failure summary stays visible. (gradle.buildFinished was removed in Gradle 9.)
gradle.startParameter.showStacktrace =
    org.gradle.api.logging.configuration.ShowStacktrace.INTERNAL_EXCEPTIONS
