plugins {
    alias(libs.plugins.android.library)
}

val ffmpegSource = layout.projectDirectory.dir("src/main/jni/ffmpeg").asFile
val packagedAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64")
val ffmpegLibrariesBuilt = packagedAbis.all { abi ->
    listOf("avutil", "swresample", "avcodec").all { name ->
        ffmpegSource.resolve("android-libs/$abi/lib$name.a").let { it.isFile && it.length() > 0L }
    }
}

android {
    namespace = "androidx.media3.decoder.ffmpeg"
    compileSdk = 36
    ndkVersion = "27.2.12479018"

    defaultConfig {
        minSdk = 26
        ndk { abiFilters += packagedAbis }
        consumerProguardFiles("consumer-rules.pro")
    }

    // Android Studio can sync before native setup; package builds are guarded in :app.
    if (ffmpegLibrariesBuilt) {
        externalNativeBuild {
            cmake {
                path = file("src/main/jni/CMakeLists.txt")
                version = "3.22.1"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(libs.media3.decoder)
    implementation(libs.media3.player)
    implementation(libs.androidx.annotation)
}
