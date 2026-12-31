import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Firma fija, fuera del repositorio (ver README). Si no está, Gradle usa su clave debug de siempre.
val signingFile = File(System.getenv("ALIOSA_SIGNING") ?: "${System.getProperty("user.home")}/.aliosa", "keystore.properties")

// La conexión privada del móvil. Se compila aparte (ver README) y no está en el repositorio; sin ella todo compila igual.
val tunel = file("libs/tunel.aar")

// La del móvil lleva su propia cuenta de versiones, que tiene que subir siempre
val movilCode = 111
val movilName = "1.3.1"
androidComponents.onVariants(androidComponents.selector().withBuildType("movil")) { variant ->
    variant.outputs.forEach {
        it.versionCode.set(movilCode)
        it.versionName.set(movilName)
    }
}

android {
    namespace = "tv.aliosa"
    compileSdk = 34

    defaultConfig {
        applicationId = "tv.aliosa"
        minSdk = 23
        targetSdk = 34
        versionCode = 43
        versionName = "4.9.1"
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
        // RIO TV para el móvil: el mismo código con las pantallas de src/movil. Es otra app para Android, con su
        // propio identificador, y por eso ni la tele la instala ni ella instala la de la tele.
        create("movil") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".movil"
            isDebuggable = false
            matchingFallbacks += "release"
            // La dirección y el usuario ya escritos (nunca la contraseña): -PservidorInicial=… -PusuarioInicial=…
            resValue("string", "servidor_inicial", (findProperty("servidorInicial") ?: "").toString())
            resValue("string", "usuario_inicial", (findProperty("usuarioInicial") ?: "").toString())
            // Con la conexión privada dentro (tunel/): el PC al que lleva, como 100.64.0.1:8096. Vacío, no se usa
            resValue("string", "pc_privado", (findProperty("pcPrivado") ?: "").toString())
        }
    }
    if (tunel.exists()) {
        sourceSets.getByName("movil").java.srcDir("src/tunel/java")
        packaging.jniLibs.useLegacyPackaging = true // comprimida: el instalable ocupa menos de la mitad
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
    implementation("androidx.media3:media3-session:1.4.1") // los pódcast, con la pantalla del móvil apagada
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("javazoom:jlayer:1.0.1") // el sonido MP2 de Telecinco; licencia LGPL
    if (tunel.exists()) "movilImplementation"(files(tunel))
    testImplementation("junit:junit:4.13.2")
}
