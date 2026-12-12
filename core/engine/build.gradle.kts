import java.util.Properties

plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "org.leafoffice.core.engine"
    compileSdk = libs.versions.compileSdk.get().toInt()
    compileSdkMinor = libs.versions.compileSdkMinor.get().toInt()
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // UniFFI's generated Kotlin calls into the Rust library through JNA.
    implementation("net.java.dev.jna:jna:${libs.versions.jna.get()}@aar")
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}

// ---------------------------------------------------------------------------
// Rust core: build it for Android ABIs with cargo-ndk and generate Kotlin bindings with UniFFI.
// Both outputs are registered as generated sources, so AGP wires the task dependencies.
// ---------------------------------------------------------------------------

val rustDir = rootProject.layout.projectDirectory.dir("rust").asFile

val sdkDir: String = run {
    val props = Properties()
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(props::load)
    props.getProperty("sdk.dir") ?: System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
        ?: error("Android SDK not found: set sdk.dir in local.properties or ANDROID_HOME")
}
val ndkDir = File(sdkDir, "ndk/${libs.versions.ndk.get()}").absolutePath
val minSdkLevel = libs.versions.minSdk.get()

val hostLib = File(
    rustDir,
    "target/release/" + System.getProperty("os.name").lowercase().let { os ->
        when {
            os.contains("win") -> "leaf_core.dll"
            os.contains("mac") -> "libleaf_core.dylib"
            else -> "libleaf_core.so"
        }
    },
)

val cargoNdk = tasks.register<RustOutputTask>("cargoNdk") {
    group = "rust"
    description = "Builds the Rust core for arm64-v8a, armeabi-v7a and x86_64."
    workingDir = rustDir
    environment("ANDROID_NDK_HOME", ndkDir)
    commandLine("cargo", "ndk")
    argsBeforeOutput.set(listOf("-t", "arm64-v8a", "-t", "armeabi-v7a", "-t", "x86_64", "--platform", minSdkLevel))
    outputFlag.set("-o")
    argsAfterOutput.set(listOf("build", "--release", "-p", "leaf-core"))
    inputs.dir(File(rustDir, "crates"))
    inputs.file(File(rustDir, "Cargo.toml"))
}

val cargoBuildHost = tasks.register<Exec>("cargoBuildHost") {
    group = "rust"
    description = "Builds the Rust core for the host machine; used only to generate bindings."
    workingDir = rustDir
    commandLine("cargo", "build", "--release", "-p", "leaf-core")
    inputs.dir(File(rustDir, "crates"))
    inputs.file(File(rustDir, "Cargo.toml"))
    outputs.file(hostLib)
}

val uniffiBindings = tasks.register<RustOutputTask>("uniffiBindings") {
    group = "rust"
    description = "Generates Kotlin bindings for the Rust core."
    dependsOn(cargoBuildHost)
    workingDir = rustDir
    commandLine("cargo", "run", "--release", "-p", "uniffi-bindgen", "--")
    argsBeforeOutput.set(listOf("generate", "--library", hostLib.absolutePath, "--language", "kotlin", "--no-format"))
    outputFlag.set("--out-dir")
    argsAfterOutput.set(emptyList())
    inputs.file(hostLib)
    inputs.file(File(rustDir, "crates/leaf-core/uniffi.toml"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.kotlin?.addGeneratedSourceDirectory(uniffiBindings, RustOutputTask::outputDir)
        variant.sources.jniLibs?.addGeneratedSourceDirectory(cargoNdk, RustOutputTask::outputDir)
    }
}
