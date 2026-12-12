plugins {
    alias(libs.plugins.android.test)
}

// AGP 9: sin testBuildType — el target se casa por nombre con el build type
// "benchmark" de :app, declarado también aquí.
android {
    namespace = "com.instarush.benchmark"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Solo hay emulador disponible: se suprime el error EMULATOR de forma
        // explícita. Las cifras no son representativas de un dispositivo real;
        // sirven para comparar antes/después en el mismo AVD (Step 8).
        testInstrumentationRunnerArguments["androidx.benchmark.suppressErrors"] = "EMULATOR"
    }
    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true

    buildTypes {
        // com.android.test solo crea debug por defecto: benchmark deriva de él.
        create("benchmark") {
            initWith(getByName("debug"))
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    implementation(libs.androidx.benchmark.macro.junit4)
    implementation(libs.androidx.test.ext.junit)
    implementation(libs.androidx.test.runner)
}
