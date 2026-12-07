plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.osilvfe.dsusideloader"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        minSdk = 29
    }
    buildTypes {
        create("miniDebug") {}
    }
}

dependencies {
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
}
