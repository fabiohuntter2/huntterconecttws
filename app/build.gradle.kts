plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.fabiohuntter.huntterconnect"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.fabiohuntter.huntterconnect"
        minSdk = 26
        targetSdk = 35
        versionCode = 9
        versionName = "0.4.2"
    }

    // Chave FIXA de teste (debug): permite instalar uma versao por cima da outra.
    // Nao e a chave de publicacao na Play Store, que sera outra e secreta.
    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("signing/huntter-debug.p12")
            storeType = "pkcs12"
            storePassword = "android"
            keyAlias = "huntterdebug"
            keyPassword = "android"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(project(":core"))
}
