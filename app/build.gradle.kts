plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val run = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

android {
    namespace = "br.foco.chamada"
    compileSdk = 34
    defaultConfig {
        applicationId = "br.foco.chamada"
        minSdk = 26
        targetSdk = 34
        versionCode = run
        versionName = "1.0.$run"
    }
    signingConfigs {
        create("fixa") {
            storeFile = file("foco.keystore")
            storePassword = "foco1234"
            keyAlias = "foco"
            keyPassword = "foco1234"
        }
    }
    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("fixa") }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("fixa")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-ktx:1.9.1")
    implementation("androidx.webkit:webkit:1.11.0")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-session:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("com.google.guava:guava:33.3.1-android")
}
