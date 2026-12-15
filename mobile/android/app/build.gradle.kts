plugins {
    id("com.android.application") version "8.7.3"
    id("org.jetbrains.kotlin.android") version "2.0.21"
}
android {
    namespace = "com.trisanghy.ueboomcontrol"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.trisanghy.ueboomcontrol.lab"
        minSdk = 26
        targetSdk = 34
        versionCode = 187
        versionName = "0.4.35-lab.125"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies { testImplementation("junit:junit:4.13.2") }
