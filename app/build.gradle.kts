plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val privateDebugSigning = listOf(
    "MEDIAPP_DEBUG_KEYSTORE",
    "MEDIAPP_DEBUG_STORE_PASSWORD",
    "MEDIAPP_DEBUG_KEY_ALIAS",
    "MEDIAPP_DEBUG_KEY_PASSWORD",
).associateWith { providers.environmentVariable(it).orNull?.takeIf(String::isNotBlank) }

android {
    namespace = "it.mediapp.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "it.mediapp.android"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "0.2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    if (privateDebugSigning.values.any { it != null }) {
        val missing = privateDebugSigning.filterValues { it == null }.keys
        check(missing.isEmpty()) { "Configurazione firma debug incompleta: ${missing.joinToString()}" }
        val keyStore = file(requireNotNull(privateDebugSigning.getValue("MEDIAPP_DEBUG_KEYSTORE")))
        check(keyStore.isFile) { "Il file indicato da MEDIAPP_DEBUG_KEYSTORE non è disponibile." }

        val privateDebug = signingConfigs.create("privateDebug") {
            storeFile = keyStore
            storePassword = privateDebugSigning.getValue("MEDIAPP_DEBUG_STORE_PASSWORD")
            keyAlias = privateDebugSigning.getValue("MEDIAPP_DEBUG_KEY_ALIAS")
            keyPassword = privateDebugSigning.getValue("MEDIAPP_DEBUG_KEY_PASSWORD")
        }
        buildTypes.named("debug") {
            signingConfig = privateDebug
        }
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.ktx)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.hls)
    implementation(libs.media3.dash)
    implementation(libs.media3.ui)
    implementation(libs.media3.okhttp)
    implementation(libs.okhttp)
    implementation(libs.jsoup)
    implementation(libs.gson)
    coreLibraryDesugaring(libs.desugar.jdk)
    implementation(libs.coroutines)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.coroutines.test)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.compose.ui.test.manifest)
}
