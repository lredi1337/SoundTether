import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.soundtether.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.soundtether.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "1.0.1"
    }

    // Ключ релиза хранится вне репозитория: файл из SOUNDTETHER_SIGNING или ~/.soundtether-signing/keystore.properties
    // (storeFile, storePassword, keyAlias, keyPassword). Без него релиз подписывается отладочным ключом.
    val signingFile = (System.getenv("SOUNDTETHER_SIGNING")?.let { file(it) }
        ?: File(System.getProperty("user.home"), ".soundtether-signing/keystore.properties"))
    val releaseSigning = if (signingFile.isFile) {
        val p = Properties().apply { signingFile.inputStream().use { load(it) } }
        val store = p.getProperty("storeFile")
        if (store == null) { logger.warn("SoundTether: в $signingFile нет storeFile — релиз будет подписан отладочным ключом"); null }
        else signingConfigs.create("release") {
            storeFile = file(store)
            storePassword = p.getProperty("storePassword")
            keyAlias = p.getProperty("keyAlias")
            keyPassword = p.getProperty("keyPassword")
        }
    } else {
        if (System.getenv("SOUNDTETHER_SIGNING") != null) logger.warn("SoundTether: файл $signingFile не найден — релиз будет подписан отладочным ключом")
        null
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = releaseSigning ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.06.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // Opus: Java-порт libopus (Concentus), без NDK
    implementation("io.github.jaredmdobson:concentus:1.0.2")
}
