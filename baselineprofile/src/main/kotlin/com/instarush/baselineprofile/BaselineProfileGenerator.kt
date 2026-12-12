package com.instarush.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Genera el Baseline Profile desde el flujo representativo y determinista:
 * arranque en frío hasta la bienvenida (sin red ni Instagram real).
 * Salida: app/src/release/baselineProfiles/baseline-prof.txt
 * (srcDir que AGP 9.1 registra para el source set release; la carpeta
 * `generated/` NO se fusiona: verificado: sin la ruta correcta el APK
 * solo lleva los perfiles de las librerías).
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() {
        rule.collect("com.instarush.android") {
            pressHome()
            startActivityAndWait()
            device.waitForIdle()
        }
    }
}
