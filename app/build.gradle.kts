plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.fabiohuntter.huntterconnect"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "com.fabiohuntter.huntterconnect"
        minSdk = 26
        targetSdk = 36
        versionCode = 10
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        // Chave FIXA de teste (debug): permite instalar uma versao por cima da outra.
        // Nao e a chave de publicacao na Play Store, que sera outra e secreta.
        getByName("debug") {
            storeFile = rootProject.file("signing/huntter-debug.p12")
            storeType = "pkcs12"
            storePassword = "android"
            keyAlias = "huntterdebug"
            keyPassword = "android"
        }
        // Chave de publicacao: so existe quando informada por variaveis de ambiente (veja BUILD_ANDROID.md).
        System.getenv("HUNTTER_KEYSTORE")?.let { path ->
            create("release") {
                storeFile = file(path)
                storePassword = System.getenv("HUNTTER_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("HUNTTER_KEY_ALIAS")
                keyPassword = System.getenv("HUNTTER_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true; buildConfig = true }

    packaging { resources.excludes += setOf("META-INF/versions/**", "META-INF/LICENSE*", "org/bouncycastle/**/*.properties") }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.maxHeapSize = "2g"; it.systemProperty("roborazzi.test.record", "true") }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.compose)
    implementation(libs.coroutines.android)

    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.ext.junit)
    debugImplementation(libs.compose.test.manifest)
}
