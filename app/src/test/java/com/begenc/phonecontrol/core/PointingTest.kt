package com.begenc.phonecontrol.core

import com.begenc.phonecontrol.control.Actuator
import com.begenc.phonecontrol.control.CursorState
import com.begenc.phonecontrol.control.HandController
import com.begenc.phonecontrol.control.Status
import com.begenc.phonecontrol.data.Action
import com.begenc.phonecontrol.data.AppSettings
import com.begenc.phonecontrol.data.HandMode
import com.begenc.phonecontrol.vision.FrameResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

private const val PX_MM = 16f

/** Kullanıcının gerçek eli (kendi fotoğrafından): işaret parmağı ucuna göre 21 nokta, 9:16 karede. */
internal val REAL_DX = floatArrayOf(0.2386f, 0.1178f, 0.0169f, -0.0483f, -0.1145f, 0.0777f, 0.0280f, 0.0089f, 0.0000f, 0.1706f, 0.1561f, 0.1526f, 0.1551f, 0.2563f, 0.2697f, 0.2886f, 0.3060f, 0.3344f, 0.3754f, 0.4014f, 0.4205f)
internal val REAL_DY = floatArrayOf(0.3180f, 0.3071f, 0.2729f, 0.2333f, 0.2078f, 0.1629f, 0.0923f, 0.0421f, 0.0000f, 0.1434f, 0.0590f, 0.0013f, -0.0464f, 0.1479f, 0.0683f, 0.0149f, -0.0284f, 0.1674f, 0.1100f, 0.0701f, 0.0343f)
private const val W = 1080f
private const val H = 2400f

class JoystickTest {
    @Test fun steadySpeedAfterShortRamp() {
        val j = Joystick(40f * PX_MM)
        var x = 0f
        repeat(30) { x += j.step(1f, 0f, 33)[0] } // ~1 sn
        // ilk 160 ms rampa → ~1 sn'de ≈ 40 mm - rampa kaybı
        val mm = x / PX_MM
        assertTrue("$mm", mm in 34f..40f)
        var x2 = 0f
        repeat(30) { x2 += j.step(1f, 0f, 33)[0] } // rampa bitti: tam hız
        assertEquals(40f * 0.99f, x2 / PX_MM, 1.0f)
        assertEquals(0f, j.step(0f, 0f, 33)[0])
    }

    @Test fun gridHasHysteresis() {
        val g = GridSelector()
        assertEquals(listOf(0, 0), g.update(0.5f, 0.5f).toList())
        assertEquals(listOf(1, 0), g.update(0.75f, 0.5f).toList())
        // sınırın hemen içine dönmek hücreyi değiştirmez
        assertEquals(listOf(1, 0), g.update(0.66f, 0.5f).toList())
        assertEquals(listOf(0, 0), g.update(0.6f, 0.5f).toList())
        assertEquals(listOf(-1, -1), g.update(0.1f, 0.1f).toList())
        val d = g.dir(); assertEquals(1f, hypot(d[0], d[1]), 1e-4f)
    }
}

class HandPointerTest {
    @Test fun fingerModeIsMirroredLikeASelfie() {
        val p = HandPointer(HandPointerMode.FINGER, PX_MM)
        var pos = floatArrayOf()
        // Ham (aynalanmamış) görüntüde sol üst = kullanıcının SAĞ eli tarafı → imleç sağ üstte
        repeat(40) { pos = p.update(it * 33L, 0.2f, 0.2f, W, H, false, true, 0.5625f) }
        assertTrue("x=${pos[0]}", pos[0] > W * 0.75f)
        assertTrue("y=${pos[1]}", pos[1] < H * 0.25f)
        p.mirror = false; p.reset()
        repeat(40) { pos = p.update(it * 33L, 0.2f, 0.2f, W, H, false, true, 0.5625f) }
        assertTrue(pos[0] < W * 0.25f)
    }

    @Test fun unfreezeDoesNotJump() {
        val p = HandPointer(HandPointerMode.PALM, PX_MM)
        var t = 0L
        var pos = floatArrayOf()
        repeat(40) { pos = p.update(t, 0.5f, 0.5f, W, H, false, true, 0.5625f); t += 33 }
        val before = pos.clone()
        // Donukken el 0.04 kayar (çimdik sırasında olur)
        repeat(10) { pos = p.update(t, 0.46f, 0.53f, W, H, true, true, 0.5625f); t += 33 }
        assertEquals(before[0], pos[0], 0.5f)
        // Çözülünce ilk karede zıplama yok
        pos = p.update(t, 0.46f, 0.53f, W, H, false, true, 0.5625f); t += 33
        // İlk karede elin yeni konumuna olan mesafenin en fazla %10'u kadar ilerler (zıplamaz, süzülür)
        val gap = hypot(p.targetX - before[0], p.targetY - before[1])
        val moved = hypot(pos[0] - before[0], pos[1] - before[1])
        assertTrue("zıplama: $moved / $gap px", gap > 50f && moved < gap * 0.1f)
        // Ofset yaklaşık 1.5 sn'de erir → imleç elin gerçek konumuna yumuşakça gelir
        repeat(60) { pos = p.update(t, 0.46f, 0.53f, W, H, false, true, 0.5625f); t += 33 }
        assertTrue(abs(pos[0] - p.targetX) < 5f)
    }

    @Test fun palmJoystickMovesAtSteadySpeed() {
        val p = HandPointer(HandPointerMode.PALM_JOYSTICK, PX_MM).apply { joySpeedMmS = 25f } // ekran kenarına çarpmasın
        var t = 0L
        var pos = floatArrayOf()
        repeat(10) { pos = p.update(t, 0.5f, 0.5f, W, H, false, true, 0.5625f); t += 33 }
        assertEquals(W / 2, pos[0], 0.1f)
        // Ham x küçük = kullanıcının sağı → imleç sağa akar
        val x0 = pos[0]
        repeat(31) { pos = p.update(t, 0.25f, 0.5f, W, H, false, true, 0.5625f); t += 33 }
        val mm = (pos[0] - x0) / PX_MM
        assertTrue("1 sn'de $mm mm", mm in 21f..26.5f)
        assertEquals(H / 2, pos[1], 0.5f)
    }

    @Test fun gridDiagonal() {
        val p = HandPointer(HandPointerMode.FINGER_GRID, PX_MM).apply { joySpeedMmS = 30f }
        var t = 0L
        var pos = floatArrayOf()
        repeat(5) { pos = p.update(t, 0.5f, 0.5f, W, H, false, true, 0.5625f); t += 33 }
        val start = pos.clone()
        // Ham sağ alt köşe → aynada sol alt → imleç sola ve aşağı
        repeat(30) { pos = p.update(t, 0.9f, 0.9f, W, H, false, true, 0.5625f); t += 33 }
        assertTrue(pos[0] < start[0] - 100 && pos[1] > start[1] + 100)
        assertEquals(start[0] - pos[0], pos[1] - start[1], 2f)
    }
}

class GazeJoystickTest {
    @Test fun lookDownMovesDownLookCenterStops() {
        val j = GazeJoystick(PX_MM).apply { speedMmS = 30f }
        var t = 0L
        var y = 0f
        repeat(20) { j.update(t, W / 2, H / 2, W, H, false); t += 33 }
        repeat(60) { y += j.update(t, W / 2, H * 0.95f, W, H, false)[1]; t += 33 } // 2 sn alta bak
        assertTrue("aşağı ${y / PX_MM} mm", y / PX_MM in 35f..62f)
        repeat(20) { j.update(t, W / 2, H / 2, W, H, false); t += 33 }
        assertEquals(0f, j.update(t, W / 2, H / 2, W, H, false)[1])
    }
}

/** El kontrolcüsü uçtan uca: çimdik sırasında el kayarsa bile dokunma doğru yere düşer. */
class HandControllerTest {
    private class Rec : Actuator {
        val taps = ArrayList<FloatArray>()
        val drags = ArrayList<FloatArray>()
        var cursor = floatArrayOf(0f, 0f)
        override fun screenSize() = intArrayOf(W.toInt(), H.toInt())
        override fun pxPerMm() = PX_MM
        override fun cursor(x: Float, y: Float, state: CursorState, progress: Float) { cursor = floatArrayOf(x, y) }
        override fun hud(h: Hud?) {}
        override fun hideCursor() {}
        override fun tap(x: Float, y: Float) { taps += floatArrayOf(x, y) }
        override fun dragStart(x: Float, y: Float) { drags += floatArrayOf(x, y) }
        override fun dragMove(x: Float, y: Float) { drags += floatArrayOf(x, y) }
        override fun dragEnd(x: Float, y: Float) { drags += floatArrayOf(x, y) }
        override fun action(a: Action, x: Float, y: Float) {}
        override fun volume(direction: Int) {}
        override fun feedback(strong: Boolean) {}
        override fun requestEmbedding() {}
        override fun status(s: Status) {}
    }

    /**
     * Gerçekçi el: işaret parmağı ucu (8) [ix,iy]'de; [pinch] 0..1 arası orta parmak başparmağa yaklaşır.
     * Çimdik yapılırken el ve işaret parmağı da biraz kayar (gerçekte olduğu gibi).
     */
    private fun hand(ix: Float, iy: Float, pinch: Float): HandObs {
        val w = FloatArray(63)
        fun set(i: Int, x: Float, y: Float) { w[i * 3] = x; w[i * 3 + 1] = y }
        val xs = floatArrayOf(-0.03f, -0.01f, 0.01f, 0.03f)
        for (f in 0 until 4) { val b = 5 + f * 4; set(b, xs[f], 0.07f); set(b + 1, xs[f], 0.1f); set(b + 2, xs[f], 0.13f); set(b + 3, xs[f], 0.17f) }
        set(1, -0.04f, 0.02f); set(2, -0.055f, 0.04f); set(3, -0.065f, 0.06f); set(4, -0.07f, 0.08f)
        // orta parmak ucu (12) başparmağa doğru: açık 0.095 m, kapalı ~0.01
        set(12, -0.01f + (-0.062f + 0.01f) * pinch, 0.17f + (0.08f - 0.17f) * pinch)
        // Görüntüdeki 21 nokta: kullanıcının gerçek el şekli (işaret ucuna göre), ×0.7 ölçek
        val lm = FloatArray(42)
        val shift = 0.035f * pinch // çimdikte el kayar
        for (i in 0 until 21) { lm[i * 2] = ix + REAL_DX[i] * 0.7f + shift; lm[i * 2 + 1] = iy + REAL_DY[i] * 0.7f + shift }
        lm[16] = ix + shift; lm[17] = iy + shift * 0.6f
        return HandObs(lm, w)
    }

    private fun run(mode: HandMode, script: (Long) -> HandObs, ms: Long, rec: Rec = Rec()): Rec {
        val c = HandController(HandProfile.DEFAULT, null, AppSettings(handMode = mode, faceLock = false), rec)
        var t = 0L
        while (t < ms) { c.onFrame(FrameResult(t, 720, 1280, null, script(t), null, false)); t += 33 }
        return rec
    }

    private fun pinchCurve(t: Long, start: Long, dur: Long = 260): Float {
        // 130 ms'de kapanır, tutar, 130 ms'de açılır
        val u = t - start
        return when {
            u < 0 || u > dur + 130 -> 0f
            u < 130 -> u / 130f
            u < dur -> 1f
            else -> 1f - (u - dur) / 130f
        }
    }

    @Test fun pinchTapLandsWhereCursorWasBeforePinch() {
        for (mode in listOf(HandMode.FINGER, HandMode.PALM)) {
            var before = floatArrayOf()
            val rec = Rec()
            run(mode, { t ->
                if (t == 1980L) before = rec.cursor.clone()
                hand(0.3f, 0.3f, pinchCurve(t, 2000))
            }, 3500, rec)
            assertEquals("$mode tek dokunma", 1, rec.taps.size)
            val d = hypot(rec.taps[0][0] - before[0], rec.taps[0][1] - before[1]) / PX_MM
            println("$mode: dokunma, çimdik öncesi imlece ${"%.2f".format(d)} mm uzakta")
            assertTrue("$mode: dokunma $d mm kaydı", d < 1.5f)
            assertTrue("$mode: sürükleme olmamalı", rec.drags.isEmpty())
        }
    }

    @Test fun cursorDoesNotJumpAfterPinchRelease() {
        val rec = Rec()
        var before = floatArrayOf()
        var maxJump = 0f
        var prev: FloatArray? = null
        run(HandMode.FINGER, { t ->
            if (t == 1980L) before = rec.cursor.clone()
            if (t > 2000) prev?.let { maxJump = maxOf(maxJump, hypot(rec.cursor[0] - it[0], rec.cursor[1] - it[1]) / PX_MM) }
            prev = rec.cursor.clone()
            // Çimdikten sonra el kaymış yerde kalır
            val p = pinchCurve(t, 2000)
            if (t > 2400) hand(0.3f, 0.3f, 0f) else hand(0.3f, 0.3f, p)
        }, 3500, rec)
        println("Çimdik sonrası kare başına en büyük imleç sıçraması: ${"%.2f".format(maxJump)} mm")
        assertTrue("sıçrama $maxJump mm", maxJump < 3f)
    }

    @Test fun holdPinchAndMoveDragsWithoutJump() {
        val rec = Rec()
        run(HandMode.FINGER, { t ->
            val p = if (t in 2000..4200) ((t - 2000) / 130f).coerceAtMost(1f) else if (t in 4200..4330) 1f - (t - 4200) / 130f else 0f
            val move = if (t > 2700) ((t - 2700) / 1000f).coerceAtMost(1f) * 0.15f else 0f
            hand(0.3f - move, 0.3f, p)
        }, 5000, rec)
        assertTrue("sürükleme olmalı", rec.drags.size > 10)
        val jumps = rec.drags.zipWithNext { a, b -> hypot(b[0] - a[0], b[1] - a[1]) / PX_MM }
        println("Sürükleme: ${rec.drags.size} olay, en büyük adım ${"%.2f".format(jumps.max())} mm, toplam ${"%.0f".format((rec.drags.last()[0] - rec.drags.first()[0]) / PX_MM)} mm")
        assertTrue("sürüklemede sıçrama ${jumps.max()} mm", jumps.max() < 8f)
        assertTrue("sağa sürüklenmeli", rec.drags.last()[0] > rec.drags.first()[0] + 100)
        assertTrue(rec.taps.isEmpty())
    }
}

/** Göz joystick'i uçtan uca: gerçek EyeController + sentetik kalibrasyon. */
class EyeJoystickControllerTest {
    private val r = kotlin.random.Random(5)

    private fun face(tx: Float, ty: Float, bl: Float = 0.05f, br: Float = 0.05f): FaceObs {
        val px = FloatArray(478); val py = FloatArray(478)
        fun set(i: Int, x: Float, y: Float) { px[i] = x; py[i] = y }
        set(33, 300f, 500f); set(133, 360f, 500f); set(362, 420f, 500f); set(263, 480f, 500f); set(1, 390f, 560f)
        val ex = (0.045f * (tx - 0.5f) + (r.nextFloat() - 0.5f) * 0.006f) * 120f
        val ey = (0.09f * (ty - 0.5f) + (r.nextFloat() - 0.5f) * 0.008f) * 120f
        set(468, 330f + ex, 500f + ey); set(473, 450f + ex, 500f + ey)
        return FaceObs(720, 1280, px, py, bl, br, floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, -32f, 0f, 0f, 0f, 1f))
    }

    @Test fun lookAtEdgesSteersAndWinkClicks() {
        val pts = ArrayList<CalibPoint>()
        for (gy in 0 until 5) for (gx in 0 until 3) {
            val tx = 0.08f + gx * 0.42f; val ty = 0.06f + gy * 0.22f
            pts += CalibPoint(tx * W.toDouble(), ty * H.toDouble(), List(25) { face(tx, ty).gazeRaw() })
        }
        val cal = GazeCalibration.fit(pts, true, W.toInt(), H.toInt())
        val profile = EyeProfile(true, true, 0.05f, 0f, 0.8f, 0.05f, 0f, 0.85f, 0.2f)
        val taps = ArrayList<FloatArray>()
        var cur = floatArrayOf(0f, 0f)
        val out = object : Actuator {
            override fun screenSize() = intArrayOf(W.toInt(), H.toInt())
            override fun pxPerMm() = PX_MM
            override fun cursor(x: Float, y: Float, state: CursorState, progress: Float) { cur = floatArrayOf(x, y) }
            override fun hud(h: Hud?) {}
            override fun hideCursor() {}
            override fun tap(x: Float, y: Float) { taps += floatArrayOf(x, y) }
            override fun dragStart(x: Float, y: Float) {}
            override fun dragMove(x: Float, y: Float) {}
            override fun dragEnd(x: Float, y: Float) {}
            override fun action(a: Action, x: Float, y: Float) {}
            override fun volume(direction: Int) {}
            override fun feedback(strong: Boolean) {}
            override fun requestEmbedding() {}
            override fun status(s: Status) {}
        }
        val s = AppSettings(eyeMode = com.begenc.phonecontrol.data.EyeMode.JOYSTICK, eyeJoySpeed = 30f, faceLock = false)
        val c = com.begenc.phonecontrol.control.EyeController(profile, cal, null, s, out)
        var t = 0L
        fun look(tx: Float, ty: Float, ms: Long, bl: Float = 0.05f) { val end = t + ms; while (t < end) { c.onFrame(FrameResult(t, 720, 1280, face(tx, ty, bl, 0.05f), null, null, true)); t += 33 } }
        look(0.5f, 0.5f, 1000)
        val center = cur.clone()
        assertEquals(W / 2, center[0], 2f); assertEquals(H / 2, center[1], 2f)
        look(0.5f, 0.95f, 2000) // alta bak
        val down = (cur[1] - center[1]) / PX_MM
        look(0.5f, 0.5f, 600) // ortaya bak → dur
        val stopAt = cur.clone()
        look(0.5f, 0.5f, 1000)
        val drift = hypot(cur[0] - stopAt[0], cur[1] - stopAt[1]) / PX_MM
        look(0.95f, 0.5f, 1000) // sağa bak
        val right = (cur[0] - stopAt[0]) / PX_MM
        look(0.5f, 0.5f, 800)
        val beforeWink = cur.clone()
        look(0.5f, 0.5f, 260, bl = 0.85f) // sol göz kırp
        look(0.5f, 0.5f, 400)
        println("Göz joystick: aşağı ${"%.0f".format(down)} mm / 2 sn, sağa ${"%.0f".format(right)} mm / 1 sn, durunca kayma ${"%.2f".format(drift)} mm, dokunma=${taps.size}")
        assertTrue("aşağı inmeli ($down mm)", down in 35f..62f)
        assertTrue("sağa gitmeli ($right mm)", right in 12f..32f)
        assertTrue("ortada durmalı ($drift mm)", drift < 0.5f)
        assertEquals(1, taps.size)
        assertTrue(hypot(taps[0][0] - beforeWink[0], taps[0][1] - beforeWink[1]) < 2f)
    }
}

/**
 * Kenar düğmelerine ulaşma: kullanıcının GERÇEK el ölçüleri (kendi fotoğrafından MediaPipe ile çıkarıldı;
 * işaret parmağı ucuna göre 21 noktanın uzaklığı, 9:16 uygulama karesine çevrilmiş).
 * Parmak ekranın her kenarına/köşesine giderken elin tüm noktaları kadrajda kalmalı ve imleç kenara ulaşmalı.
 */
class EdgeReachTest {
    private val DX = floatArrayOf(0.2386f, 0.1178f, 0.0169f, -0.0483f, -0.1145f, 0.0777f, 0.0280f, 0.0089f, 0.0000f, 0.1706f, 0.1561f, 0.1526f, 0.1551f, 0.2563f, 0.2697f, 0.2886f, 0.3060f, 0.3344f, 0.3754f, 0.4014f, 0.4205f)
    private val DY = floatArrayOf(0.3180f, 0.3071f, 0.2729f, 0.2333f, 0.2078f, 0.1629f, 0.0923f, 0.0421f, 0.0000f, 0.1434f, 0.0590f, 0.0013f, -0.0464f, 0.1479f, 0.0683f, 0.0149f, -0.0284f, 0.1674f, 0.1100f, 0.0701f, 0.0343f)
    private val targets = listOf(0f to 0f, 0.5f to 0f, 1f to 0f, 1f to 0.5f, 1f to 1f, 0.5f to 1f, 0f to 1f, 0f to 0.5f)

    @Test fun everyEdgeAndCornerReachableWithWholeHandInView() {
        for (flip in listOf(1f, -1f)) for (scale in listOf(1f, 0.75f)) {
            val dx = FloatArray(21) { DX[it] * flip * scale }
            val dy = FloatArray(21) { DY[it] * scale }
            val label = "${if (flip > 0) "el A" else "el B (ters el)"}, boyut ×$scale"
            val p = HandPointer(HandPointerMode.FINGER, PX_MM)
            var t = 0L
            fun feed(tipX: Float, tipY: Float, n: Int): FloatArray {
                var pos = floatArrayOf()
                repeat(n) {
                    pos = p.update(t, tipX, tipY, W, H, false, true, 0.5625f, FloatArray(21) { tipX + dx[it] }, FloatArray(21) { tipY + dy[it] })
                    t += 33
                }
                return pos
            }
            // Bölgeyi öğrensin: el güvenli bölgenin ortasında
            val cx = (0.02f + maxOf(0f, -dx.min()) + 0.98f - maxOf(0f, dx.max())) / 2
            val cy = (0.02f + maxOf(0f, -dy.min()) + 0.98f - maxOf(0f, dy.max())) / 2
            feed(cx, cy, 120)
            val box = p.active.box()
            var worst = 1f
            for ((vx, vy) in targets) {
                // Ham (aynalanmamış) parmak konumu: aynalanmış bölge koordinatından çevir
                val mxT = ActiveArea.inverse(vx, box[0], box[2]); val myT = ActiveArea.inverse(vy, box[1], box[3])
                val rx = 1f - mxT
                // Elin bütün noktaları kadrajda mı?
                val xs = FloatArray(21) { rx + dx[it] }; val ys = FloatArray(21) { myT + dy[it] }
                val minIn = minOf(xs.min(), 1f - xs.max(), ys.min(), 1f - ys.max())
                worst = minOf(worst, minIn)
                assertTrue("$label: hedef ($vx,$vy) → el kadrajdan taşıyor ($minIn)", minIn >= 0.005f)
                // Gerçekten oraya git (yumuşatıcı otursun) ve imleç kenara ulaşsın
                val pos = feed(rx, myT, 60)
                if (vx == 0f) assertTrue("$label ($vx,$vy) x=${pos[0]}", pos[0] <= 2f)
                if (vx == 1f) assertTrue("$label ($vx,$vy) x=${pos[0]}", pos[0] >= W - 3f)
                if (vy == 0f) assertTrue("$label ($vx,$vy) y=${pos[1]}", pos[1] <= 2f)
                if (vy == 1f) assertTrue("$label ($vx,$vy) y=${pos[1]}", pos[1] >= H - 3f)
                feed(cx, cy, 30)
            }
            // Eski eşleme (kameranın %6–%94'ü = tüm ekran): kenarlarda el ne kadar taşıyordu?
            var oldWorst = 1f
            for ((vx, vy) in targets) {
                val rx = 1f - (0.06f + vx * 0.88f); val ry = 0.06f + vy * 0.88f
                oldWorst = minOf(oldWorst, minOf((0 until 21).minOf { rx + dx[it] }, 1f - (0 until 21).maxOf { rx + dx[it] }, (0 until 21).minOf { ry + dy[it] }, 1f - (0 until 21).maxOf { ry + dy[it] }))
            }
            println("$label: bölge x ${"%.2f".format(box[0])}–${"%.2f".format(box[2])}, y ${"%.2f".format(box[1])}–${"%.2f".format(box[3])} | yeni: en kötü kenar payı ${"%.3f".format(worst)} (kadrajda) | eski: ${"%.3f".format(oldWorst)} (${if (oldWorst < 0) "el kadrajdan taşıyordu" else "kadrajda"})")
        }
    }

    @Test fun pinchDoesNotShiftArea() {
        val p = HandPointer(HandPointerMode.FINGER, PX_MM)
        var t = 0L
        repeat(90) { p.update(t, 0.45f, 0.35f, W, H, false, true, 0.5625f, FloatArray(21) { 0.45f + DX[it] }, FloatArray(21) { 0.35f + DY[it] }); t += 33 }
        val before = p.active.box()
        // Çimdik: parmaklar toplanır (uzanım değişir) ama donukken öğrenilmez
        repeat(30) { p.update(t, 0.45f, 0.35f, W, H, true, true, 0.5625f, FloatArray(21) { 0.45f + DX[it] * 0.4f }, FloatArray(21) { 0.35f + DY[it] * 0.4f }); t += 33 }
        assertEquals(before.toList(), p.active.box().toList())
    }
}
