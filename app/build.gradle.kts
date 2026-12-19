import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "org.leafoffice.app"
    compileSdk = libs.versions.compileSdk.get().toInt()
    compileSdkMinor = libs.versions.compileSdkMinor.get().toInt()

    defaultConfig {
        applicationId = "org.leafoffice.app"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 10
        versionName = "1.0.0"
    }

    // Release signing comes from a properties file outside the repository, named by the
    // LEAF_SIGNING_PROPERTIES environment variable (storeFile, storePassword, keyAlias, keyPassword).
    // Without it the release build is left unsigned. See docs/RELEASING.md.
    val signingProps = System.getenv("LEAF_SIGNING_PROPERTIES")
        ?.let(::file)
        ?.takeIf { it.isFile }
        ?.let { f -> Properties().apply { f.inputStream().use(::load) } }
    signingConfigs {
        if (signingProps != null) {
            create("upload") {
                storeFile = file(signingProps.getProperty("storeFile"))
                storePassword = signingProps.getProperty("storePassword")
                keyAlias = signingProps.getProperty("keyAlias")
                keyPassword = signingProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            signingProps?.let { signingConfig = signingConfigs.getByName("upload") }
            // Symbols for the Rust core, so Play Console can show readable native stack traces.
            ndk { debugSymbolLevel = "FULL" }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    // Where the build is distributed. "play" may use Google Play libraries (AI pack delivery);
    // "foss" (F-Droid, GitHub Releases) must not. Neither may request the INTERNET permission:
    // the verify<Variant>NoInternetPermission tasks below fail the build if one does.
    flavorDimensions += "store"
    productFlavors {
        create("play") {
            dimension = "store"
            buildConfigField("boolean", "IN_APP_MODEL_DOWNLOAD", "true")
        }
        create("foss") {
            dimension = "store"
            buildConfigField("boolean", "IN_APP_MODEL_DOWNLOAD", "false")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

androidComponents {
    onVariants { variant ->
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val verify = tasks.register<VerifyNoInternetPermissionTask>("verify${name}NoInternetPermission") {
            mergedManifest.set(variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST))
        }
        tasks.named("check") { dependsOn(verify) }
    }
}

dependencies {
    implementation(project(":core:designsystem"))
    implementation(project(":core:data"))
    implementation(project(":core:ai"))
    implementation(project(":feature:home"))
    implementation(project(":feature:workspace"))
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.profileinstaller)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
}
