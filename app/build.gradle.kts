import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    // Sin kotlin-android: AGP 9.0+ trae Kotlin integrado para módulos Android.
    alias(libs.plugins.kotlin.compose)
}

// Release signing lives outside VCS: the gitignored root key.properties points to an
// external keystore (storeFile + keyAlias; see key.properties.example), and passwords
// come from INSTARUSH_KEYSTORE_PASSWORD / INSTARUSH_KEY_PASSWORD at build time.
// Without that local config, release builds stay unsigned and must not be published.
val releaseKeystoreProperties = Properties().apply {
    val propertiesFile = rootProject.file("key.properties")
    if (propertiesFile.exists()) {
        try {
            propertiesFile.inputStream().use { load(it) }
        } catch (e: Exception) {
            throw GradleException(
                "Could not read ${propertiesFile.path}: use forward slashes in storeFile " +
                    "(e.g. C:/path/to/keystore.jks) or escape every backslash.",
                e,
            )
        }
    }
}
val releaseStoreFile = releaseKeystoreProperties.getProperty("storeFile")
val releaseKeyAlias = releaseKeystoreProperties.getProperty("keyAlias")
val hasReleaseStoreFile = !releaseStoreFile.isNullOrBlank()
val hasReleaseKeyAlias = !releaseKeyAlias.isNullOrBlank()
val hasReleaseSigning = hasReleaseStoreFile && hasReleaseKeyAlias
// Resolved against the root project (where key.properties lives), not app/.
val releaseStoreFilePath = releaseStoreFile?.let { rootProject.file(it) }
if (hasReleaseStoreFile xor hasReleaseKeyAlias) {
    logger.warn(
        "InstaRush release signing is incomplete in key.properties (storeFile and keyAlias " +
            "must both be set); release builds will be unsigned and must not be published.",
    )
}
if (hasReleaseSigning) {
    val storePasswordEnv: String? = System.getenv("INSTARUSH_KEYSTORE_PASSWORD")
    val keyPasswordEnv: String? = System.getenv("INSTARUSH_KEY_PASSWORD")
    if (storePasswordEnv.isNullOrBlank() || keyPasswordEnv.isNullOrBlank()) {
        logger.warn(
            "InstaRush release signing has no password environment variables " +
                "(INSTARUSH_KEYSTORE_PASSWORD / INSTARUSH_KEY_PASSWORD); signing will fail at packaging time.",
        )
    }
}

android {
    namespace = "com.instarush.android"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.instarush.android"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        // versionCode formula: major * 1,000,000 + minor * 1,000 + patch (0.2.6 -> 2006, above v0.2.5's 2005).
        versionCode = 2006
        versionName = "0.2.6"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("releaseExternal") {
                storeFile = releaseStoreFilePath
                keyAlias = releaseKeyAlias
                storePassword = System.getenv("INSTARUSH_KEYSTORE_PASSWORD")
                keyPassword = System.getenv("INSTARUSH_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        // Debug convive con release en el mismo dispositivo: otro applicationId
        // (datos/login WebView separados; la galería DCIM/InstaRush se comparte).
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        // Tipo para macrobenchmark/perfiles: como release pero profileable
        // (ver src/benchmark/AndroidManifest.xml) y firmado para el emulador.
        val benchmark by creating {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
            isShrinkResources = false
        }
        release {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("releaseExternal")
            }
            // Step 7: R8 full mode + resource shrinking verificados con
            // bundleRelease/assembleRelease (sin reglas de la implementación
            // anterior: solo las necesarias, ver proguard-rules.pro).
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation(project(":domain"))
    implementation(project(":platform"))
    implementation(libs.androidx.core.ktx)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(libs.androidx.test.runner)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
