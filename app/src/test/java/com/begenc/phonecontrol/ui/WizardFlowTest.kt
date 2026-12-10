package com.begenc.phonecontrol.ui

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.begenc.phonecontrol.R
import com.begenc.phonecontrol.core.CalibPoint
import com.begenc.phonecontrol.core.EyeProfile
import com.begenc.phonecontrol.core.FaceObs
import com.begenc.phonecontrol.core.GazeCalibration
import com.begenc.phonecontrol.core.HandObs
import com.begenc.phonecontrol.data.AppLanguage
import com.begenc.phonecontrol.data.AppSettings
import com.begenc.phonecontrol.data.ControlMode
import com.begenc.phonecontrol.data.ProfileStore
import com.begenc.phonecontrol.data.SettingsStore
import com.begenc.phonecontrol.data.ThemeMode
import com.begenc.phonecontrol.vision.FrameResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.random.Random

/** Her kurulum sihirbazını gerçek ekranlarla, sahte kamera kareleriyle baştan sona çalıştırır. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class WizardFlowTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val r = Random(11)
    private val W = 1233; private val H = 2673

    // ---------------- Sahte yüz ----------------
    private fun face(tx: Float, ty: Float, bl: Float = 0.05f, br: Float = 0.05f): FaceObs {
        val px = FloatArray(478); val py = FloatArray(478)
        fun set(i: Int, x: Float, y: Float) { px[i] = x; py[i] = y }
        set(33, 300f, 500f); set(133, 360f, 500f); set(362, 420f, 500f); set(263, 480f, 500f); set(1, 390f, 560f)
        val ex = (0.045f * (tx - 0.5f) + (r.nextFloat() - 0.5f) * 0.006f) * 120f
        val ey = (0.09f * (ty - 0.5f) + (r.nextFloat() - 0.5f) * 0.008f) * 120f
        set(468, 330f + ex, 500f + ey); set(473, 450f + ex, 500f + ey)
        val pose = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, -32f, 0f, 0f, 0f, 1f)
        return FaceObs(720, 1280, px, py, bl, br, pose)
    }

    // ---------------- Sahte el ----------------
    /** @param pinch 0 açık, 1 tıklama (orta parmak), 2 ses (işaret parmağı) */
    private fun hand(palmX: Float, palmY: Float, pinch: Int): HandObs {
        val w = FloatArray(63)
        fun set(i: Int, x: Float, y: Float) { w[i * 3] = x; w[i * 3 + 1] = y }
        // parmak kökleri, orta eklemler, uçlar (bilek orijinde, parmaklar +y)
        val xs = floatArrayOf(-0.03f, -0.01f, 0.01f, 0.03f)
        for (f in 0 until 4) { val b = 5 + f * 4; set(b, xs[f], 0.07f); set(b + 1, xs[f], 0.1f); set(b + 2, xs[f], 0.13f); set(b + 3, xs[f], 0.17f) }
        set(1, -0.04f, 0.02f); set(2, -0.055f, 0.04f); set(3, -0.065f, 0.06f); set(4, -0.07f, 0.08f)
        when (pinch) {
            1 -> set(12, -0.063f, 0.08f)
            2 -> set(8, -0.063f, 0.08f)
        }
        val n = r.nextFloat() * 0.002f
        val lm = FloatArray(42)
        for (i in intArrayOf(0, 5, 9, 13, 17)) { lm[i * 2] = palmX + n; lm[i * 2 + 1] = palmY + n }
        return HandObs(lm, w)
    }

    private fun run(route: String, mode: ControlMode = ControlMode.EYE, setup: () -> Unit = {}, body: (MainActivity) -> Unit) {
        ProfileStore.clearAll(ctx)
        setup()
        SettingsStore.save(ctx, AppSettings(language = AppLanguage.TR, theme = ThemeMode.DARK, sounds = false, mode = mode, faceLock = false))
        CalibProbe.phase = ""; CalibProbe.index = 0; CalibProbe.progress = 0; CalibProbe.done = false
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch<MainActivity>(Intent(ctx, MainActivity::class.java).putExtra("route", route)).use { sc ->
            compose.mainClock.advanceTimeBy(500)
            var act: MainActivity? = null
            sc.onActivity { act = it }
            body(act!!)
        }
    }

    private fun MainActivity.click(res: Int) = compose.onNodeWithText(getString(res)).performClick()

    /** [gen] her 33 ms'de bir kare üretir; [until] sağlanana kadar ya da [maxMs] sanal süre dolana kadar. */
    private fun drive(act: MainActivity, maxMs: Long, until: () -> Boolean, gen: (Long) -> FrameResult) {
        var t = 1000L
        val end = t + maxMs
        while (!until() && t < end) {
            act.emitFrameForTest(gen(t))
            compose.mainClock.advanceTimeBy(33)
            t += 33
        }
    }

    private fun fr(t: Long, f: FaceObs?, h: HandObs? = null) = FrameResult(t, 720, 1280, f, h, null, true)

    @Test fun faceEnrollmentRegistersAndVerifies() = run("FACE") { act ->
        val base = FloatArray(192) { r.nextFloat() - 0.5f }
        fun emb() = com.begenc.phonecontrol.core.l2normalize(FloatArray(192) { base[it] + (r.nextFloat() - 0.5f) * 0.25f })
        drive(act, 500, { false }) { t -> fr(t, face(0.5f, 0.5f)) }
        act.click(R.string.start)
        drive(act, 20_000, { CalibProbe.phase == "face_VERIFY" }) { t -> FrameResult(t, 720, 1280, face(0.5f, 0.5f), null, emb(), true) }
        println("Yüz kaydı: adım=${CalibProbe.phase}, örnek=${ProfileStore.loadFace(ctx)?.size}, eşik=${SettingsStore.load(ctx).faceThreshold}")
        assertEquals("face_VERIFY", CalibProbe.phase)
        assertTrue(ProfileStore.loadFace(ctx)!!.size >= 10)
        act.click(R.string.next)
        compose.mainClock.advanceTimeBy(300)
    }

    @Test fun eyeWinkCalibrationCompletesWithPractice() = run("EYES") { act ->
        // Yüz görünmeden "Başla" pasif: önce birkaç kare
        drive(act, 500, { false }) { t -> fr(t, face(0.5f, 0.5f)) }
        act.click(R.string.start)
        drive(act, 40_000, { CalibProbe.phase == "eye_PRACTICE" && CalibProbe.index >= 3 }) { t ->
            when (CalibProbe.phase) {
                "eye_WINK" -> fr(t, face(0.5f, 0.5f, 0.85f, 0.25f))
                "eye_BOTH" -> fr(t, face(0.5f, 0.5f, 0.88f, 0.9f))
                "eye_PRACTICE" -> fr(t, if (t % 1000 < 280) face(0.5f, 0.5f, 0.85f, 0.2f) else face(0.5f, 0.5f))
                else -> fr(t, face(0.5f, 0.5f))
            }
        }
        println("Göz kırpma: adım=${CalibProbe.phase}, alıştırma=${CalibProbe.index}/3")
        assertEquals("eye_PRACTICE", CalibProbe.phase)
        assertTrue(CalibProbe.index >= 3)
        act.click(R.string.next)
        compose.mainClock.advanceTimeBy(500)
        val p = ProfileStore.loadEye(ctx)
        assertNotNull(p); assertTrue(p!!.leftIsMpLeft)
    }

    private fun saveSyntheticGaze() {
        ProfileStore.saveEye(ctx, EyeProfile(true, true, 0.05f, 0f, 0.8f, 0.05f, 0f, 0.85f, 0.2f))
        val pts = ArrayList<CalibPoint>()
        for (gy in 0 until 5) for (gx in 0 until 3) {
            val tx = 0.08f + gx * 0.42f; val ty = 0.06f + gy * 0.22f
            pts += CalibPoint(tx * W.toDouble(), ty * H.toDouble(), List(25) { face(tx, ty).gazeRaw() })
        }
        ProfileStore.saveGaze(ctx, GazeCalibration.fit(pts, true, W, H))
    }

    @Test fun quickFixCorrectsDrift() = run("QUICK_FIX", setup = { saveSyntheticGaze() }) { act ->
        act.click(R.string.start)
        // Telefon farklı tutuluyor: bakış tahmini ~ ekranın %6'sı kaymış
        drive(act, 30_000, { CalibProbe.done }) { t -> val g = CalibProbe.target; fr(t, face(g.x + 0.06f, g.y - 0.04f)) }
        var w = 0
        while (!CalibProbe.done && w < 200) { Thread.sleep(25); compose.mainClock.advanceTimeBy(33); w++ }
        println("Hızlı düzeltme: tamamlandı=${CalibProbe.done}, kalan hata ${"%.2f".format(CalibProbe.meanMm)} mm")
        assertTrue(CalibProbe.done)
        assertTrue(CalibProbe.meanMm < 3.0)
        act.click(R.string.save)
        compose.mainClock.advanceTimeBy(300)
        assertTrue(ProfileStore.loadGaze(ctx)!!.correction.c != 0.0)
    }

    @Test fun eyePlaygroundTapsTargetWithWink() = run("EYE_TEST", setup = { saveSyntheticGaze() }) { act ->
        compose.mainClock.advanceTimeBy(300)
        // Orta hedefe (0.5, 0.44) 1.5 sn bak, sonra sol gözü kısa kırp
        drive(act, 3000, { CalibProbe.index >= 1 }) { t ->
            val wink = t in 2500L..2780L
            fr(t, face(0.5f, 0.44f, if (wink) 0.85f else 0.05f, if (wink) 0.2f else 0.05f))
        }
        println("Göz test alanı: isabet=${CalibProbe.index}")
        assertTrue("göz kırpma hedefi vurmalı", CalibProbe.index >= 1)
    }

    @Test fun handCalibrationAndPlayground() = run("HAND", ControlMode.HAND) { act ->
        act.click(R.string.start)
        var clickedRange = false
        fun palmFor(i: Int): Pair<Float, Float> {
            val tg = listOf(0.5f to 0.5f, 0.1f to 0.08f, 0.9f to 0.08f, 0.9f to 0.92f, 0.1f to 0.92f)[i]
            return (0.3f + 0.4f * (1 - tg.first)) to (0.3f + 0.4f * tg.second)
        }
        // Gerçekçi kullanıcı: yeni noktayı gördükten 1.2 sn sonra elini kaldırır, 0.5 sn'de oraya varır
        var shownIdx = -1; var shownAt = 0L
        var fromX = 0.5f; var fromY = 0.5f; var curX = 0.5f; var curY = 0.5f
        fun humanPalm(t: Long): Pair<Float, Float> {
            if (CalibProbe.index != shownIdx) { shownIdx = CalibProbe.index; shownAt = t; fromX = curX; fromY = curY }
            val (tx, ty) = palmFor(shownIdx)
            val k = ((t - shownAt - 1200) / 500f).coerceIn(0f, 1f)
            curX = fromX + (tx - fromX) * k; curY = fromY + (ty - fromY) * k
            return curX to curY
        }
        drive(act, 60_000, { ProfileStore.loadHand(ctx) != null }) { t ->
            if (CalibProbe.phase == "hand_RANGE_INTRO" && !clickedRange) { clickedRange = true; act.click(R.string.start) }
            when (CalibProbe.phase) {
                "hand_CLICK" -> fr(t, null, hand(0.5f, 0.5f, 1))
                "hand_VOLUME" -> fr(t, null, hand(0.5f, 0.5f, 2))
                "hand_RANGE" -> { val (x, y) = humanPalm(t); fr(t, null, hand(x, y, 0)) }
                else -> fr(t, null, hand(0.5f, 0.5f, 0))
            }
        }
        val hp = ProfileStore.loadHand(ctx)
        println("El kalibrasyonu: profil=${hp != null}, son adım=${CalibProbe.phase}, nokta=${CalibProbe.index}, hata=${CalibProbe.error}")
        assertNotNull(hp)
        val c = doubleArrayOf(0.5, 0.5); hp!!.map.apply(c)
        assertTrue("merkez → ekran merkezi", abs(c[0] - W / 2.0) < W * 0.05 && abs(c[1] - H / 2.0) < H * 0.05)
    }

    private fun saveHand() {
        // Avuç (0.3..0.7) → ekran, x aynalı
        val map = com.begenc.phonecontrol.core.Affine2D(-W / 0.4, 0.0, W * (0.7 / 0.4), 0.0, H / 0.4, -H * (0.3 / 0.4))
        ProfileStore.saveHand(ctx, com.begenc.phonecontrol.core.HandProfile(0.1f, 0.01f, 0.1f, 0.01f, map, W, H))
    }

    @Test fun handPlaygroundTaps() = run("HAND_TEST", ControlMode.HAND, setup = { saveHand() }) { act ->
        compose.mainClock.advanceTimeBy(300)
        // Hedef (0.5, 0.44): avuç x = 0.5, y = 0.3 + 0.4*0.44
        drive(act, 3000, { CalibProbe.index >= 1 }) { t ->
            val pinch = if (t in 2200L..2400L) 1 else 0
            fr(t, null, hand(0.5f, 0.3f + 0.4f * 0.44f, pinch))
        }
        println("El test alanı: isabet=${CalibProbe.index}")
        assertTrue("çimdik hedefi vurmalı", CalibProbe.index >= 1)
    }
}
