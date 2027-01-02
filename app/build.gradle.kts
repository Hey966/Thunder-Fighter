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
        versionCode = 13
        versionName = "0.13.0"
    }
    buildTypes {
        debug {
            // Android runs debuggable apps without compiling them ahead, too slow at first to dodge anything.
            isDebuggable = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}