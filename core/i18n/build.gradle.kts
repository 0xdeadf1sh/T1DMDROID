plugins {
    id("polyphemus.android.library")
}

android {
    namespace = "com.polyphemus.core.i18n"
}

dependencies {
    api(project(":core:model"))
    api(libs.androidx.appcompat)

    testImplementation(libs.junit)
}
