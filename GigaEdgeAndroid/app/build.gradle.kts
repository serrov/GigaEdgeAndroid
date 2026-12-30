plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Prebuilt Giga Edge SDK (built with COMPILE_SHARED_RUNTIME=ON).
// The Android project lives in <repo>/GigaEdgeAndroid; giga-edge-sdk is its sibling next to the repo.
// Override with -PgigaEdgeInstallDir=<path> when the SDK build tree is elsewhere.
val gigaEdgeInstall: File = run {
    val fromProperty = providers.gradleProperty("gigaEdgeInstallDir").orNull
    val defaultPath = rootProject.layout.projectDirectory
        .dir("../../giga-edge-sdk/build_android_arm64/install")
        .asFile
        .absolutePath
    File(fromProperty ?: defaultPath)
}

val stagedJniLibs = layout.buildDirectory.dir("gigaedge-jniLibs").get().asFile
val syncGigaEdgeRuntime = tasks.register("syncGigaEdgeRuntime") {
    val source = File(gigaEdgeInstall, "lib/libgiga_edge_runtime.so")
    val targetDir = File(stagedJniLibs, "arm64-v8a")
    inputs.file(source)
    outputs.dir(targetDir)
    doLast {
        require(source.isFile) {
            "libgiga_edge_runtime.so is missing: $source. Build giga-edge-sdk with COMPILE_SHARED_RUNTIME=ON first."
        }
        targetDir.mkdirs()
        source.copyTo(File(targetDir, "libgiga_edge_runtime.so"), overwrite = true)
    }
}

android {
    namespace = "com.gigaedge.android"
    compileSdk = 34
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "com.gigaedge.android"
        minSdk = 31
        targetSdk = 34
        versionCode = 7
        versionName = "0.6.1"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-Dgiga_edge_runtime_DIR=${File(gigaEdgeInstall, "lib/cmake/giga_edge_runtime").absolutePath}"
                )
                cppFlags += "-std=c++17"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    sourceSets.getByName("main") {
        jniLibs.srcDir(stagedJniLibs)
        // App-maintained model overrides (core/config.stage6.yaml, function_calling/model/config.local_dialogue.yaml).
        assets.srcDirs(file("src/main/assets"), rootProject.file("model-overrides"))
    }
}

tasks.named("preBuild").configure {
    dependsOn(syncGigaEdgeRuntime)
}

dependencies {
    // Этап 8: только Android framework (Activity/Service/Views) + JNI; без AndroidX, Compose и сети.
    // JVM unit tests (pure Kotlin logic): JUnit4 + org.json for local parsing tests.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
