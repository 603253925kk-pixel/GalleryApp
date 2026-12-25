import org.gradle.api.services.BuildService
import java.util.Base64
import org.gradle.api.services.BuildServiceParameters
import org.gradle.build.event.BuildEventsListenerRegistry
import org.gradle.kotlin.dsl.support.serviceOf
import org.gradle.tooling.events.FinishEvent
import org.gradle.tooling.events.OperationCompletionListener
import org.gradle.tooling.Failure
import org.gradle.tooling.events.task.TaskFailureResult
import org.gradle.tooling.events.task.TaskFinishEvent

plugins {
    id("com.android.application")
    // Kotlin support is built into AGP 9; only the Compose compiler plugin is applied.
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.cjy.gallery"
    // Material3 1.5.0 (BOM 2026.12.00) requires compileSdk 37.1+ (Compose 1.13.1 AAR metadata).
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.cjy.gallery"
        minSdk = 29
        targetSdk = 37
        // versionCode strictly increases with every CI build so new APKs
        // always install as upgrades over the previous build.
        val ciRun = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0
        versionCode = 1000 + ciRun
        versionName = "1.0.$ciRun"
    }

    // Stable signing for test builds: one persistent keystore (committed as
    // base64 text in app/keystore.b64, decoded here at configuration time)
    // signs every build, so upgrades install in place instead of forcing
    // an uninstall. This is a debug-grade key with the conventional
    // "android" password; the formal release key stays private/offline.
    signingConfigs {
        create("stable") {
            val ksFile = layout.buildDirectory.file("stable-debug.keystore").get().asFile
            if (!ksFile.exists()) {
                ksFile.parentFile.mkdirs()
                ksFile.writeBytes(
                    Base64.getMimeDecoder()
                        .decode(file("keystore.b64").readText())
                )
            }
            storeFile = ksFile
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("stable")
        }
        release {
            signingConfig = signingConfigs.getByName("stable")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            useLegacyPackaging = false
        }
    }

    // Native whisper.cpp (16 KB aligned via CMake link options)
    ndkVersion = "27.0.12077973"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    defaultConfig {
        externalNativeBuild {
            cmake {
                arguments += "-DWHISPER_DIR=${layout.buildDirectory.get().asFile.absolutePath}/whisper-src/whisper.cpp-1.9.6"
                arguments += "-DNCNN_DIR=${layout.buildDirectory.get().asFile.absolutePath}/ncnn-src/ncnn-20261020-android-vulkan"
                cppFlags += "-O3"
            }
        }
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    // Latest stable Compose BOM (2026.12.00) -> Material3 1.5.0 (Material 3 Expressive)
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.foundation:foundation")

    // Foldable dual interaction systems: WindowSizeClass breakpoints +
    // Jetpack WindowManager folding-feature posture (tabletop / book).
    implementation("androidx.compose.material3:material3-window-size-class")
    implementation("androidx.window:window:1.3.0")

    // Media3 ExoPlayer (+ HLS for m3u8, DASH, RTSP)
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.5.1")
    implementation("androidx.media3:media3-exoplayer-rtsp:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-common:1.5.1")
    implementation("androidx.media3:media3-datasource:1.5.1")
    implementation("androidx.media3:media3-transformer:1.5.1")
    implementation("androidx.media3:media3-effect:1.5.1")

    // EXIF details, biometric lock for hidden album, ML Kit OCR (Chinese+Latin)
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
    // ML Kit scene labels (smart search) + face detection (share mosaic)
    implementation("com.google.mlkit:image-labeling:17.0.9")
    implementation("com.google.mlkit:face-detection:16.1.7")
    // TFLite runtime for the on-device FaceNet embedding model
    // (people grouping). tensorflow-lite 2.16.1 ships a 4 KB-aligned
    // arm64 lib (verify16k ok=false, breaks on 16 KB-page devices);
    // LiteRT is its successor, keeps the org.tensorflow.lite API and
    // ships 16 KB-aligned libs.
    implementation("com.google.ai.edge.litert:litert:2.5.0")

    // SAF document access
    implementation("androidx.documentfile:documentfile:1.0.1")

    // ML Kit on-device translate + language ID (offline after model download)
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("com.google.mlkit:language-id:17.0.6")

    // tar.bz2 extraction for SenseVoice model package
    implementation("org.apache.commons:commons-compress:1.27.1")

    // Background model downloads (foreground worker + notification)
    implementation("androidx.work:work-runtime-ktx:2.10.0")

    // Coil image loading
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-video:2.7.0")
    implementation("io.coil-kt:coil-svg:2.7.0")
    // Shizuku: privileged shell for disabling Samsung Gallery (optional,
    // user-activated; app works fully without it).
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    // Cloud: HTTP + encrypted token storage + Google authorization
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    // 21.5.0: AuthorizationClient.revokeAccess/clearToken (21.4.0) and
    // AuthorizationRequest.Prompt.SELECT_ACCOUNT (21.5.0) for account switching.
    implementation("com.google.android.gms:play-services-auth:21.5.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
}

// ---- Native dependency downloads (whisper.cpp source + sherpa-onnx .so) ----
val whisperSrcDir = layout.buildDirectory.dir("whisper-src")
val jniLibsDir = layout.projectDirectory.dir("src/main/jniLibs")

val downloadWhisper by tasks.registering(Exec::class) {
    val out = whisperSrcDir.get().asFile
    outputs.dir(out)
    doFirst { out.mkdirs() }
    commandLine(
        "bash", "-c",
        "cd ${out.absolutePath} && " +
            "if [ ! -d whisper.cpp-1.9.6 ]; then " +
            "curl -sL -o whisper.tar.gz https://github.com/ggml-org/whisper.cpp/archive/refs/tags/v1.9.6.tar.gz && " +
            "tar xzf whisper.tar.gz; fi"
    )
}

val downloadSherpa by tasks.registering(Exec::class) {
    val out = jniLibsDir.asFile
    outputs.dir(out)
    doFirst { out.mkdirs() }
    commandLine(
        "bash", "-c",
        "if [ ! -f ${out.absolutePath}/arm64-v8a/libsherpa-onnx-jni.so ]; then " +
            "curl -sL -o /tmp/sherpa.tar.bz2 https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-v2.0.4-android.tar.bz2 && " +
            "tar xjf /tmp/sherpa.tar.bz2 -C ${out.absolutePath} --strip-components=1; fi"
    )
}

// libmpv fallback engine: stage prebuilt arm64 libs from the official
// mpv-android release APK (NDK r30 build, 16 KB aligned) plus public
// headers from the mpv repo. libplayer.so is mpv-android's own JNI and
// is excluded; our mpv_jni.c binds the libmpv C API directly.
val downloadMpv by tasks.registering(Exec::class) {
    val jniOut = jniLibsDir.asFile
    val includeOut = layout.projectDirectory.dir("src/main/cpp/include/mpv").asFile
    outputs.dir(jniOut)
    outputs.dir(includeOut)
    doFirst {
        jniOut.mkdirs()
        includeOut.mkdirs()
    }
    commandLine(
        "bash", "-c",
        "set -e; " +
            "if [ ! -f ${jniOut.absolutePath}/arm64-v8a/libmpv.so ]; then " +
            "curl -sL -o /tmp/mpv-android.apk " +
            "https://github.com/mpv-android/mpv-android/releases/download/2026-09-17/app-default-arm64-v8a-release.apk && " +
            "mkdir -p ${jniOut.absolutePath}/arm64-v8a && " +
            "cd /tmp && rm -rf mpv-extract && mkdir mpv-extract && cd mpv-extract && " +
            "unzip -oq /tmp/mpv-android.apk 'lib/arm64-v8a/*.so' && " +
            "cp lib/arm64-v8a/*.so ${jniOut.absolutePath}/arm64-v8a/ && " +
            "rm -f ${jniOut.absolutePath}/arm64-v8a/libplayer.so; fi; " +
            "for h in client.h render.h render_gl.h stream_cb.h; do " +
            "if [ ! -f ${includeOut.absolutePath}/\$h ]; then " +
            "curl -fsSL -o ${includeOut.absolutePath}/\$h " +
            "https://raw.githubusercontent.com/mpv-player/mpv/master/include/mpv/\$h; fi; done; " +
            "test -f ${jniOut.absolutePath}/arm64-v8a/libmpv.so && " +
            "grep -q mpv_create ${includeOut.absolutePath}/client.h"
    )
}

// ncnn (Vulkan) static libs for Real-ESRGAN SR + RIFE interpolation.
// Linked into our own libgalleryenhance.so, so the 16 KB link options
// in CMakeLists.txt govern alignment; verify16k below reports it.
val ncnnSrcDir = layout.buildDirectory.dir("ncnn-src")
val downloadNcnn by tasks.registering(Exec::class) {
    val out = ncnnSrcDir.get().asFile
    outputs.dir(out)
    doFirst { out.mkdirs() }
    commandLine(
        "bash", "-c",
        "cd ${out.absolutePath} && " +
            "if [ ! -f ncnn-20261020-android-vulkan/arm64-v8a/lib/libncnn.a ]; then " +
            "curl -sL -o ncnn.zip https://github.com/Tencent/ncnn/releases/download/20261020/ncnn-20261020-android-vulkan.zip && " +
            "unzip -oq ncnn.zip; fi; " +
            "test -f ncnn-20261020-android-vulkan/arm64-v8a/lib/libncnn.a"
    )
}

tasks.named("preBuild") {
    dependsOn(downloadWhisper, downloadSherpa, downloadMpv, downloadNcnn)
}
tasks.matching { it.name.startsWith("configureCMake") }.configureEach {
    dependsOn(downloadWhisper, downloadMpv, downloadNcnn)
}
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("NativeLibs") }
    .configureEach { dependsOn(downloadSherpa, downloadMpv) }

// Verify 16 KB alignment of all native libs; report via CI annotations.
val verify16k by tasks.registering {
    dependsOn("mergeDebugNativeLibs")
    doLast {
        val merged = layout.buildDirectory.dir(
            "intermediates/merged_native_libs/debug/out/lib"
        ).get().asFile
        if (merged.exists()) {
            merged.walkTopDown().filter { it.extension == "so" }.forEach { so ->
                val proc = ProcessBuilder("readelf", "-lW", so.absolutePath)
                    .redirectErrorStream(true).start()
                val out = proc.inputStream.bufferedReader().readText()
                proc.waitFor()
                val aligns = out.lines().filter { it.trimStart().startsWith("LOAD") }
                    .mapNotNull { it.trim().split(Regex("\\s+")).lastOrNull() }
                val ok = aligns.all { it == "0x4000" || it == "0x10000" }
                println(
                    "::notice::16KB-CHECK ${so.parentFile.name}/${so.name} " +
                        "aligns=${aligns.distinct()} ok=$ok"
                )
            }
        }
    }
}
tasks.matching { it.name == "assembleDebug" }.configureEach { dependsOn(verify16k) }

// ---- CI failure reporter: print concise causes at end of build (issue #1 log tail) ----
abstract class FailureReporter :
    BuildService<BuildServiceParameters.None>,
    OperationCompletionListener,
    AutoCloseable {

    private val failures = mutableListOf<String>()

    override fun onFinish(event: FinishEvent) {
        if (event is TaskFinishEvent && event.result is TaskFailureResult) {
            val path = event.descriptor.taskPath
            (event.result as TaskFailureResult).failures.forEach { f ->
                failures += "TASK $path: " + describe(f)
            }
        }
    }

    private fun describe(f: Failure): String {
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
gradle.serviceOf<BuildEventsListenerRegistry>().onTaskCompletion(failureReporter)
