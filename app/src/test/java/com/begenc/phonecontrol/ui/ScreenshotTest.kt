package com.begenc.phonecontrol.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.begenc.phonecontrol.data.AppLanguage
import com.begenc.phonecontrol.data.AppSettings
import com.begenc.phonecontrol.data.ControlMode
import com.begenc.phonecontrol.data.SettingsStore
import com.begenc.phonecontrol.data.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Tasarım incelemesi için ekran görüntüleri (build/screens/). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenshotTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun shot(name: String, route: String, lang: AppLanguage, theme: ThemeMode, mode: ControlMode = ControlMode.EYE, scrollTo: Int = 0) {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        SettingsStore.save(ctx, AppSettings(language = lang, theme = theme, mode = mode))
        val intent = Intent(ctx, MainActivity::class.java).putExtra("route", route)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch<MainActivity>(intent).use { sc ->
            compose.mainClock.advanceTimeBy(1200)
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(600)
            var bmp: Bitmap? = null
            sc.onActivity { a ->
                val v = a.window.decorView
                val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
                v.draw(android.graphics.Canvas(b))
                bmp = b
            }
            val dir = File(System.getProperty("screenshots.dir") ?: "build/screens").apply { mkdirs() }
            File(dir, "$name.png").outputStream().use { bmp!!.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun homeDarkTr() = shot("home_dark_tr", "HOME", AppLanguage.TR, ThemeMode.DARK)
    @Test fun homeLightEn() = shot("home_light_en", "HOME", AppLanguage.EN, ThemeMode.LIGHT)
    @Test fun homeHandRu() = shot("home_hand_dark_ru", "HOME", AppLanguage.RU, ThemeMode.DARK, ControlMode.HAND)
    @Test fun homeLightTk() = shot("home_light_tk", "HOME", AppLanguage.TK, ThemeMode.LIGHT, ControlMode.HAND)
    @Test fun settingsDarkTr() = shot("settings_dark_tr", "SETTINGS", AppLanguage.TR, ThemeMode.DARK)
    @Test fun settingsLightRu() = shot("settings_light_ru", "SETTINGS", AppLanguage.RU, ThemeMode.LIGHT)
    @Test fun eyesSetup() = shot("eyes_setup_dark_tr", "EYES", AppLanguage.TR, ThemeMode.DARK)
    @Test fun faceSetup() = shot("face_light_en", "FACE", AppLanguage.EN, ThemeMode.LIGHT)
    @Test fun gazeIntro() = shot("gaze_intro_tk", "GAZE", AppLanguage.TK, ThemeMode.DARK)
    @Test fun handSetup() = shot("hand_setup_light_tr", "HAND", AppLanguage.TR, ThemeMode.LIGHT)
    @Test fun playground() = shot("playground_dark_en", "EYE_TEST", AppLanguage.EN, ThemeMode.DARK)
    @Test fun handTestTr() = shot("hand_test_dark_tr", "HAND_TEST", AppLanguage.TR, ThemeMode.DARK, ControlMode.HAND)
}
