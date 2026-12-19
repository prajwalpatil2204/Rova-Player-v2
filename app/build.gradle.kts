import org.gradle.api.GradleException
import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose)
}

val rustTargets = listOf(
    Triple("arm64-v8a", "aarch64-linux-android", "aarch64-linux-android"),
    Triple("armeabi-v7a", "armv7-linux-androideabi", "armv7a-linux-androideabi"),
    Triple("x86_64", "x86_64-linux-android", "x86_64-linux-android"),
)
val rustEngineDir = rootProject.layout.projectDirectory.dir("rust/audio-engine").asFile
val generatedRustJniLibs = layout.buildDirectory.dir("generated/rustJniLibs")
val nativeBridge = layout.projectDirectory.file("src/main/cpp/rova_audio_engine_jni.c").asFile
val requiredNdkVersion = "27.2.12479018"
val nativeLinkerFlags = listOf(
    "-shared", "-fPIC", "-O2", "-Wall", "-Wextra", "-Werror", "-Wl,-z,max-page-size=16384",
)
val configuredVersionCode = providers.gradleProperty("rovaVersionCode").orNull
val releaseVersionCode = configuredVersionCode?.toIntOrNull()
    ?: if (configuredVersionCode == null) 1 else throw GradleException("rovaVersionCode must be a positive integer.")
if (releaseVersionCode <= 0) throw GradleException("rovaVersionCode must be a positive integer.")
val releaseVersionName = providers.gradleProperty("rovaVersionName").orNull ?: "1.0.0"
if (releaseVersionName.isBlank()) throw GradleException("rovaVersionName must not be blank.")
val releaseStoreFile = providers.environmentVariable("ROVA_RELEASE_STORE_FILE").orNull
val releaseStorePassword = providers.environmentVariable("ROVA_RELEASE_STORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("ROVA_RELEASE_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("ROVA_RELEASE_KEY_PASSWORD").orNull
val releaseSigningValues = listOf(releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
val releaseSigningConfigured = releaseSigningValues.all { !it.isNullOrBlank() }
if (releaseSigningValues.any { !it.isNullOrBlank() } && !releaseSigningConfigured) {
    throw GradleException("Set all four ROVA_RELEASE_* signing variables, or leave all of them unset for an unsigned build.")
}

android {
    namespace = "com.ppdev.rovaplayerv2"
    compileSdk = 36
    ndkVersion = requiredNdkVersion

    defaultConfig {
        applicationId = "com.ppdev.rovaplayerv2"
        minSdk = 26
        targetSdk = 36
        versionCode = releaseVersionCode
        versionName = releaseVersionName
        ndk { abiFilters += rustTargets.map { it.first } }
    }

    signingConfigs {
        if (releaseSigningConfigured) {
            create("release") {
                storeFile = file(checkNotNull(releaseStoreFile))
                storePassword = checkNotNull(releaseStorePassword)
                keyAlias = checkNotNull(releaseKeyAlias)
                keyPassword = checkNotNull(releaseKeyPassword)
            }
        }
    }
    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            signingConfig = signingConfigs.getByName("debug")
        }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (releaseSigningConfigured) signingConfig = signingConfigs.getByName("release")
        }
    }

    sourceSets.getByName("main").jniLibs.srcDir(generatedRustJniLibs)
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { jvmToolchain(17) }

val buildRustAudioEngine by tasks.registering {
    group = "build"
    description = "Compiles the Rust PCM engine and packages its JNI bridge for Android."

    inputs.files(fileTree(rustEngineDir) {
        include("Cargo.toml", "Cargo.lock", "src/**/*.rs", "include/**/*.h")
    })
    inputs.file(nativeBridge)
    inputs.property("rustTargets", rustTargets.joinToString { it.second })
    inputs.property("requiredNdkVersion", requiredNdkVersion)
    inputs.property("nativeLinkerFlags", nativeLinkerFlags)
    outputs.dir(generatedRustJniLibs)

    doLast {
        val sdkDirectory = android.sdkDirectory
        val ndkOverride = System.getenv("ANDROID_NDK_HOME")
            ?: System.getenv("ANDROID_NDK_ROOT")
            ?: System.getenv("NDK_HOME")
        val candidates = listOfNotNull(ndkOverride?.let(::File), File(sdkDirectory, "ndk/$requiredNdkVersion")).distinct()
        fun ndkRevision(directory: File): String? = try {
            val properties = Properties()
            File(directory, "source.properties").inputStream().use { properties.load(it) }
            properties.getProperty("Pkg.Revision")
        } catch (_: Exception) {
            null
        }
        val ndkDirectory = candidates.firstOrNull { it.isDirectory && ndkRevision(it) == requiredNdkVersion }
            ?: throw GradleException(
                "Android NDK $requiredNdkVersion was not found in ${candidates.joinToString()}. " +
                    "Install the pinned version from Android Studio > SDK Manager > SDK Tools."
            )

        val os = System.getProperty("os.name").lowercase()
        val windows = os.contains("windows")
        val hostTags = when {
            windows -> listOf("windows-x86_64")
            os.contains("mac") || os.contains("darwin") -> listOf("darwin-arm64", "darwin-x86_64")
            os.contains("linux") -> listOf("linux-x86_64")
            else -> throw GradleException("Unsupported host OS for the Rust Android build: $os")
        }
        val prebuiltDir = File(ndkDirectory, "toolchains/llvm/prebuilt")
        val hostTag = hostTags.firstOrNull { File(prebuiltDir, it).isDirectory }
            ?: throw GradleException("The NDK has no LLVM toolchain for any of $hostTags under $prebuiltDir")
        val toolchainBin = File(prebuiltDir, "$hostTag/bin")
        val compilerSuffix = if (windows) ".cmd" else ""
        val apiLevel = 26
        val outputDirectory = generatedRustJniLibs.get().asFile
        outputDirectory.mkdirs()
        val cargo = System.getenv("CARGO")?.takeIf(String::isNotBlank) ?: "cargo"
        val cargoTargetDir = File(rustEngineDir, "target")

        fun runTool(command: List<String>, variables: Map<String, String>, description: String) {
            val process = try {
                ProcessBuilder(command)
                    .directory(rustEngineDir)
                    .redirectErrorStream(true)
                    .apply { environment().putAll(variables) }
                    .start()
            } catch (error: Exception) {
                throw GradleException(
                    "Could not start $description. Install Rust stable and add the Android Rust targets. " +
                        "See the README for setup details.", error
                )
            }
            val output = process.inputStream.bufferedReader().use { it.readText() }
            val exitCode = process.waitFor()
            if (output.isNotBlank()) logger.lifecycle(output.trimEnd())
            if (exitCode != 0) throw GradleException("$description failed (exit code $exitCode).\n$output")
        }

        for ((abi, target, clangPrefix) in rustTargets) {
            val clangName = "$clangPrefix$apiLevel-clang$compilerSuffix"
            val clang = File(toolchainBin, clangName)
            if (!clang.isFile) throw GradleException("Android NDK compiler was not found: $clang")

            val targetEnv = "CARGO_TARGET_${target.uppercase().replace('-', '_')}_LINKER"
            runTool(
                listOf(cargo, "build", "--manifest-path", File(rustEngineDir, "Cargo.toml").absolutePath,
                    "--locked", "--release", "--target", target),
                mapOf(targetEnv to clang.absolutePath, "CARGO_TARGET_DIR" to cargoTargetDir.absolutePath),
                "Rust audio engine build for $target (install with rustup target add $target)",
            )

            val staticLibrary = File(cargoTargetDir, "$target/release/librova_audio_engine.a")
            if (!staticLibrary.isFile) throw GradleException("Rust static library was not produced: $staticLibrary")
            val abiOutput = File(outputDirectory, abi).apply { mkdirs() }
            val sharedLibrary = File(abiOutput, "librova_audio_engine.so")
            val linkerCommand = if (windows) listOf("cmd", "/c", clang.absolutePath) else listOf(clang.absolutePath)
            runTool(
                linkerCommand + nativeLinkerFlags + listOf(
                    "-I", File(rustEngineDir, "include").absolutePath,
                    nativeBridge.absolutePath,
                    staticLibrary.absolutePath,
                    "-Wl,--exclude-libs,ALL", "-Wl,--build-id=sha1",
                    "-llog", "-landroid", "-ldl", "-lm",
                    "-o", sharedLibrary.absolutePath,
                ),
                emptyMap(),
                "JNI library link for Android ABI $abi",
            )
        }
    }
}

tasks.named("preBuild").configure { dependsOn(buildRustAudioEngine) }

val ffmpegSource = rootProject.layout.projectDirectory.dir("ffmpeg-decoder/src/main/jni/ffmpeg").asFile
val verifyFfmpegNative by tasks.registering {
    doLast {
        val missing = rustTargets.map { it.first }.flatMap { abi ->
            listOf("avutil", "swresample", "avcodec").mapNotNull { name ->
                File(ffmpegSource, "android-libs/$abi/lib$name.a").takeUnless { it.isFile && it.length() > 0L }
            }
        }
        if (missing.isNotEmpty()) {
            throw GradleException(
                "FFmpeg native libraries are missing. Run `bash scripts/setup-ffmpeg.sh` before packaging. " +
                    "Missing: ${missing.joinToString()}"
            )
        }
    }
}
// Verify packaged APK/AAB variants only. Resource-packaging tasks also run for unit tests and lint;
// making those depend on built FFmpeg archives unnecessarily blocks host-side validation.
tasks.matching { it.name in setOf("packageDebug", "packageRelease", "bundleDebug", "bundleRelease") }
    .configureEach { dependsOn(verifyFfmpegNative) }

dependencies {
    implementation(project(":domain"))
    implementation(project(":core:designsystem"))
    implementation(project(":feature:library"))
    implementation(project(":feature:player"))
    implementation(project(":feature:studio"))
    implementation(project(":ffmpeg-decoder"))
    implementation(libs.core)
    implementation(libs.activity)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.lifecycle.compose)
    implementation(libs.coroutines.android)
    implementation(libs.media3.player)
    implementation(libs.media3.session)
    implementation(libs.palette)
    debugImplementation(libs.compose.preview)
    debugImplementation(libs.compose.tooling)
    testImplementation(libs.junit)
    testImplementation(libs.json)
}
