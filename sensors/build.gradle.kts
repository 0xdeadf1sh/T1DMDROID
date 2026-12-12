plugins {
    id("polyphemus.android.library")
}

android {
    namespace = "com.polyphemus.sensors"
}

dependencies {
    implementation(project(":data"))
    implementation(project(":core:model"))
    implementation(project(":core:common"))

    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)
}
