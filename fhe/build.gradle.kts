plugins {
    id("t1dm.android.library")
}

android {
    namespace = "com.t1dm.fhe"
    // Needs the NDK at configuration time, unlike :core:native; OpenFHE is cross-built with this one.
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
        ndk { abiFilters += providers.gradleProperty("t1dm.abis").get().split(',') }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_static")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
}

dependencies {
    testImplementation(libs.junit)
}
