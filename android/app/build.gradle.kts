import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

// Адрес сервера один раз в android/local.properties:  server.url=http://192.168.1.50:8000
val localProperties = Properties()
val localPropertiesFile = rootProject.file("local.properties")
if (localPropertiesFile.exists()) {
    localPropertiesFile.inputStream().use { localProperties.load(it) }
}
val serverUrl: String = localProperties.getProperty("server.url", "http://10.0.2.2:8000")

android {
    namespace = "com.purelilith.wonderbox"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.purelilith.wonderbox"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
        buildConfigField("String", "SERVER_URL", "\"$serverUrl\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            manifestPlaceholders["cleartext"] = "true"    // демо по локальной сети (http)
        }
        release {
            manifestPlaceholders["cleartext"] = "false"   // в готовом приложении только https
            optimization {
                enable = true
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.viewpager2)
    implementation(libs.androidx.core.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}