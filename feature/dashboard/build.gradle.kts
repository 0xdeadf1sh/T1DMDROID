plugins {
    id("polyphemus.android.library")
    id("polyphemus.android.compose")
}

android {
    namespace = "com.polyphemus.feature.dashboard"
}

dependencies {
    implementation(project(":core:design"))
    implementation(project(":core:model"))
    implementation(project(":core:common"))
    implementation(project(":ui:graph"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.bundles.compose)

    testImplementation(libs.junit)
}
