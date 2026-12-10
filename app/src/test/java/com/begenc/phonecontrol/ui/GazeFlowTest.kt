package com.begenc.phonecontrol.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.begenc.phonecontrol.R
import com.begenc.phonecontrol.core.EyeProfile
import com.begenc.phonecontrol.core.FaceObs
import com.begenc.phonecontrol.data.AppLanguage
import com.begenc.phonecontrol.data.AppSettings
import com.begenc.phonecontrol.data.ProfileStore
import com.begenc.phonecontrol.data.SettingsStore
import com.begenc.phonecontrol.data.ThemeMode
import com.begenc.phonecontrol.vision.FrameResult
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.random.Random

/**
 * Bakış kalibrasyonunu uçtan uca çalıştırır: gerçek ekran, gerçek düğme, sahte kamera kareleri
 * (iris noktanın konumuna göre hareket eder + ölçülen düzeyde gürültü).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class GazeFlowTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun face(tx: Float, ty: Float, r: Random, blink: Float = 0.05f): FaceObs {
        val px = FloatArray(478); val py = FloatArray(478)
        fun set(i: Int, x: Float, y: Float) { px[i] = x; py[i] = y }
        set(33, 300f, 500f); set(133, 360f, 500f); set(362, 420f, 500f); set(263, 480f, 500f); set(1, 390f, 560f)
        val iod = 120f
        val ex = (0.045f * (tx - 0.5f) + (r.nextFloat() - 0.5f) * 0.006f) * iod
        val ey = (0.09f * (ty - 0.5f) + (r.nextFloat() - 0.5f) * 0.008f) * iod
        set(468, 330f + ex, 500f + ey); set(473, 450f + ex, 500f + ey)
        val pose = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, -32f, 0f, 0f, 0f, 1f)
        return FaceObs(720, 1280, px, py, blink, blink, pose)
    }

    @Test fun calibrationRunsAllPointsAndReachesResult() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        SettingsStore.save(ctx, AppSettings(language = AppLanguage.TR, theme = ThemeMode.DARK, sounds = false))
        ProfileStore.saveEye(ctx, EyeProfile(true, true, 0.05f, 0f, 0.8f, 0.05f, 0f, 0.85f, 0.2f))
        CalibProbe.done = false; CalibProbe.progress = 0
        compose.mainClock.autoAdvance = false
        val intent = Intent(ctx, MainActivity::class.java).putExtra("route", "GAZE")
        ActivityScenario.launch<MainActivity>(intent).use { sc ->
            compose.mainClock.advanceTimeBy(500)
            var act: MainActivity? = null
            sc.onActivity { act = it }
            compose.onNodeWithText(act!!.getString(R.string.start)).performClick()
            val r = Random(4)
            var t = 0L
            var frames = 0
            // 60 sn'lik simüle edilmiş zaman, 30 fps; ara sıra doğal göz kırpma
            while (CalibProbe.progress < 20 && t < 90_000) {
                val tg = CalibProbe.target
                val blink = if (t % 4000 in 0..150) 0.9f else 0.05f
                act!!.emitFrameForTest(FrameResult(t, 720, 1280, face(tg.x, tg.y, r, blink), null, null, true))
                frames++
                compose.mainClock.advanceTimeBy(33)
                t += 33
            }
            val fitStart = System.currentTimeMillis()
            var waited = 0
            while (!CalibProbe.done && waited < 600) { Thread.sleep(50); compose.mainClock.advanceTimeBy(33); waited++ }
            val fitMs = System.currentTimeMillis() - fitStart
            compose.mainClock.advanceTimeBy(800)
            println("Kalibrasyon: ${CalibProbe.progress}/20 nokta, sanal süre ${t / 1000.0} sn, model hesabı ~$fitMs ms, ortalama hata ${"%.2f".format(CalibProbe.meanMm)} mm")
            var bmp: Bitmap? = null
            sc.onActivity { a ->
                val v = a.window.decorView
                bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(android.graphics.Canvas(it)) }
            }
            val dir = File(System.getProperty("screenshots.dir") ?: "build/screens").apply { mkdirs() }
            File(dir, "gaze_result.png").outputStream().use { bmp!!.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue("tüm noktalar tamamlanmalı (${CalibProbe.progress})", CalibProbe.done && CalibProbe.progress == 20)
            assertTrue("doğruluk", CalibProbe.meanMm in 0.0..6.0)
        }
    }
}
