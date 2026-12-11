package com.begenc.phonecontrol.control

import com.begenc.phonecontrol.core.EyeGestureMachine
import com.begenc.phonecontrol.core.EyeProfile
import com.begenc.phonecontrol.core.EyeState
import com.begenc.phonecontrol.core.FaceObs
import com.begenc.phonecontrol.core.FaceVerifier
import com.begenc.phonecontrol.core.FixationFilter
import com.begenc.phonecontrol.core.GazeCalibration
import com.begenc.phonecontrol.core.GestureConfig
import com.begenc.phonecontrol.core.GestureEvent
import com.begenc.phonecontrol.core.HandConfig
import com.begenc.phonecontrol.core.HandEvent
import com.begenc.phonecontrol.core.HandGestureMachine
import com.begenc.phonecontrol.core.HandPose
import com.begenc.phonecontrol.core.HandProfile
import com.begenc.phonecontrol.core.Hud
import com.begenc.phonecontrol.core.GazeJoystick
import com.begenc.phonecontrol.core.HandPointer
import com.begenc.phonecontrol.core.OneEuroFilter
import com.begenc.phonecontrol.core.PinchDetector
import com.begenc.phonecontrol.core.PointerSmoother
import com.begenc.phonecontrol.core.PositionHistory
import com.begenc.phonecontrol.data.Action
import com.begenc.phonecontrol.data.AppSettings
import com.begenc.phonecontrol.data.EyeMode
import com.begenc.phonecontrol.data.PointerSource
import com.begenc.phonecontrol.vision.FrameResult

enum class CursorState { NORMAL, PRESSING, DRAGGING, PAUSED }

enum class Status { STARTING, ACTIVE, PAUSED, NO_FACE, NO_HAND, WRONG_FACE, NEEDS_SETUP }

/**
 * Kontrolcülerin dış dünyaya etkileri. Koordinatlar DOĞAL (dik) yönelimdeki ekran pikselleridir;
 * döndürme uygulaması gerçek ekrana çizerken yapılır.
 */
interface Actuator {
    /** Doğal yönelimde ekran genişliği/yüksekliği (piksel). */
    fun screenSize(): IntArray
    fun pxPerMm(): Float
    fun cursor(x: Float, y: Float, state: CursorState, progress: Float)
    /** Köşe göstergesi (izlenen nokta + bölgeler); null = gizle */
    fun hud(h: Hud?)
    fun hideCursor()
    fun tap(x: Float, y: Float)
    fun dragStart(x: Float, y: Float)
    fun dragMove(x: Float, y: Float)
    fun dragEnd(x: Float, y: Float)
    fun action(a: Action, x: Float, y: Float)
    fun volume(direction: Int)
    fun feedback(strong: Boolean)
    fun requestEmbedding()
    fun status(s: Status)
}

interface ModeController {
    var paused: Boolean
    fun onFrame(r: FrameResult)
    fun applySettings(s: AppSettings)
}

/** Yüz kilidi: yalnızca kayıtlı yüz görünürken kontrol açık. */
class FaceGate(enrolled: List<FloatArray>?, private var enabled: Boolean, threshold: Float, private val out: Actuator) {
    private val verifier = enrolled?.let { FaceVerifier(it, threshold) }
    private var lastRequest = 0L
    private var lastFaceSeen = 0L

    fun apply(s: AppSettings) { enabled = s.faceLock; verifier?.threshold = s.faceThreshold }

    /** @return kontrol izinli mi */
    fun update(r: FrameResult): Boolean {
        val v = verifier ?: return true
        if (!enabled) return true
        val t = r.tMs
        if (r.face != null) lastFaceSeen = t
        r.embedding?.let { v.update(it) }
        if (r.faceRan && r.face == null && t - lastFaceSeen > 2500) v.invalidate()
        val interval = if (v.verified) 1300L else 350L
        if (t - lastRequest > interval) { lastRequest = t; out.requestEmbedding() }
        return v.verified
    }

    fun faceSeenRecently(t: Long) = t - lastFaceSeen < 2500
}

/** Ortak eylem çalıştırıcı (duraklatma dahil). */
private fun runAction(a: Action, c: ModeController, out: Actuator, x: Float, y: Float, onPauseChanged: () -> Unit) {
    when (a) {
        Action.NONE -> Unit
        Action.TOGGLE_PAUSE -> { c.paused = !c.paused; out.feedback(true); onPauseChanged() }
        else -> if (!c.paused) { out.action(a, x, y); out.feedback(false) }
    }
}

// =====================================================================================
// GÖZ MODU
// =====================================================================================

class EyeController(
    private val profile: EyeProfile,
    private val cal: GazeCalibration?,
    enrolled: List<FloatArray>?,
    settings: AppSettings,
    private val out: Actuator,
) : ModeController {
    private var s = settings
    override var paused = false
    private val gate = FaceGate(enrolled, settings.faceLock, settings.faceThreshold, out)
    private val eyes = EyeState(profile)
    private val machine = EyeGestureMachine()
    private val history = PositionHistory()
    private val pxPerMm = out.pxPerMm().toDouble()
    // Kalibrasyonda kişi kıpırdadıysa ölçülen gürültü abartılı çıkar → eşikler büyür ve imleç yapışır.
    // Bu yüzden 1.5–5 mm arasına sınırlanır.
    private val fixation = FixationFilter(
        (cal?.noiseBoth?.get(0) ?: 60.0).coerceIn(1.5 * out.pxPerMm(), 5.0 * out.pxPerMm()),
        (cal?.noiseBoth?.get(1) ?: 80.0).coerceIn(1.5 * out.pxPerMm(), 5.0 * out.pxPerMm()),
    )
    private val joy = GazeJoystick(out.pxPerMm())
    private val headX = OneEuroFilter(1.2, 30.0); private val headY = OneEuroFilter(1.2, 30.0)
    private val headPointer = PointerSmoother(pxPerMm)
    private var headRef: DoubleArray? = null
    private var neutral: DoubleArray? = null
    private val neutralAcc = ArrayList<DoubleArray>()
    private var rightOffX = 0.0; private var rightOffY = 0.0; private var rightOffInit = false
    private var cx = -1f; private var cy = -1f
    private var noFace = 0
    private val pb = DoubleArray(2); private val pr = DoubleArray(2)

    init { applySettings(settings) }

    override fun applySettings(s: AppSettings) {
        this.s = s
        gate.apply(s)
        machine.cfg = GestureConfig(
            minWinkMs = s.minWinkMs.toLong(), holdMs = s.holdMs.toLong(),
            bothMinMs = s.bothMinMs.toLong(), bothLongMs = s.bothLongMs.toLong(),
        )
        fixation.windowMs = (550 + 700 * s.eyeSmooth).toLong()
        val k = 0.85 + 0.35 * s.eyeStability
        fixation.bigThreshold = 3.6 * k; fixation.smallThreshold = 2.0 * k
        headPointer.minCutoff = 2.2 - 1.6 * s.eyeSmooth
        headPointer.beta = 0.02
        headPointer.leashMm = 0.3 + 0.8 * s.eyeStability
        joy.speedMmS = s.eyeJoySpeed
        joy.center = s.eyeJoyZone
    }

    /** Baş yönü (fx, fy) yumuşatılmış. */
    private fun head(t: Long, f: FaceObs): DoubleArray {
        val g = f.gazeRaw()
        return doubleArrayOf(headX.filter(g.fx, t), headY.filter(g.fy, t), g.tz)
    }

    fun recenter() { neutral = null; neutralAcc.clear() }

    override fun onFrame(r: FrameResult) {
        val t = r.tMs
        val face = r.face
        val allowed = gate.update(r)
        if (face == null) {
            if (++noFace == 6) { endDrag(); machine.reset(); eyes.reset(); fixation.reset(); out.hideCursor(); out.status(Status.NO_FACE) }
            return
        }
        noFace = 0
        if (!allowed) {
            endDrag(); machine.reset(); out.hideCursor()
            out.status(if (gate.faceSeenRecently(t)) Status.WRONG_FACE else Status.NO_FACE)
            return
        }
        val scr = out.screenSize()
        val w = scr[0].toFloat().coerceAtLeast(2f); val h = scr[1].toFloat().coerceAtLeast(2f)
        if (cx < 0) { cx = w / 2; cy = h / 2 }

        eyes.update(face, cy / h)
        val dragging = machine.phase == EyeGestureMachine.Phase.DRAGGING
        val freeze = if (dragging) eyes.rightMovingWink else eyes.leftMoving || eyes.rightMoving
        val hd = head(t, face)

        if (s.eyeMode == EyeMode.JOYSTICK && cal != null) {
            // Bakış yönü = hareket yönü. Göz kapanırken (tıklama/sürükleme başlangıcı) hareket durur.
            val g = face.gazeRaw()
            val sx = if (cal.screenW > 0) w / cal.screenW else 1f
            val sy = if (cal.screenH > 0) h / cal.screenH else 1f
            cal.predict(g, dragging, pb)
            val m = joy.update(t, (pb[0] * sx).toFloat(), (pb[1] * sy).toFloat(), w, h, freeze || machine.phase == EyeGestureMachine.Phase.LEFT_PENDING)
            cx = (cx + m[0]).coerceIn(0f, w - 1); cy = (cy + m[1]).coerceIn(0f, h - 1)
            if (!freeze) history.add(t, cx, cy)
            out.hud(if (s.showHud) joy.hud else null)
        } else if (!freeze) {
            if (s.pointerSource == PointerSource.GAZE && cal != null) {
                val g = face.gazeRaw()
                val sx = if (cal.screenW > 0) w / cal.screenW else 1f
                val sy = if (cal.screenH > 0) h / cal.screenH else 1f
                cal.predict(g, false, pb); cal.predict(g, true, pr)
                if (!dragging) {
                    val dx = pb[0] - pr[0]; val dy = pb[1] - pr[1]
                    if (!rightOffInit) { rightOffX = dx; rightOffY = dy; rightOffInit = true }
                    else { rightOffX += (dx - rightOffX) * 0.04; rightOffY += (dy - rightOffY) * 0.04 }
                }
                val rawX = (if (dragging) pr[0] + rightOffX else pb[0]) * sx
                val rawY = (if (dragging) pr[1] + rightOffY else pb[1]) * sy
                fixation.update(t, rawX, rawY)
                if (fixation.saccade || headRef == null) headRef = hd
                // Baş ile ince ayar: aynı noktaya bakarken başı hafifçe çevirmek imleci hassasça kaydırır
                val ref = headRef!!
                val mm = hd[2] * 10.0 // cm → mm
                val gain = s.headAssist * 1.1
                val nx = (-(hd[0] - ref[0]) * mm * gain).coerceIn(-22.0, 22.0)
                val ny = (-(hd[1] - ref[1]) * mm * gain).coerceIn(-22.0, 22.0)
                cx = (fixation.x + nx * pxPerMm).toFloat()
                cy = (fixation.y + ny * pxPerMm).toFloat()
            } else {
                // Baş ile işaretleme: nötr poza göre açı → ekran
                if (neutral == null) {
                    neutralAcc += hd
                    if (neutralAcc.size >= 12) neutral = doubleArrayOf(neutralAcc.map { it[0] }.average(), neutralAcc.map { it[1] }.average())
                    out.status(Status.STARTING)
                    return
                }
                val n = neutral!!
                val gx = (w / 2) / 0.17 * s.headSensitivity
                val gy = (h / 2) / 0.21 * s.headSensitivity
                headPointer.update(t, w / 2 - (hd[0] - n[0]) * gx, h / 2 - (hd[1] - n[1]) * gy)
                cx = headPointer.x.toFloat(); cy = headPointer.y.toFloat()
            }
            cx = cx.coerceIn(0f, w - 1); cy = cy.coerceIn(0f, h - 1)
            history.add(t, cx, cy)
        }

        if (s.eyeMode != EyeMode.JOYSTICK || cal == null) out.hud(null)
        val anchor = history.at(t - 90, cx, cy)
        for (e in machine.update(t, eyes.leftClosed, eyes.rightClosed, anchor, cx, cy)) handle(e)

        val state = when {
            paused -> CursorState.PAUSED
            machine.phase == EyeGestureMachine.Phase.DRAGGING -> CursorState.DRAGGING
            machine.phase == EyeGestureMachine.Phase.LEFT_PENDING -> CursorState.PRESSING
            else -> CursorState.NORMAL
        }
        val show = if (machine.phase == EyeGestureMachine.Phase.LEFT_PENDING) anchor else floatArrayOf(cx, cy)
        out.cursor(show[0], show[1], state, machine.holdProgress(t))
        out.status(if (paused) Status.PAUSED else Status.ACTIVE)
    }

    private fun handle(e: GestureEvent) {
        when (e) {
            GestureEvent.BothShort -> runAction(s.bothShort, this, out, cx, cy) { if (!paused) recenterIfHead() }
            GestureEvent.BothLong -> runAction(s.bothLong, this, out, cx, cy) { if (!paused) recenterIfHead() }
            else -> if (!paused) when (e) {
                is GestureEvent.Tap -> { out.tap(e.x, e.y); out.feedback(false) }
                is GestureEvent.DragStart -> { out.dragStart(e.x, e.y); out.feedback(true) }
                is GestureEvent.DragMove -> out.dragMove(e.x, e.y)
                is GestureEvent.DragEnd -> { out.dragEnd(e.x, e.y); out.feedback(false) }
                else -> Unit
            }
        }
    }

    private fun recenterIfHead() { if (s.pointerSource == PointerSource.HEAD) recenter() }

    private fun endDrag() { if (machine.phase == EyeGestureMachine.Phase.DRAGGING) out.dragEnd(cx, cy) }

    /** Test/kurulum ekranı için o anki göz kapanma düzeyleri. */
    fun closures() = floatArrayOf(eyes.closureL, eyes.closureR)
}

// =====================================================================================
// EL MODU
// =====================================================================================

class HandController(
    private val profile: HandProfile,
    enrolled: List<FloatArray>?,
    settings: AppSettings,
    private val out: Actuator,
) : ModeController {
    private var s = settings
    override var paused = false
    private val gate = FaceGate(enrolled, settings.faceLock, settings.faceThreshold, out)
    private val pinch = PinchDetector(profile)
    private val pxPerMm = out.pxPerMm()
    private val machine = HandGestureMachine(pxPerMm = pxPerMm)
    private val pointer = HandPointer(settings.handMode.pointer, pxPerMm)
    private val history = PositionHistory()
    private var cx = -1f; private var cy = -1f
    private var lost = 0
    private var approaching = false
    private var freezeStartT = -1L
    private var pressRefX = 0f; private var pressRefY = 0f
    private var lastPhase = HandGestureMachine.Phase.IDLE

    init { applySettings(settings) }

    override fun applySettings(s: AppSettings) {
        this.s = s
        gate.apply(s)
        machine.cfg = HandConfig(holdMs = s.pinchHoldMs.toLong())
        if (pointer.mode != s.handMode.pointer) { pointer.mode = s.handMode.pointer; pointer.reset() }
        pointer.mirror = s.handMirror
        pointer.area = s.handArea
        pointer.joySpeedMmS = s.handJoySpeed
        pointer.setSmoothing(s.handSmooth)
    }

    /** İzlenen nokta: parmak modlarında işaret parmağı ucu, avuç modlarında avuç merkezi. */
    private fun track(h: com.begenc.phonecontrol.core.HandObs): FloatArray = when (s.handMode.pointer) {
        com.begenc.phonecontrol.core.HandPointerMode.FINGER, com.begenc.phonecontrol.core.HandPointerMode.FINGER_GRID -> floatArrayOf(h.x(8), h.y(8))
        else -> floatArrayOf(h.palmX(), h.palmY())
    }

    override fun onFrame(r: FrameResult) {
        val t = r.tMs
        val allowed = gate.update(r)
        if (!allowed) {
            endAll(); out.hideCursor(); out.hud(null)
            out.status(if (gate.faceSeenRecently(t)) Status.WRONG_FACE else Status.NO_FACE)
            return
        }
        val hand = r.hand
        if (hand == null) {
            if (++lost == 5) { endAll(); pinch.reset(); pointer.reset(); out.hideCursor(); out.hud(null); out.status(Status.NO_HAND) }
            return
        }
        lost = 0
        pinch.update(hand)
        val scr = out.screenSize()
        val w = scr[0].toFloat().coerceAtLeast(2f); val h = scr[1].toFloat().coerceAtLeast(2f)

        val click = if (s.clickWithMiddle) pinch.mid else pinch.idx
        val vol = s.handVolume && (if (s.clickWithMiddle) pinch.idx else pinch.mid)
        val clickRatio = if (s.clickWithMiddle) pinch.ratioMid else pinch.ratioIdx
        val volRatio = if (s.clickWithMiddle) pinch.ratioIdx else pinch.ratioMid
        // Parmaklar birbirine YAKLAŞIRKEN (henüz değmeden) imleci dondur: çimdik eli kaydırsa da tıklama yerinde olur
        approaching = if (approaching) minOf(clickRatio, if (s.handVolume) volRatio else 1f) < 0.72f
        else minOf(clickRatio, if (s.handVolume) volRatio else 1f) < 0.6f
        val pose = if (click || vol || approaching) HandPose.OPEN else hand.pose()

        val phase = machine.phase
        val dragging = phase == HandGestureMachine.Phase.DRAG
        val frozen = !dragging && (approaching || machine.freezesCursor)
        if (frozen && freezeStartT < 0) freezeStartT = t
        if (!frozen) freezeStartT = -1
        val tp = track(hand)
        val imgAspect = if (r.imgH > 0) r.imgW.toFloat() / r.imgH else 0.5625f
        val hx = FloatArray(21) { hand.x(it) }; val hy = FloatArray(21) { hand.y(it) }
        val pos = pointer.update(
            t, tp[0], tp[1], w, h, frozen, decay = !dragging, imgAspect = imgAspect, handX = hx, handY = hy,
            learn = !frozen && !dragging && !approaching && !click && !vol,
        )
        cx = pos[0]; cy = pos[1]
        if (!frozen) history.add(t, cx, cy)
        // Basma anı: imlecin donmadan hemen önceki yeri
        val anchor = history.at(if (freezeStartT >= 0) freezeStartT - 1 else t - 120, cx, cy)
        // Basılıyken sürükleme eşiği için: elin basma anından beri ekranda karşılık gelen kayması
        if (phase != HandGestureMachine.Phase.PRESS) { pressRefX = pointer.targetX; pressRefY = pointer.targetY }
        val isAbs = s.handMode.pointer == com.begenc.phonecontrol.core.HandPointerMode.PALM || s.handMode.pointer == com.begenc.phonecontrol.core.HandPointerMode.FINGER
        val vx = if (isAbs && phase == HandGestureMachine.Phase.PRESS) anchor[0] + (pointer.targetX - pressRefX) else cx
        val vy = if (isAbs && phase == HandGestureMachine.Phase.PRESS) anchor[1] + (pointer.targetY - pressRefY) else cy
        for (e in machine.update(t, click, vol, pose, anchor, vx, vy, hand.palmY())) handle(e)
        lastPhase = phase

        val shown = if (frozen) (if (machine.freezesCursor) machine.anchor() else anchor) else floatArrayOf(cx, cy)
        val state = when {
            paused -> CursorState.PAUSED
            machine.phase == HandGestureMachine.Phase.DRAG -> CursorState.DRAGGING
            machine.phase == HandGestureMachine.Phase.PRESS || machine.phase == HandGestureMachine.Phase.POSE -> CursorState.PRESSING
            else -> CursorState.NORMAL
        }
        out.cursor(shown[0], shown[1], state, machine.pressProgress(t))
        out.hud(if (s.showHud) pointer.hud else null)
        out.status(if (paused) Status.PAUSED else Status.ACTIVE)
    }

    private fun handle(e: HandEvent) {
        if (e is HandEvent.PoseAction) {
            val a = if (e.pose == HandPose.FIST) s.fistAction else s.victoryAction
            val p = machine.anchor()
            runAction(a, this, out, p[0], p[1]) {}
            return
        }
        if (paused) return
        when (e) {
            is HandEvent.Tap -> { out.tap(e.x, e.y); out.feedback(false) }
            is HandEvent.DragStart -> { out.dragStart(e.x, e.y); out.feedback(true) }
            // Sürüklemede imleç ofsetle taşındığı için DragMove konumları zıplamaz
            is HandEvent.DragMove -> out.dragMove(cx, cy)
            is HandEvent.DragEnd -> { out.dragEnd(cx, cy); out.feedback(false) }
            is HandEvent.Volume -> out.volume(e.dir)
            is HandEvent.PoseAction -> Unit
        }
    }

    private fun endAll() {
        for (e in machine.lost(cx, cy)) if (e is HandEvent.DragEnd) out.dragEnd(e.x, e.y)
    }
}
