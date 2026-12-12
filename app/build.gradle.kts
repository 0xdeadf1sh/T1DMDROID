import java.util.Properties

plugins {
    id("polyphemus.android.application")
    id("polyphemus.android.compose")
}

// keystore.properties is gitignored; without it release signs with the debug key.
val keystorePropsFile = rootProject.file("keystore.properties")
val hasKeystore = keystorePropsFile.exists()
val keystoreProps = Properties().apply {
    if (hasKeystore) keystorePropsFile.inputStream().use { load(it) }
}

// Short git SHA for the About panel.
val gitSha: String = runCatching {
    val p = ProcessBuilder("git", "rev-parse", "--short", "HEAD")
        .directory(rootProject.projectDir).redirectErrorStream(true).start()
    p.inputStream.bufferedReader().readText().trim().ifBlank { "unknown" }
}.getOrDefault("unknown")

android {
    namespace = "com.polyphemus.app"

    defaultConfig {
        applicationId = "com.t1dm.app.main"
        versionCode = 389
        versionName = "0.99.129"

        ndk {
            abiFilters += providers.gradleProperty("polyphemus.abis").get().split(',')
        }

        buildConfigField("String", "GIT_SHA", "\"$gitSha\"")
        buildConfigField("String", "EXECUTORCH_VERSION", "\"1.3.1\"")
    }

    buildFeatures {
        buildConfig = true
    }

    flavorDimensions += "distribution"
    productFlavors {
        // Personal: the daily build.
        create("personal") {
            dimension = "distribution"
        }
        // Public: installs under a .pub id; biohacker fail-open compiled out (BiohackerFlavor).
        create("public") {
            dimension = "distribution"
            applicationIdSuffix = ".pub"
        }
    }

    signingConfigs {
        if (hasKeystore) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = if (hasKeystore) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }
}

// x86_64 runs only on emulators; its MediaPipe library is 13 MB. The face scan fails closed there.
androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        variant.packaging.jniLibs.excludes.add("lib/x86_64/libmediapipe_tasks_jni.so")
    }
}

dependencies {
    implementation(project(":core:ble"))
    implementation(project(":core:common"))
    implementation(project(":core:model"))
    implementation(project(":core:native"))
    implementation(project(":core:design"))
    implementation(project(":core:i18n"))

    implementation(project(":data"))
    // :data exposes Room via `implementation`; the composition root names AppDatabase itself.
    implementation(libs.androidx.room.runtime)
    implementation(project(":cgm"))
    implementation(project(":sensors"))
    implementation(project(":inference"))
    implementation(project(":calc"))
    implementation(project(":alerts"))
    implementation(project(":sync"))
    implementation(project(":link"))
    implementation(project(":analyze"))

    implementation(project(":feature:dashboard"))
    implementation(project(":feature:stats"))
    implementation(project(":feature:models"))
    implementation(project(":feature:meals"))
    implementation(project(":feature:insulin"))
    implementation(project(":feature:exercise"))
    implementation(project(":feature:security"))
    implementation(project(":feature:cgm"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:logs"))
    implementation(project(":feature:game"))
    implementation(project(":feature:backup"))
    implementation(project(":feature:twin"))
    implementation(project(":feature:health"))
    implementation(project(":feature:analyze"))
    // Not for drawing: :feature:dashboard exposes PredictedClock only via `implementation`.
    implementation(project(":ui:graph"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.biometric)
    implementation(libs.kotlinx.coroutines.android)
    // JsonElement only, no codegen: the backup envelope parses with the same implementation on
    // device and on the host JVM, which `org.json` and its test stand-in do not.
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.timber)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.bundles.compose)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.core)
}
