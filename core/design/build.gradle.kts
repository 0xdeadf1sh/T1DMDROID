plugins {
    id("polyphemus.android.library")
    id("polyphemus.android.compose")
}

android {
    namespace = "com.polyphemus.core.design"
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:native"))
    implementation(project(":core:common"))
    api(project(":core:i18n"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.bundles.compose)

    testImplementation(libs.junit)
}
