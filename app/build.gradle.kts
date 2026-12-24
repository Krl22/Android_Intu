import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    id("com.google.gms.google-services")
}

val localProperties = Properties().apply {
    val propertiesFile = rootProject.file("local.properties")
    if (propertiesFile.isFile) propertiesFile.inputStream().use { load(it) }
}

android {
    namespace = "com.intu.taxi"
    compileSdk {
        version = release(36)
    }

    defaultConfig {
        applicationId = "com.intu.taxi"
        minSdk = 24
        targetSdk = 36
        versionCode = 47
        versionName = "1.46"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Firmas: nunca en el repositorio.
    // - APK de la web (debug): INTU_WEB_KEYSTORE_* en ~/.gradle/gradle.properties, clave en ~/.gradle/intu-web
    //   (alias intu-web, CN=Intu, SHA-256 a4:a1:44:fe…:b8:e5). Desde la 1.43 (código 44) es la única clave válida
    //   para publicar (la de la 1.42 se perdió); sin ella se usa la clave debug local
    //   (sirve para probar, no para publicar: publish-apk lo rechaza).
    // - AAB de Play (release): INTU_KEYSTORE_*, que pasa scripts/prepare-play-bundle.sh (o .ps1 en Windows).
    val webKeystore = providers.gradleProperty("INTU_WEB_KEYSTORE_FILE").orNull
    val releaseKeystore = providers.gradleProperty("INTU_KEYSTORE_FILE").orNull
    signingConfigs {
        if (webKeystore != null) {
            create("web") {
                storeFile = file(webKeystore)
                storePassword = providers.gradleProperty("INTU_WEB_KEYSTORE_PASSWORD").get()
                keyAlias = providers.gradleProperty("INTU_WEB_KEY_ALIAS").get()
                keyPassword = providers.gradleProperty("INTU_WEB_KEY_PASSWORD").get()
            }
        }
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = providers.gradleProperty("INTU_KEYSTORE_PASSWORD").get()
                keyAlias = providers.gradleProperty("INTU_KEY_ALIAS").get()
                keyPassword = providers.gradleProperty("INTU_KEY_PASSWORD").get()
            }
        }
    }

    buildTypes {
        debug {
            // APK de QA y de la web: se actualiza con la descarga propia de viajaconintu.pages.dev
            buildConfigField("boolean", "PLAY_STORE_BUILD", "false")
            if (webKeystore != null) signingConfig = signingConfigs.getByName("web")
        }
        release {
            // AAB de Google Play: solo se actualiza por Play (sus políticas prohíben otra vía)
            buildConfigField("boolean", "PLAY_STORE_BUILD", "true")
            if (releaseKeystore != null) signingConfig = signingConfigs.getByName("release")
            // Solo celulares (ARM): las librerías x86 son para emuladores y casi duplican el tamaño del APK
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions {
        jvmTarget = "11"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    defaultConfig {
        // Access token de Mapbox en recursos para uso en runtime
        // Propiedades de Gradle o entorno (CI), con local.properties para desarrollo.
        val mapboxToken = providers.gradleProperty("MAPBOX_ACCESS_TOKEN").orNull
            ?: System.getenv("MAPBOX_ACCESS_TOKEN")
            ?: localProperties.getProperty("MAPBOX_ACCESS_TOKEN")
            ?: throw GradleException("Configura MAPBOX_ACCESS_TOKEN en local.properties, Gradle o el entorno.")
        require(mapboxToken.startsWith("pk.")) { "MAPBOX_ACCESS_TOKEN debe ser un token público pk. de Mapbox." }
        resValue("string", "mapbox_access_token", mapboxToken)
        buildConfigField("String", "SUPABASE_URL", "\"https://vkguzpciwpfvaeyedepl.supabase.co\"")
        buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", "\"eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6InZrZ3V6cGNpd3BmdmFleWVkZXBsIiwicm9sZSI6ImFub24iLCJpYXQiOjE3NjMwNzYxMjYsImV4cCI6MjA3ODY1MjEyNn0.gHosYEPeqBHMjkezz5b9wuMQ6-PRFONcYrUuO62TYBc\"")
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation("androidx.work:work-runtime-ktx:2.11.2")
    // Actualizaciones dentro de la app desde Google Play (solo en la versión de Play)
    implementation("com.google.android.play:app-update-ktx:2.1.0")
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    // Navigation & icons
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    // Mapbox Maps SDK
    implementation(libs.mapbox.maps.android)
    
    // OkHttp para sugerencias de geocodificación
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Coil para cargar imágenes en Compose desde internet
    implementation("io.coil-kt:coil-compose:2.6.0")

    // Firebase BOM y módulos necesarios
    implementation(platform("com.google.firebase:firebase-bom:33.3.0"))
    implementation("com.google.firebase:firebase-auth-ktx")
    // Firestore solo se lee para copiar perfiles antiguos a Supabase
    implementation("com.google.firebase:firebase-firestore-ktx")
    // Fotos de perfil de pasajeros y conductores
    implementation("com.google.firebase:firebase-storage-ktx")
    // Avisos push del viaje (conductor aceptó, llegó, etc.) con la app minimizada
    implementation("com.google.firebase:firebase-messaging-ktx")
    // Cloud Functions: eliminar cuentas desde el panel de administración
    implementation("com.google.firebase:firebase-functions-ktx")
    // App Check: Play Integrity en la versión de Play; proveedor de depuración en compilaciones de prueba
    implementation("com.google.firebase:firebase-appcheck-playintegrity")
    implementation("com.google.firebase:firebase-appcheck-debug")
    // Google Sign-In para proveedor Google
    implementation("com.google.android.gms:play-services-auth:21.2.0")
    // DataStore para preferencias
    implementation("androidx.datastore:datastore-preferences:1.0.0")
    testImplementation(libs.junit)
    // org.json real para pruebas en la JVM (en Android lo trae el sistema)
    testImplementation("org.json:json:20240303")
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.4")
}
