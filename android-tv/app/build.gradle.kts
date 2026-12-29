import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Firma fija, fuera del repositorio (ver README). Si no está, Gradle usa su clave debug de siempre.
val signingFile = File(System.getenv("ALIOSA_SIGNING") ?: "${System.getProperty("user.home")}/.aliosa", "keystore.properties")

android {
    namespace = "tv.aliosa"
    compileSdk = 34

    defaultConfig {
        applicationId = "tv.aliosa"
        minSdk = 23
        targetSdk = 34
        versionCode = 36
        versionName = "4.4.1"
    }

    if (signingFile.exists()) {
        val signing = Properties().apply { signingFile.inputStream().use { load(it) } }
        signingConfigs.getByName("debug") {
            storeFile = File(signingFile.parentFile, "aliosa.keystore")
            storePassword = signing.getProperty("password")
            keyAlias = "aliosa"
            keyPassword = signing.getProperty("password")
        }
    }

    // Sin reducir (R8): la 3.2 se redujo y se cerraba al arrancar en la tele, porque se quedaba
    // fuera el hilo principal de las corrutinas. Las pruebas en el PC no lo notan.
    buildTypes {
        release {
            isMinifyEnabled = false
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.4.1") // La Séptima emite en DASH
    implementation("androidx.media3:media3-exoplayer-rtsp:1.4.1") // la cámara de casa
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("javazoom:jlayer:1.0.1") // el sonido MP2 de Telecinco; licencia LGPL
    testImplementation("junit:junit:4.13.2")
}
