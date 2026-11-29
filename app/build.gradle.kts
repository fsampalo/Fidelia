import java.io.FileInputStream
import java.util.Properties

// P3.3 paso 1 / 6.1: la firma de publicación se lee de claves.properties, en la
// RAÍZ del proyecto y FUERA de git (.gitignore). Sin ese fichero el proyecto
// compila igual en depuración; sólo assembleRelease necesita la clave del grupo.
val propsClaves = Properties().apply {
    val fichero = rootProject.file("claves.properties")
    if (fichero.exists()) FileInputStream(fichero).use { load(it) }
}


plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    id("com.google.devtools.ksp") version "2.2.10-2.0.2"
    kotlin("plugin.serialization") version "2.2.10"
}

android {
    namespace = "es.uma.seguridad.puntoseguro"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "es.uma.seguridad.puntoseguro"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("publicacion") {
            storeFile = rootProject.file(
                propsClaves.getProperty("almacen") ?: "claves-grupo.jks"
            )
            storePassword = propsClaves.getProperty("clave_almacen")
            keyAlias = propsClaves.getProperty("alias")
            keyPassword = propsClaves.getProperty("clave_alias")
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("publicacion")

            // P3.3 paso 6: reducción y ofuscación para TODA la aplicación.
            // Se retira el packageScope que traía la plantilla de Android
            // Studio: limitaba R8 a androidx/kotlin y dejaba nuestro código
            // sin ofuscar aunque la configuración dijera enable = true.
            // Las reglas propias están en app/src/main/keepRules/reglas.keep.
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
        compose = true
        buildConfig = true   // BuildConfig.DEBUG: Registro y ClienteRed (P3.3 paso 5b)
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx)
    implementation(libs.okhttp.logging)
    implementation(libs.kotlinx.serialization)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.navigation.compose)
    implementation(libs.biometric)
    implementation(libs.fragment.ktx)
    implementation(libs.mlkit.texto)
    implementation(libs.mlkit.codigos)
}