plugins {
    alias(libs.plugins.kotlin.jvm)
}

// La máquina de build tiene JDK 21 (sin JDK 17 instalado): toolchain 21 con
// bytecode JVM 17, que es el objetivo del proyecto.
kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
