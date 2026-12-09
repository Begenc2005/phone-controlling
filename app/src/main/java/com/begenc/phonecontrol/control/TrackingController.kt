package com.begenc.phonecontrol.control

import com.begenc.phonecontrol.core.BlinkState
import com.begenc.phonecontrol.core.CursorMapper
import com.begenc.phonecontrol.core.EyeGestureMachine
import com.begenc.phonecontrol.core.EyeProfile
import com.begenc.phonecontrol.core.FaceVerifier
import com.begenc.phonecontrol.core.GazeModel
import com.begenc.phonecontrol.core.GestureConfig
import com.begenc.phonecontrol.core.GestureEvent
import com.begenc.phonecontrol.core.PinchVolume
import com.begenc.phonecontrol.data.AppSettings
import com.begenc.phonecontrol.data.BlinkAction
import com.begenc.phonecontrol.vision.FrameResult

/** Kontrolcünün dış dünyaya etkileri (servis tarafından uygulanır). */
interface Actuator {
    fun screenSize(): IntArray
    fun cursor(x: Float, y: Float, state: CursorState, progress: Float)
    fun hideCursor()
    fun tap(x: Float, y: Float)
    fun dragStart(x: Float, y: Float)
    fun dragMove(x: Float, y: Float)
    fun dragEnd(x: Float, y: Float)
    fun action(a: BlinkAction, x: Float, y: Float)
    fun volume(direction: Int)
    fun haptic(strong: Boolean)
    fun requestEmbedding()
    fun status(text: String)
}

/**
 * Her kamera karesinde: yüz doğrulama → göz durumu → imleç konumu → jestler → ses jesti.
 * Yalnızca kamera iş parçacığından çağrılır ([paused] hariç).
 */
class TrackingController(
    private val eye: EyeProfile,
    gaze: GazeModel,
    private val enrolled: List<FloatArray>?,
    settings: AppSettings,
    private val out: Actuator,
) {
    private val mapper = CursorMapper(gaze)
    private val blink = BlinkState(eye)
    private val machine = EyeGestureMachine()
    private val pinch = PinchVolume()
    private val verifier = enrolled?.let { FaceVerifier(it, settings.faceThreshold) }
    private var settings = settings
    @Volatile var paused = false
    private var noFaceFrames = 0
    private var lastEmbedRequest = 0L
    private var lastStatus = ""

    init { applySettings(settings) }

    fun applySettings(s: AppSettings) {
        settings = s
        mapper.gain = s.gain.toDouble()
        mapper.setSmoothing(s.smoothing)
        machine.cfg = GestureConfig(
            minWinkMs = s.minWinkMs.toLong(),
            holdMs = s.holdMs.toLong(),
            bothMinMs = s.bothMinMs.toLong(),
            bothLongMs = s.bothLongMs.toLong(),
        )
        verifier?.threshold = s.faceThreshold
    }

    private val faceLockActive get() = settings.faceLock && verifier != null

    fun onFrame(r: FrameResult) {
        val t = r.tMs
        val face = r.face
        if (face == null) {
            if (++noFaceFrames == 8) {
                endDragIfAny()
                machine.reset(); blink.reset(); pinch.reset(); mapper.reset()
                verifier?.invalidate()
                out.hideCursor()
                status("Yüz görünmüyor")
            }
            return
        }
        noFaceFrames = 0

        // --- Yüz doğrulama ---
        if (verifier != null) {
            r.embedding?.let { verifier.update(it) }
            val interval = if (verifier.verified) 1500L else 350L
            if (settings.faceLock && t - lastEmbedRequest > interval) { lastEmbedRequest = t; out.requestEmbedding() }
        }
        val screen = out.screenSize()
        if (faceLockActive && !verifier!!.verified) {
            endDragIfAny()
            machine.reset()
            out.hideCursor()
            status("Kayıtlı yüz bekleniyor")
            return
        }

        // --- Gözler ve imleç ---
        blink.update(face)
        val pos = if (!blink.rightClosing) {
            mapper.update(face.gazeFeatures(eye.rightEyeIsMeshRight), t, screen[0], screen[1])
        } else floatArrayOf(mapper.x, mapper.y) // sağ göz kapanıyor: imleci dondur

        val events = machine.update(t, blink.leftClosed, blink.rightClosed, pos[0], pos[1])
        for (e in events) handle(e, pos)

        val state = when {
            paused -> CursorState.PAUSED
            machine.phase == EyeGestureMachine.Phase.DRAGGING -> CursorState.DRAGGING
            machine.phase == EyeGestureMachine.Phase.LEFT_PENDING -> CursorState.PRESSING
            else -> CursorState.NORMAL
        }
        out.cursor(pos[0], pos[1], state, machine.holdProgress(t))
        status(if (paused) "Duraklatıldı (iki gözü uzun kapat → devam)" else "Aktif")

        // --- El: çimdik ile ses ---
        if (settings.volumeGesture && !paused) {
            val dir = pinch.update(t, r.hand)
            if (dir != 0) out.volume(dir)
        }
    }

    private fun handle(e: GestureEvent, pos: FloatArray) {
        when (e) {
            GestureEvent.BothShort -> runAction(settings.bothShortAction, pos)
            GestureEvent.BothLong -> runAction(settings.bothLongAction, pos)
            else -> if (!paused) when (e) {
                is GestureEvent.Tap -> { out.tap(e.x, e.y); out.haptic(false) }
                is GestureEvent.DragStart -> { out.dragStart(e.x, e.y); out.haptic(true) }
                is GestureEvent.DragMove -> out.dragMove(e.x, e.y)
                is GestureEvent.DragEnd -> { out.dragEnd(e.x, e.y); out.haptic(false) }
                else -> Unit
            }
        }
    }

    private fun runAction(a: BlinkAction, pos: FloatArray) {
        if (a == BlinkAction.NONE) return
        if (a == BlinkAction.TOGGLE_PAUSE) {
            paused = !paused
            if (paused) endDragIfAny()
            out.haptic(true)
            return
        }
        if (paused) return
        out.action(a, pos[0], pos[1])
        out.haptic(false)
    }

    private fun endDragIfAny() {
        if (machine.phase == EyeGestureMachine.Phase.DRAGGING) out.dragEnd(mapper.x, mapper.y)
    }

    private fun status(s: String) {
        if (s != lastStatus) { lastStatus = s; out.status(s) }
    }
}
