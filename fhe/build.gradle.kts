plugins {
    id("polyphemus.android.library")
}

val abis = providers.gradleProperty("polyphemus.abis").get().split(',')
val openfhe: File = (
    providers.gradleProperty("polyphemus.openfhe.prefix").orNull
        ?: providers.environmentVariable("POLYPHEMUS_OPENFHE_PREFIX").orNull
    )?.let { rootProject.file(it) } ?: file("third_party/install")
val missing = abis.filterNot { File(openfhe, "$it/lib/OpenFHE/OpenFHEConfig.cmake").isFile }
val native = missing.isEmpty()
val stubAllowed = providers.gradleProperty("polyphemus.fhe.stub").orNull == "true"
if (!native) {
    logger.warn(
        "w: :fhe: OpenFHE missing under $openfhe for $missing; building WITHOUT encrypted analysis " +
            "(no libpolyphemus_fhe.so). Run scripts/build-openfhe-android.sh (docs/ANALYZE.md, Building).",
    )
    if (!stubAllowed) {
        val msg = ":fhe: OpenFHE missing under $openfhe for $missing. A release build needs the native library; " +
            "run scripts/build-openfhe-android.sh, or pass -Ppolyphemus.fhe.stub=true to build without encrypted analysis."
        tasks.matching { it.name == "preReleaseBuild" }.configureEach { doFirst { throw GradleException(msg) } }
    }
}

android {
    namespace = "com.polyphemus.fhe"
    // Needs the NDK at configuration time, unlike :core:native; OpenFHE is cross-built with this one.
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
        ndk { abiFilters += abis }
        if (native) {
            externalNativeBuild {
                cmake {
                    arguments += listOf("-DANDROID_STL=c++_static", "-DOPENFHE_ROOT=${openfhe.absolutePath}")
                }
            }
        }
    }

    if (native) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                version = "3.22.1"
            }
        }
    }
}

dependencies {
    testImplementation(libs.junit)
}
