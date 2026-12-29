import java.util.Properties

plugins {
    id("com.android.application")
}

// İmza anahtarı depoya girmez. Dosya yoksa imzasız sürüm paketi üretilir.
val signing = Properties().apply {
    val file = rootProject.file("imza.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    namespace = "tr.org.androidns"
    compileSdk = 36

    defaultConfig {
        // İlk sürümün kimliği. Değişirse güncelleme eski uygulamanın üzerine kurulmaz.
        applicationId = "tr.org.pardusdpi"
        minSdk = 26
        targetSdk = 36
        versionCode = 3
        versionName = "1.0.2"
    }

    signingConfigs {
        if (!signing.isEmpty) create("release") {
            storeFile = rootProject.file(signing.getProperty("dosya"))
            storePassword = signing.getProperty("parola")
            keyAlias = signing.getProperty("ad")
            keyPassword = signing.getProperty("parola")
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

    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint {
        abortOnError = true
        disable += "SetTextI18n"               // Uygulama yalnızca Türkçedir.
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
