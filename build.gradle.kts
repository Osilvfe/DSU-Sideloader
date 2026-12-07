plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false

    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.legacy.kapt) apply false

    alias(libs.plugins.aboutlibraries) apply false
    alias(libs.plugins.kotlinter) apply false
    alias(libs.plugins.hilt) apply false
}

extra["versionCode"] = 10
extra["versionName"] = "2.04"
extra["packageName"] = "io.github.osilvfe.dsusideloader"

tasks.register<Delete>("clean") {
    delete(layout.buildDirectory)
}
