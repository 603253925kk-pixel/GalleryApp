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

// Surface build failures as GitHub Actions annotations (CI log access is limited)
gradle.buildFinished { result ->
    println("::notice::BUILD-FINISHED failure=${result.failure != null}")
    result.failure?.let { f ->
        var e: Throwable? = f
        var depth = 0
        while (e != null && depth < 8) {
            println(
                "::error::BUILDFAIL[$depth]: " +
                    (e.message ?: e.toString()).replace("\n", " | ").take(1400)
            )
            e = e.cause
            depth++
        }
    }
}
