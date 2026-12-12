plugins {
    id("polyphemus.android.library")
}

android {
    namespace = "com.polyphemus.link"
    defaultConfig {
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }
    sourceSets.getByName("test").resources.srcDir(rootProject.file("crates/polyphemus-link/testdata"))
}

// Only :app depends on :link, which reaches out only through ports.
// Crypto and record codecs live in Rust `polyphemus-link`; this module ships only a loopback session.
dependencies {
    implementation(project(":core:ble"))
    implementation(project(":core:model"))
    implementation(project(":core:common"))

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.timber)

    testImplementation(libs.junit)
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:${libs.versions.coroutines.get()}")
}
