plugins {
    id("t1dm.android.library")
}

android {
    namespace = "com.t1dm.core.i18n"
}

dependencies {
    api(project(":core:model"))
    api(libs.androidx.appcompat)

    testImplementation(libs.junit)
}
