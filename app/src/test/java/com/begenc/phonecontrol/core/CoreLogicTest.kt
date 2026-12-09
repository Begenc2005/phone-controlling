package com.begenc.phonecontrol.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class EyeGestureMachineTest {
    private val cfg = GestureConfig(minWinkMs = 180, holdMs = 600, bothMinMs = 450, bothLongMs = 1500, bothSyncMs = 200, lookbackMs = 150)

    /** Her 33 ms'de bir kare üretir. */
    private fun run(m: EyeGestureMachine, from: Long, to: Long, left: Boolean, right: Boolean, x: (Long) -> Float = { 100f }, y: Float = 200f): List<GestureEvent> {
        val out = mutableListOf<GestureEvent>()
        var t = from
        while (t < to) { out += m.update(t, left, right, x(t), y); t += 33 }
        return out
    }

    @Test fun shortLeftWinkTapsAtPositionBeforeClosing() {
        val m = EyeGestureMachine(cfg)
        run(m, 0, 1000, false, false, x = { 300f })
        val e = run(m, 1000, 1300, true, false, x = { 900f }) + run(m, 1300, 1400, false, false)
        val taps = e.filterIsInstance<GestureEvent.Tap>()
        assertEquals(1, taps.size)
        assertEquals(300f, taps[0].x, 0.1f) // kapanma sırasındaki kaymadan etkilenmez
        assertTrue(e.none { it is GestureEvent.DragStart })
    }

    @Test fun naturalBlinkIsIgnored() {
        val m = EyeGestureMachine(cfg)
        run(m, 0, 500, false, false)
        val e = run(m, 500, 650, true, true) + run(m, 650, 900, false, false)
        assertTrue(e.isEmpty())
    }

    @Test fun veryShortLeftTwitchIsIgnored() {
        val m = EyeGestureMachine(cfg)
        run(m, 0, 500, false, false)
        val e = run(m, 500, 600, true, false) + run(m, 600, 800, false, false)
        assertTrue(e.isEmpty())
    }

    @Test fun leftEyeHeldThenMovedDrags() {
        val m = EyeGestureMachine(cfg)
        run(m, 0, 500, false, false, x = { 100f })
        val e = run(m, 500, 2000, true, false, x = { t -> if (t < 1200) 100f else 100f + (t - 1200) / 2f }) +
            run(m, 2000, 2100, false, false, x = { 500f })
        assertEquals(1, e.count { it is GestureEvent.DragStart })
        assertTrue(e.count { it is GestureEvent.DragMove } > 10)
        val end = e.filterIsInstance<GestureEvent.DragEnd>().single()
        assertTrue(end.x > 400f)
        assertTrue(e.none { it is GestureEvent.Tap })
    }

    @Test fun rightBlinkDuringDragFreezesButKeepsDragging() {
        val m = EyeGestureMachine(cfg)
        run(m, 0, 300, false, false)
        run(m, 300, 1100, true, false)
        val e = run(m, 1100, 1250, true, true, x = { 9999f })
        assertTrue(e.isEmpty())
        assertEquals(EyeGestureMachine.Phase.DRAGGING, m.phase)
    }

    @Test fun bothEyesShortAndLong() {
        val m = EyeGestureMachine(cfg)
        run(m, 0, 300, false, false)
        var e = run(m, 300, 1000, true, true) + run(m, 1000, 1200, false, false)
        assertEquals(listOf(GestureEvent.BothShort), e)
        e = run(m, 1200, 3000, true, true) + run(m, 3000, 3200, false, false)
        assertEquals(listOf(GestureEvent.BothLong), e)
    }

    @Test fun leftThenRightQuicklyCountsAsBoth() {
        val m = EyeGestureMachine(cfg)
        run(m, 0, 300, false, false)
        val e = run(m, 300, 400, true, false) + run(m, 400, 1100, true, true) + run(m, 1100, 1150, true, false) + run(m, 1150, 1300, false, false)
        assertEquals(listOf(GestureEvent.BothShort), e)
    }
}

class GazeModelTest {
    @Test fun recoversLinearMapping() {
        val rnd = Random(1)
        val feats = mutableListOf<DoubleArray>(); val targets = mutableListOf<DoubleArray>()
        repeat(200) {
            val f = doubleArrayOf(rnd.nextDouble(-0.15, 0.15), rnd.nextDouble(-0.06, 0.06), rnd.nextDouble(-0.2, 0.2), rnd.nextDouble(0.4, 0.7))
            feats += f
            targets += doubleArrayOf(540 + 3000 * f[0] + 1500 * f[2], 1200 + 9000 * f[1] + 2500 * (f[3] - 0.55))
        }
        val m = GazeModel.fit(feats, targets, 1080, 2400)
        val p = m.predict(doubleArrayOf(0.1, 0.02, -0.1, 0.6))
        assertEquals(540 + 300 - 150.0, p[0], 15.0)
        assertEquals(1200 + 180 + 125.0, p[1], 15.0)
        val back = GazeModel.deserialize(m.serialize())
        assertNotNull(back)
        assertEquals(p[0], back!!.predict(doubleArrayOf(0.1, 0.02, -0.1, 0.6))[0], 1e-6)
    }

    @Test fun solveSmallSystem() {
        val x = GazeModel.solve(arrayOf(doubleArrayOf(2.0, 1.0), doubleArrayOf(1.0, 3.0)), doubleArrayOf(3.0, 5.0))
        assertEquals(0.8, x[0], 1e-9); assertEquals(1.4, x[1], 1e-9)
    }
}

class PinchVolumeTest {
    @Test fun pinchAndPullDownLowersVolume() {
        val p = PinchVolume()
        var t = 0L
        val out = mutableListOf<Int>()
        repeat(3) { out += p.update(t, HandObs(0.15f, 0.5f)); t += 50 }
        var y = 0.5f
        repeat(20) { y += 0.02f; out += p.update(t, HandObs(0.15f, y)); t += 100 }
        assertTrue(out.count { it == -1 } >= 5)
        assertTrue(out.none { it == 1 })
    }

    @Test fun openHandDoesNothing() {
        val p = PinchVolume()
        var y = 0.2f
        val out = (0 until 20).map { y += 0.05f; p.update(it * 100L, HandObs(0.9f, y)) }
        assertTrue(out.all { it == 0 })
        assertFalse(p.pinched)
    }

    @Test fun pullUpRaisesVolume() {
        val p = PinchVolume()
        var t = 0L
        repeat(3) { p.update(t, HandObs(0.1f, 0.6f)); t += 50 }
        var y = 0.6f
        val out = (0 until 10).map { y -= 0.03f; t += 100; p.update(t, HandObs(0.1f, y)) }
        assertTrue(out.count { it == 1 } >= 3)
    }
}

class EyeCalibrationTest {
    private fun s(l: Float, r: Float, earR: Float, earL: Float) = EyeCalibrationSample(l, r, earR, earL)

    @Test fun detectsMirroredMapping() {
        // Kullanıcının sol gözü MediaPipe'in "Right" blendshape'i ve mesh-sağ landmark'larıyla görünüyor
        val res = EyeCalibration.compute(
            open = s(0.05f, 0.06f, 0.30f, 0.31f),
            leftWink = s(0.35f, 0.85f, 0.08f, 0.25f),
            both = s(0.9f, 0.92f, 0.07f, 0.08f),
        )
        val p = res.profile!!
        assertFalse(p.leftIsMpLeft)
        assertFalse(p.rightEyeIsMeshRight)
        assertTrue(p.thrL in 0.06f..0.85f)
        assertTrue(p.thrR > 0.35f) // kırpma sırasında sağ gözün kısılmasından yüksek
    }

    @Test fun failsWhenLeftNotClosed() {
        val res = EyeCalibration.compute(s(0.05f, 0.05f, 0.3f, 0.3f), s(0.1f, 0.1f, 0.3f, 0.3f), s(0.9f, 0.9f, 0.1f, 0.1f))
        assertTrue(res.profile == null && res.error != null)
    }
}
