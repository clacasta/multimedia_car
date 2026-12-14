import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Configuración privada en android/local.properties (no versionado; ver local.properties.example).
// También se puede pasar como propiedad de Gradle, p. ej. en CI: -PAPI_TOKEN=...
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.reader(Charsets.UTF_8)?.use { load(it) }
}

/** Valor de local.properties o, si falta, de la propiedad de Gradle -Pkey=... */
fun prop(key: String): String? = localProps.getProperty(key) ?: providers.gradleProperty(key).orNull

/** Valor de configuración como literal Java para BuildConfig. */
fun config(key: String, default: String): String {
    val value = prop(key) ?: default
    return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}

android {
    namespace = "com.clacasta.multimediacar"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.clacasta.multimediacar"
        // bq Aquaris M8: Android 6.0.1 (API 23)
        minSdk = 23
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"

        // Valores por defecto inocuos: sin local.properties compila, pero no sincroniza.
        // Dirección del servidor casero y token (el mismo API_TOKEN que server/.env)
        buildConfigField("String", "SERVER_URL", config("SERVER_URL", "http://192.168.1.10:8080"))
        buildConfigField("String", "API_TOKEN", config("API_TOKEN", ""))
        // Nombre de la red Wi-Fi de casa: solo se sincroniza con ella (vacío = nunca)
        buildConfigField("String", "HOME_WIFI_SSID", config("HOME_WIFI_SSID", ""))
        buildConfigField("String", "PARENT_PIN", config("PARENT_PIN", "1234"))
    }

    // Firma de release: keystore y contraseñas solo en local.properties (nunca en el repositorio).
    // Sin RELEASE_STORE_FILE, assembleRelease compila igualmente un APK sin firmar.
    val releaseStore = prop("RELEASE_STORE_FILE")?.let { rootProject.file(it) }
    signingConfigs {
        if (releaseStore != null) {
            create("release") {
                storeFile = releaseStore
                storePassword = prop("RELEASE_STORE_PASSWORD")
                keyAlias = prop("RELEASE_KEY_ALIAS")
                keyPassword = prop("RELEASE_KEY_PASSWORD")
                    ?: prop("RELEASE_STORE_PASSWORD")
            }
        }
    }

    buildFeatures {
        buildConfig = true
        viewBinding = true
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfigs.findByName("release")?.let { signingConfig = it }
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
    // Comprueba en cada actualización que las librerías mantienen minSdk <= 23
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    testImplementation("junit:junit:4.13.2")
    // org.json real: el de android.jar solo tiene stubs en los tests JVM
    testImplementation("org.json:json:20240303")
    // Servidor HTTP falso para probar las peticiones al servidor casero
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
