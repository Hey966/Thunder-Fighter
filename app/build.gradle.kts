plugins {
    id("com.android.application")
}

android {
    namespace = "com.thunderfighter.assist"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.thunderfighter.assist"
        minSdk = 29
        targetSdk = 36
        versionCode = 12
        versionName = "0.12.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}