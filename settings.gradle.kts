import org.gradle.kotlin.dsl.support.serviceOf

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

// --- CI diagnostics (the workflow posts only the last 200 log lines to issue #1) ---
// gradle.buildFinished was removed in Gradle 9; use a BuildService listener instead.
// Suppress stack traces so the failure summary stays inside the posted log tail.
gradle.startParameter.showStacktrace =
    org.gradle.api.logging.configuration.ShowStacktrace.NONE

abstract class FailureReporter :
    org.gradle.api.services.BuildService<org.gradle.api.services.BuildServiceParameters.None>,
    org.gradle.tooling.events.OperationCompletionListener,
    AutoCloseable {

    private val failures = mutableListOf<String>()

    override fun onFinish(event: org.gradle.tooling.events.FinishEvent) {
        if (event is org.gradle.tooling.events.task.TaskFinishEvent &&
            event.result is org.gradle.tooling.events.task.TaskFailureResult
        ) {
            val path = event.descriptor.taskPath
            (event.result as org.gradle.tooling.events.task.TaskFailureResult)
                .failures.forEach { f -> failures += "TASK $path: " + describe(f) }
        }
    }

    private fun describe(f: org.gradle.tooling.events.failure.Failure): String {
        val sb = StringBuilder()
        sb.append(f.message ?: f.description ?: f.toString())
        var causes = f.causes
        var depth = 0
        while (causes.isNotEmpty() && depth < 4) {
            val c = causes.first()
            sb.append(" <-CAUSED-BY- ").append(c.message ?: c.description ?: c.toString())
            causes = c.causes
            depth++
        }
        return sb.toString().replace("\n", " | ").take(1600)
    }

    override fun close() {
        if (failures.isNotEmpty()) {
            println("::error::FAILURE-REPORT-BEGIN")
            failures.forEach { println("::error::$it") }
            println("::error::FAILURE-REPORT-END")
        } else {
            println("::notice::FAILURE-REPORT no task failures recorded")
        }
    }
}

val failureReporter = gradle.sharedServices.registerIfAbsent(
    "failureReporter", FailureReporter::class
) {}
gradle.serviceOf<org.gradle.build.event.BuildEventsListenerRegistry>()
    .onTaskCompletion(failureReporter)
