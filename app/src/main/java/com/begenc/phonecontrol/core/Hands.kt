package com.begenc.phonecontrol.core

import kotlin.math.hypot
import kotlin.math.max

/**
 * Kişiye özgü el profili.
 * Parmak mesafeleri metre cinsinden (MediaPipe 3B el koordinatları). [map]: avuç (normalize kamera) → ekran (doğal yönelim).
 * [clickWithMiddle]: tıklama başparmak+orta parmak (ses başparmak+işaret) ise true; tersi ise false.
 */
data class HandProfile(
    val openIdx: Float, val closedIdx: Float,
    val openMid: Float, val closedMid: Float,
    val map: Affine2D,
    val screenW: Int, val screenH: Int,
) {
    fun thrIdx(on: Boolean) = closedIdx + (openIdx - closedIdx) * (if (on) 0.38f else 0.58f)
    fun thrMid(on: Boolean) = closedMid + (openMid - closedMid) * (if (on) 0.38f else 0.58f)

    fun encode() = "$openIdx,$closedIdx,$openMid,$closedMid,$screenW,$screenH;${map.encode()}"

    companion object {
        /** Kalibrasyon yapılmamışsa: tipik yetişkin eli (metre). */
        val DEFAULT = HandProfile(0.085f, 0.018f, 0.095f, 0.02f, Affine2D.IDENTITY, 0, 0)

        fun decode(s: String?): HandProfile? = try {
            val (a, b) = s!!.split(";")
            val v = a.split(",")
            HandProfile(v[0].toFloat(), v[1].toFloat(), v[2].toFloat(), v[3].toFloat(), Affine2D.decode(b), v[4].toInt(), v[5].toInt())
        } catch (_: Exception) { null }

        /** Varsayılan/yetersiz ölçümler için makul alt sınırlarla profil oluştur. */
        fun build(openIdx: Float, closedIdx: Float, openMid: Float, closedMid: Float, map: Affine2D, w: Int, h: Int): HandProfile? {
            if (openIdx - closedIdx < 0.02f || openMid - closedMid < 0.02f) return null
            return HandProfile(openIdx, closedIdx, openMid, closedMid, map, w, h)
        }
    }
}

/** İki parmak çifti için histerezisli çimdik algılayıcı (2 kare doğrulama). */
class PinchDetector(var profile: HandProfile) {
    var idx = false; private set
    var mid = false; private set
    /** 0 = parmaklar değiyor, 1 = açık el. Çimdik algılanmadan ÖNCE imleci dondurmak için. */
    var ratioIdx = 1f; private set
    var ratioMid = 1f; private set
    private var idxC = 0; private var midC = 0

    fun reset() { idx = false; mid = false; idxC = 0; midC = 0; ratioIdx = 1f; ratioMid = 1f }

    fun update(h: HandObs) {
        val di = h.pinchIndex(); val dm = h.pinchMiddle()
        // İki parmak birden başparmağa yakınsa en yakını kazanır
        val ni = (di - profile.closedIdx) / max(0.01f, profile.openIdx - profile.closedIdx)
        val nm = (dm - profile.closedMid) / max(0.01f, profile.openMid - profile.closedMid)
        ratioIdx = ni; ratioMid = nm
        val wantI = if (idx) di < profile.thrIdx(false) else di < profile.thrIdx(true) && ni <= nm
        val wantM = if (mid) dm < profile.thrMid(false) else dm < profile.thrMid(true) && nm < ni
        idxC = if (wantI) idxC + 1 else 0
        midC = if (wantM) midC + 1 else 0
        idx = if (idx) wantI else idxC >= 2
        mid = if (mid) wantM else midC >= 2
        if (idx && mid) { if (ni <= nm) mid = false else idx = false }
    }
}

sealed class HandEvent {
    data class Tap(val x: Float, val y: Float) : HandEvent()
    data class DragStart(val x: Float, val y: Float) : HandEvent()
    data class DragMove(val x: Float, val y: Float) : HandEvent()
    data class DragEnd(val x: Float, val y: Float) : HandEvent()
    data class Volume(val dir: Int) : HandEvent()
    data class PoseAction(val pose: HandPose) : HandEvent()
}

data class HandConfig(
    val minPinchMs: Long = 50,
    val holdMs: Long = 450,
    /** Çimdikteyken bu kadar (mm) hareket edilirse hemen sürükleme başlar. */
    val dragStartMm: Float = 12f,
    val poseHoldMs: Long = 550,
    /** Ses için bir adım = avucun kamera yüksekliğinin bu oranı kadar dikey hareket. */
    val volumeStep: Float = 0.045f,
)

/**
 * El modu jestleri:
 *  - tıklama çimdiği kısa         → Tap
 *  - tıklama çimdiği tutulur / hareket → DragStart … DragEnd
 *  - ses çimdiği + yukarı/aşağı   → Volume(±1)
 *  - yumruk / ✌ tutulur           → PoseAction
 */
class HandGestureMachine(var cfg: HandConfig = HandConfig(), private val pxPerMm: Float) {
    enum class Phase { IDLE, PRESS, DRAG, VOLUME, POSE, WAIT_RELEASE }

    var phase = Phase.IDLE; private set
    private var start = 0L
    private var ax = 0f; private var ay = 0f
    private var volAnchor = 0f
    private var pose = HandPose.OPEN
    private var fired = false

    /** İmleç bu fazlarda sabit tutulmalı (çimdik/poz geçişindeki kaymalar tıklamayı bozmasın). */
    val freezesCursor get() = phase == Phase.PRESS || phase == Phase.VOLUME || phase == Phase.POSE || phase == Phase.WAIT_RELEASE

    fun pressProgress(t: Long): Float = when (phase) {
        Phase.PRESS -> ((t - start).toFloat() / cfg.holdMs).coerceIn(0f, 1f)
        Phase.POSE -> ((t - start).toFloat() / cfg.poseHoldMs).coerceIn(0f, 1f)
        else -> 0f
    }

    /** El kayboldu. */
    fun lost(x: Float, y: Float): List<HandEvent> {
        val out = if (phase == Phase.DRAG) listOf(HandEvent.DragEnd(x, y)) else emptyList()
        phase = Phase.IDLE
        return out
    }

    /**
     * @param anchor çimdik başlamadan hemen önceki imleç konumu
     * @param palmY avuç yüksekliği (0..1, kamera görüntüsü)
     */
    fun update(
        t: Long, click: Boolean, volume: Boolean, p: HandPose,
        anchor: FloatArray, x: Float, y: Float, palmY: Float,
    ): List<HandEvent> {
        val out = ArrayList<HandEvent>(2)
        when (phase) {
            Phase.IDLE -> when {
                click -> { phase = Phase.PRESS; start = t; ax = anchor[0]; ay = anchor[1] }
                volume -> { phase = Phase.VOLUME; volAnchor = palmY }
                p != HandPose.OPEN -> { phase = Phase.POSE; pose = p; start = t; fired = false; ax = anchor[0]; ay = anchor[1] }
            }
            Phase.PRESS -> {
                val dur = t - start
                val movedMm = hypot(x - ax, y - ay) / pxPerMm
                when {
                    !click -> { if (dur >= cfg.minPinchMs) out += HandEvent.Tap(ax, ay); phase = Phase.IDLE }
                    dur >= cfg.holdMs || movedMm > cfg.dragStartMm -> {
                        out += HandEvent.DragStart(ax, ay); phase = Phase.DRAG
                        out += HandEvent.DragMove(x, y)
                    }
                }
            }
            Phase.DRAG -> if (!click) { out += HandEvent.DragEnd(x, y); phase = Phase.IDLE } else out += HandEvent.DragMove(x, y)
            Phase.VOLUME -> {
                if (!volume) phase = Phase.IDLE
                else {
                    val dy = palmY - volAnchor
                    if (dy > cfg.volumeStep) { volAnchor += cfg.volumeStep; out += HandEvent.Volume(-1) }
                    else if (dy < -cfg.volumeStep) { volAnchor -= cfg.volumeStep; out += HandEvent.Volume(+1) }
                }
            }
            Phase.POSE -> when {
                p != pose -> phase = if (click || volume) Phase.WAIT_RELEASE else Phase.IDLE
                !fired && t - start >= cfg.poseHoldMs -> { out += HandEvent.PoseAction(pose); fired = true; phase = Phase.WAIT_RELEASE }
            }
            Phase.WAIT_RELEASE -> if (!click && !volume && p == HandPose.OPEN) phase = Phase.IDLE
        }
        return out
    }

    fun anchor() = floatArrayOf(ax, ay)
}
