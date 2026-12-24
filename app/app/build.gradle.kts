plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ktlint)
    alias(libs.plugins.detekt)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// The google-services plugin only activates when a real config file is
// present (the files are git-ignored); CI and fresh clones skip it.
val googleServicesJsonPresent =
    listOf("src/debug/google-services.json", "src/release/google-services.json")
        .map { layout.projectDirectory.file(it) }
        .any { providers.fileContents(it).asText.orNull != null }
if (googleServicesJsonPresent) {
    apply(plugin = "com.google.gms.google-services")
}

// Release signing reads ~/.trino/keystore.properties (outside the repo,
// one `key=value` pair per line) or the TRINO_* environment variables;
// without them the release build stays unsigned.
val keystorePropertiesFile = File(System.getProperty("user.home"), ".trino/keystore.properties")
val keystoreProperties =
    keystorePropertiesFile
        .takeIf { it.exists() }
        ?.readLines()
        .orEmpty()
        .mapNotNull { raw ->
            val line = raw.trim()
            val separator = line.indexOf('=')
            if (separator > 0 && !line.startsWith("#") && !line.startsWith("!")) {
                line.substring(0, separator).trim() to line.substring(separator + 1).trim()
            } else {
                null
            }
        }.toMap()

fun signingValue(
    propertyKey: String,
    envKey: String,
): String? = keystoreProperties[propertyKey] ?: System.getenv(envKey)

val releaseStoreFile = signingValue("storeFile", "TRINO_STORE_FILE")?.let { File(it) }
val releaseSigningReady =
    releaseStoreFile != null &&
        signingValue("storePassword", "TRINO_STORE_PASSWORD") != null &&
        signingValue("keyAlias", "TRINO_KEY_ALIAS") != null &&
        signingValue("keyPassword", "TRINO_KEY_PASSWORD") != null

detekt {
    buildUponDefaultConfig = true
    config.setFrom(files("$rootDir/detekt.yml"))
}

android {
    namespace = "io.github.PainterB33.trino"
    compileSdk {
        version =
            release(36) {
                minorApiLevel = 1
            }
    }

    defaultConfig {
        applicationId = "io.github.PainterB33.trino"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    lint {
        error += "MissingTranslation"
    }

    signingConfigs {
        if (releaseSigningReady) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = signingValue("storePassword", "TRINO_STORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "TRINO_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "TRINO_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".dev"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (releaseSigningReady) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    ksp {
        arg("room.schemaLocation", "$projectDir/schemas")
    }
}

// The release APK ships only the ABIs real devices use (arm64-v8a and
// armeabi-v7a): the four bundled libonnxruntime.so variants would push the
// APK past the 150 MB budget. x86/x86_64 stay in debug for emulators.
androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        val jniExcludes = variant.packaging.jniLibs.excludes
        jniExcludes.add("**/x86_64/**")
        jniExcludes.add("**/x86/**")
    }
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.onnxruntime.android)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    // No Firebase BoM: it forces firebase-auth 25.x which needs Kotlin 2.4;
    // auth is pinned in the catalog instead.
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
