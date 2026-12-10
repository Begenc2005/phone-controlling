package com.begenc.phonecontrol.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot
import kotlin.random.Random

class EyeGestureMachineTest {
    private val cfg = GestureConfig(minWinkMs = 160, holdMs = 650, bothMinMs = 450, bothLongMs = 1500, bothSyncMs = 220)

    private fun run(m: EyeGestureMachine, from: Long, to: Long, l: Boolean, r: Boolean, x: (Long) -> Float = { 100f }): List<GestureEvent> {
        val out = mutableListOf<GestureEvent>()
        var t = from
        while (t < to) { val xx = x(t); out += m.update(t, l, r, floatArrayOf(300f, 200f), xx, 200f); t += 33 }
        return out
    }

    @Test fun shortWinkTapsAtAnchor() {
        val m = EyeGestureMachine(cfg)
        run(m, 0, 500, false, false)
        val e = run(m, 500, 800, true, false, { 999f }) + run(m, 800, 900, false, false)
        assertEquals(listOf(GestureEvent.Tap(300f, 200f)), e)
    }

    @Test fun naturalBlinkIgnored() {
        val m = EyeGestureMachine(cfg)
        val e = run(m, 0, 300, false, false) + run(m, 300, 500, true, true) + run(m, 500, 700, false, false)
        assertTrue(e.isEmpty())
    }

    @Test fun asymmetricNaturalBlinkIgnored() {
        val m = EyeGestureMachine(cfg)
        val e = run(m, 0, 300, false, false) + run(m, 300, 340, true, false) + run(m, 340, 520, true, true) +
            run(m, 520, 560, true, false) + run(m, 560, 700, false, false)
        assertTrue(e.isEmpty())
    }

    @Test fun holdDrags() {
        val m = EyeGestureMachine(cfg)
        run(m, 0, 300, false, false)
        val e = run(m, 300, 2000, true, false, { t -> 100f + t / 10f }) + run(m, 2000, 2100, false, false, { 500f })
        assertEquals(1, e.count { it is GestureEvent.DragStart })
        assertTrue(e.count { it is GestureEvent.DragMove } > 20)
        assertEquals(500f, e.filterIsInstance<GestureEvent.DragEnd>().single().x)
    }

    @Test fun bothShortAndLong() {
        val m = EyeGestureMachine(cfg)
        run(m, 0, 300, false, false)
        assertEquals(listOf(GestureEvent.BothShort), run(m, 300, 1000, true, true) + run(m, 1000, 1200, false, false))
        assertEquals(listOf(GestureEvent.BothLong), run(m, 1200, 3000, true, true) + run(m, 3000, 3200, false, false))
    }
}

class EyeStateTest {
    private val p = EyeProfile(true, true, openL = 0.1f, slopeL = 0.3f, closedL = 0.8f, openR = 0.1f, slopeR = 0.3f, closedR = 0.85f, squintR = 0.35f)

    private fun face(l: Float, r: Float) = FaceObs(10, 10, FloatArray(478), FloatArray(478), l, r, null)

    @Test fun lookingDownIsNotABlink() {
        val s = EyeState(p)
        // Aşağı bakarken taban 0.25'e çıkar; 0.4 puanı kapanma değil
        s.update(face(0.4f, 0.4f), 1f)
        assertFalse(s.leftClosed); assertFalse(s.rightClosed)
        s.update(face(0.4f, 0.4f), 0f)
        assertFalse(s.leftClosed)
    }

    @Test fun winkSquintDoesNotCloseRight() {
        val s = EyeState(p)
        s.update(face(0.8f, 0.4f), 0.5f)
        assertTrue(s.leftClosed); assertFalse(s.rightClosed)
        s.update(face(0.85f, 0.85f), 0.5f)
        assertTrue(s.rightClosed)
    }
}

class EyeCalibrationTest {
    private fun s(l: Float, r: Float, earR: Float, earL: Float) = EyeSample(l, r, earR, earL)

    @Test fun detectsMirroredMapping() {
        val res = EyeCalibration.compute(
            open = s(0.05f, 0.06f, 0.30f, 0.31f),
            wink = s(0.35f, 0.85f, 0.08f, 0.25f),
            both = s(0.9f, 0.92f, 0.07f, 0.08f),
        )
        val p = res.profile!!
        assertFalse(p.leftIsMpLeft)
        assertFalse(p.rightIsMeshRight)
        assertEquals(0.35f, p.squintR, 1e-6f)
    }

    @Test fun failsWhenLeftNotClosed() {
        val res = EyeCalibration.compute(s(0.05f, 0.05f, 0.3f, 0.3f), s(0.1f, 0.1f, 0.3f, 0.3f), s(0.9f, 0.9f, 0.1f, 0.1f))
        assertEquals(EyeCalibration.Error.LEFT_NOT_CLOSED, res.error)
    }

    @Test fun slopes() {
        val ys = listOf(0f, 0.5f, 1f, 0f, 0.5f, 1f)
        val sl = EyeCalibration.slopes(ys, listOf(0.05f, 0.15f, 0.25f, 0.05f, 0.15f, 0.25f), listOf(0.1f, 0.1f, 0.1f, 0.1f, 0.1f, 0.1f))
        assertEquals(0.2f, sl[0], 1e-4f); assertEquals(0f, sl[1], 1e-4f)
    }
}

class GazeCalibrationTest {
    private val W = 1080; private val H = 2400

    /** Sentetik gerçek: ekran = f(göz, baş) + doğrusal olmayan küçük terim; iris gürültüsü ölçülen düzeyde. */
    private fun synth(seed: Int, noise: Double = 0.0025): Pair<List<CalibPoint>, (GazeRaw) -> DoubleArray> {
        val r = Random(seed)
        fun truth(g: GazeRaw): DoubleArray {
            val ex = (g.rx + g.lx) / 2; val ey = (g.ry + g.ly) / 2
            return doubleArrayOf(W / 2 + 22000 * ex + 3000 * g.fx + 25 * g.tx, H / 2 + 26000 * ey - 4000 * g.fy + 30 * g.ty + 40000 * ey * ey)
        }
        // Hedeften ters çözüm: baş hafif rastgele, göz geri kalanını sağlar
        fun gen(txT: Double, tyT: Double): GazeRaw {
            val fx = r.nextDouble(-0.04, 0.04); val fy = r.nextDouble(-0.04, 0.04)
            val hx = r.nextDouble(-2.0, 2.0); val hy = r.nextDouble(-2.0, 2.0)
            val ex = (txT - W / 2 - 3000 * fx - 25 * hx) / 22000
            var ey = 0.0
            repeat(20) { ey = (tyT - H / 2 + 4000 * fy - 30 * hy - 40000 * ey * ey) / 26000 }
            return GazeRaw(ex, ey, ex, ey, fx, fy, hx, hy, 30.0)
        }
        fun noisy(g: GazeRaw) = g.copy(
            rx = g.rx + r.nextDouble(-1.0, 1.0) * noise * 1.7, ry = g.ry + r.nextDouble(-1.0, 1.0) * noise * 2.0,
            lx = g.lx + r.nextDouble(-1.0, 1.0) * noise * 1.7, ly = g.ly + r.nextDouble(-1.0, 1.0) * noise * 2.0,
        )
        val pts = ArrayList<CalibPoint>()
        for (gy in 0 until 5) for (gx in 0 until 3) {
            val tx = 80.0 + gx * (W - 160) / 2.0; val ty = 120.0 + gy * (H - 240) / 4.0
            val base = gen(tx, ty)
            val samples = List(24) { noisy(base) }.toMutableList()
            samples[3] = samples[3].copy(ry = samples[3].ry + 0.05) // kırpma artefaktı
            pts += CalibPoint(tx, ty, samples)
        }
        return pts to ::truth
    }

    @Test fun fitsAccuratelyAndGeneralizes() {
        val (pts, truth) = synth(1)
        val cal = GazeCalibration.fit(pts, true, W, H)
        // Yeni rastgele noktalar (gürültüsüz) üzerinde hata
        val r = Random(9)
        var err = 0.0
        repeat(50) {
            val g = GazeRaw(r.nextDouble(-0.02, 0.02), r.nextDouble(-0.035, 0.035), 0.0, 0.0, r.nextDouble(-0.03, 0.03), r.nextDouble(-0.03, 0.03), 0.0, 0.0, 30.0)
                .let { it.copy(lx = it.rx, ly = it.ry) }
            val p = cal.predict(g, false); val t = truth(g)
            err += hypot(p[0] - t[0], p[1] - t[1])
        }
        err /= 50
        println("Kalibrasyon: CV %.1f px, test %.1f px, gürültü %s".format(cal.cvErrorPx, err, cal.noiseBoth.joinToString { "%.0f".format(it) }))
        assertTrue(err < 60) // < ~4 mm
        assertTrue(cal.cvErrorPx < 80)
        val back = GazeCalibration.decode(cal.encode())!!
        assertEquals(cal.predict(pts[0].samples[0], false)[0], back.predict(pts[0].samples[0], false)[0], 1e-6)
    }

    @Test fun affineCorrection() {
        val a = Affine2D(1.05, 0.02, -30.0, -0.01, 0.97, 55.0)
        val src = listOf(doubleArrayOf(100.0, 100.0), doubleArrayOf(900.0, 120.0), doubleArrayOf(500.0, 1200.0), doubleArrayOf(120.0, 2200.0), doubleArrayOf(950.0, 2250.0))
        val dst = src.map { a.apply(it.clone()) }
        val fit = Affine2D.fit(src, dst)
        assertEquals(a.a, fit.a, 1e-6); assertEquals(a.f, fit.f, 1e-4)
        val composed = fit.after(Affine2D(1.0, 0.0, 10.0, 0.0, 1.0, 0.0))
        assertEquals(a.apply(doubleArrayOf(110.0, 50.0))[0], composed.apply(doubleArrayOf(100.0, 50.0))[0], 1e-6)
    }
}

class HandTest {
    private val profile = HandProfile(0.09f, 0.015f, 0.10f, 0.017f, Affine2D.IDENTITY, 1080, 2400)

    private fun hand(idx: Float, mid: Float): HandObs {
        val w = FloatArray(63)
        // bilek 0 orijinde, parmaklar +y yönünde açık
        fun set(i: Int, x: Float, y: Float) { w[i * 3] = x; w[i * 3 + 1] = y }
        for (f in 0 until 5) for (j in 1..4) set(f * 4 + j, (f - 2) * 0.02f, j * 0.025f)
        set(4, 0f, 0f)
        set(8, 0f, idx); set(12, 0f, mid)
        // başparmak ucu (4) ile parmak uçları arası mesafe = idx/mid olacak şekilde
        return HandObs(FloatArray(42), w)
    }

    @Test fun pinchSelectsCorrectFinger() {
        val d = PinchDetector(profile)
        repeat(3) { d.update(hand(0.012f, 0.1f)) }
        assertTrue(d.idx); assertFalse(d.mid)
        repeat(3) { d.update(hand(0.1f, 0.012f)) }
        assertFalse(d.idx); assertTrue(d.mid)
        repeat(3) { d.update(hand(0.1f, 0.1f)) }
        assertFalse(d.idx || d.mid)
    }

    @Test fun tapDragVolumePose() {
        val m = HandGestureMachine(pxPerMm = 16f)
        val a = floatArrayOf(50f, 60f)
        var t = 0L
        fun step(click: Boolean, vol: Boolean, p: HandPose = HandPose.OPEN, x: Float = 50f, palmY: Float = 0.5f) =
            m.update(t, click, vol, p, a, x, 60f, palmY).also { t += 33 }
        step(false, false)
        val tap = (0 until 4).flatMap { step(true, false) } + step(false, false)
        assertEquals(listOf(HandEvent.Tap(50f, 60f)), tap)
        val drag = (0 until 20).flatMap { step(true, false, x = 50f + it * 20) } + step(false, false, x = 450f)
        assertEquals(1, drag.count { it is HandEvent.DragStart })
        assertTrue(drag.last() is HandEvent.DragEnd)
        var y = 0.5f
        val vol = (0 until 10).flatMap { y += 0.02f; step(false, true, palmY = y) } + step(false, false)
        assertTrue(vol.count { it == HandEvent.Volume(-1) } >= 3)
        val pose = (0 until 25).flatMap { step(false, false, HandPose.FIST) }
        assertEquals(listOf(HandEvent.PoseAction(HandPose.FIST)), pose)
    }

    @Test fun profileEncode() {
        assertNotNull(HandProfile.decode(profile.encode()))
        assertNull(HandProfile.build(0.03f, 0.02f, 0.1f, 0.02f, Affine2D.IDENTITY, 1, 1))
    }
}

class MiscTest {
    @Test fun rotation() {
        assertEquals(listOf(200f, 1080f - 100f), ScreenRotation.toDisplay(100f, 200f, 1080, 2400, 1).toList())
        assertEquals(listOf(2400f - 200f, 100f), ScreenRotation.toDisplay(100f, 200f, 1080, 2400, 3).toList())
    }

    @Test fun faceVerifierLocksAfterTwoFails() {
        val e = l2normalize(floatArrayOf(1f, 0f, 0f))
        val v = FaceVerifier(listOf(e), 0.5f)
        assertTrue(v.update(e))
        val other = l2normalize(floatArrayOf(0f, 1f, 0f))
        assertTrue(v.update(other)); assertFalse(v.update(other))
    }

    @Test fun poseMatrixLayout() {
        val rowMajor = floatArrayOf(1f, 0f, 0f, 2f, 0f, 1f, 0f, 3f, 0f, 0f, 1f, -50f, 0f, 0f, 0f, 1f)
        val colMajor = FloatArray(16) { i -> rowMajor[(i % 4) * 4 + i / 4] }
        assertEquals(rowMajor.toList(), FaceObs.normalizePose(colMajor)!!.toList())
        assertEquals(rowMajor.toList(), FaceObs.normalizePose(rowMajor)!!.toList())
    }
}
