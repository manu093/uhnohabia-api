import groovy.json.JsonSlurper
import java.net.URI
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.google.services)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
}

// Credenciales de firma cargadas desde keystore.properties (archivo NO versionado).
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        load(providers.fileContents(rootProject.layout.projectDirectory.file("keystore.properties")).asText.get().reader())
    }
}

// Version unica compartida con el backend (/app/version lee el mismo archivo).
@Suppress("UNCHECKED_CAST")
// Se lee con providers.fileContents para que el configuration cache detecte cambios en el archivo.
val appVersion = JsonSlurper().parseText(
    providers.fileContents(rootProject.layout.projectDirectory.file("version.json")).asText.get()
) as Map<String, Any>

// URL del backend; se puede sobreescribir con -PapiBaseUrl=... o en gradle.properties.
val apiBaseUrl = (project.findProperty("apiBaseUrl") as String?)
    ?: "https://colonial-albertine-pepin-5207cd9b.koyeb.app"

android {
    namespace = "com.sharedshoppinglists.app"
    // Compose 1.13 pide compilar contra 37.1+. targetSdk sigue en 36 (requisito de Play) hasta
    // probar los cambios de comportamiento de Android 17.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.sharedshoppinglists.app"
        minSdk = 26
        targetSdk = 36
        versionCode = (appVersion["versionCode"] as Number).toInt()
        versionName = appVersion["versionName"] as String

        buildConfigField("String", "API_BASE_URL", "\"$apiBaseUrl\"")
        manifestPlaceholders["apiHost"] = URI(apiBaseUrl).host

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            if (keystorePropertiesFile.exists()) {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // Los telefonos reales son ARM; x86/x86_64 (solo emuladores) sumaban ~12 MB al APK.
            // En el AAB de Play no hace falta: Play entrega solo la ABI de cada telefono.
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Aplica la firma release solo si hay keystore.properties; si no, no rompe la config.
            if (keystorePropertiesFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Tests de Room con Robolectric: los esquemas exportados sirven para probar migraciones.
    testOptions { unitTests.isIncludeAndroidResources = true }
    // (Robolectric lee los assets de la variante debug; el APK de release no los incluye.)
    sourceSets["debug"].assets.directories.add("$projectDir/schemas")

}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.generateKotlin", "true")
}

tasks.withType<Test> {
    useJUnitPlatform()
}

dependencies {
    // AndroidX Core
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    // Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.ui.tooling)

    // Navigation
    implementation(libs.androidx.navigation.compose)

    // Room
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // Firebase
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)

    // Google Play Services
    implementation(libs.play.services.auth)

    // Credentials (Google Sign-In)
    implementation(libs.credentials)
    implementation(libs.credentials.play.services.auth)
    implementation(libs.googleid)

    // OkHttp
    implementation(libs.okhttp)

    // Escaner de codigos de Google Play Services (sin modelo embebido ni permiso de camara)
    implementation(libs.play.services.code.scanner)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.hilt.lifecycle.viewmodel.compose)

    // WorkManager
    implementation(libs.androidx.work.runtime)

    // Coil (image loading)
    implementation(libs.coil.compose)


    // Firebase Messaging (FCM)
    implementation(libs.firebase.messaging)

    // Testing - Kotest (property-based testing)
    testImplementation(libs.kotest.runner.junit5)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.kotest.property)

    // Testing - MockK
    testImplementation(libs.mockk)

    // Testing - JUnit
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)

    // Testing - Room/DAOs y migraciones sin emulador (Robolectric corre con JUnit 4 via vintage)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.junit4)
    testImplementation(libs.androidx.room.testing)
    testRuntimeOnly(libs.junit.vintage.engine)

    // Testing - Coroutines
    testImplementation(libs.kotlinx.coroutines.test)

    // Testing - org.json (Android framework stub for unit tests)
    testImplementation("org.json:json:20261213")
}
