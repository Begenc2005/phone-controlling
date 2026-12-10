package com.begenc.phonecontrol.core

import kotlin.math.max

/**
 * Kişiye özgü göz kapanma profili.
 *
 * MediaPipe kırpma puanları aşağı bakınca da yükselir (göz kapağı iner). Bu yüzden "açık göz"
 * düzeyi, bakılan yüksekliğe (yNorm: 0 üst .. 1 alt) bağlı doğrusal bir taban olarak tutulur.
 *
 * @param leftIsMpLeft kullanıcının SOL gözü MediaPipe "eyeBlinkLeft" puanı mı
 * @param rightIsMeshRight kullanıcının SAĞ gözü mesh 33/133/468 tarafı mı
 * @param squintR sol göz kırpılırken sağ gözün (istemsiz) kısılma puanı
 */
data class EyeProfile(
    val leftIsMpLeft: Boolean,
    val rightIsMeshRight: Boolean,
    val openL: Float, val slopeL: Float, val closedL: Float,
    val openR: Float, val slopeR: Float, val closedR: Float,
    val squintR: Float,
) {
    fun scoreLeft(f: FaceObs) = if (leftIsMpLeft) f.blinkMpLeft else f.blinkMpRight
    fun scoreRight(f: FaceObs) = if (leftIsMpLeft) f.blinkMpRight else f.blinkMpLeft

    private fun baseL(y: Float) = openL + slopeL * (y - 0.5f)
    private fun baseR(y: Float) = openR + slopeR * (y - 0.5f)

    /** 0 = tamamen açık, 1 = kalibrasyondaki kapalı düzey. */
    fun closureL(s: Float, y: Float): Float { val b = baseL(y); return (s - b) / max(0.08f, closedL - b) }
    fun closureR(s: Float, y: Float): Float { val b = baseR(y); return (s - b) / max(0.08f, closedR - b) }

    /** Sol göz kırpılırken sağın istemsiz kısılmasını sayan kapanma (sağ gözün "gerçekten kapandı" kararı için). */
    fun closureRWink(s: Float, y: Float): Float {
        val b = max(baseR(y), squintR)
        return (s - b) / max(0.08f, closedR - b)
    }

    fun withSlopes(slopeL: Float, slopeR: Float) = copy(slopeL = slopeL, slopeR = slopeR)

    fun encode() = listOf(leftIsMpLeft, rightIsMeshRight, openL, slopeL, closedL, openR, slopeR, closedR, squintR).joinToString(",")

    companion object {
        fun decode(s: String?): EyeProfile? = try {
            val p = s!!.split(",")
            EyeProfile(
                p[0].toBooleanStrict(), p[1].toBooleanStrict(),
                p[2].toFloat(), p[3].toFloat(), p[4].toFloat(), p[5].toFloat(), p[6].toFloat(), p[7].toFloat(), p[8].toFloat(),
            )
        } catch (_: Exception) { null }
    }
}

/** Histerezisli göz durumu. */
class EyeState(var profile: EyeProfile) {
    var closureL = 0f; private set
    var closureR = 0f; private set
    var leftClosed = false; private set
    var rightClosed = false; private set
    /** Sol göz kapanmaya başladı (iris güvenilmez). */
    var leftMoving = false; private set
    /** Sağ göz kapanmaya başladı (iris güvenilmez). */
    var rightMoving = false; private set
    /** Sol göz kapalıyken sağın kısılması (sürüklemede imleci dondurma kararı). */
    var rightMovingWink = false; private set

    fun update(f: FaceObs, yNorm: Float) {
        val y = yNorm.coerceIn(0f, 1f)
        val sL = profile.scoreLeft(f); val sR = profile.scoreRight(f)
        closureL = profile.closureL(sL, y)
        closureR = profile.closureR(sR, y)
        val cRw = profile.closureRWink(sR, y)
        leftClosed = if (leftClosed) closureL > ON - HYST else closureL > ON
        rightClosed = if (rightClosed) cRw > ON - HYST else cRw > ON
        leftMoving = closureL > MOVING
        rightMoving = closureR > MOVING
        rightMovingWink = cRw > MOVING
    }

    fun reset() { leftClosed = false; rightClosed = false; leftMoving = false; rightMoving = false; rightMovingWink = false }

    companion object {
        const val ON = 0.55f
        const val HYST = 0.17f
        const val MOVING = 0.30f
    }
}

class EyeSample(val mpLeft: Float, val mpRight: Float, val earMeshR: Float, val earMeshL: Float)

object EyeCalibration {
    class Result(val profile: EyeProfile?, val error: Error?)

    enum class Error { NO_FACE, LEFT_NOT_CLOSED, RIGHT_NOT_OPEN, BOTH_NOT_CLOSED }

    /** Göz açıklık oranı (EAR) — hangi mesh gözünün sol göz olduğunu bulmak için. */
    fun ear(f: FaceObs, meshRight: Boolean): Float {
        fun d(a: Int, b: Int) = kotlin.math.hypot(f.px[a] - f.px[b], f.py[a] - f.py[b])
        return if (meshRight) (d(159, 145) + d(160, 144) + d(158, 153)) / 3f / d(33, 133).coerceAtLeast(1e-3f)
        else (d(386, 374) + d(387, 373) + d(385, 380)) / 3f / d(263, 362).coerceAtLeast(1e-3f)
    }

    fun mean(samples: List<FaceObs>): EyeSample? {
        if (samples.size < 5) return null
        return EyeSample(
            samples.map { it.blinkMpLeft }.average().toFloat(),
            samples.map { it.blinkMpRight }.average().toFloat(),
            samples.map { ear(it, true) }.average().toFloat(),
            samples.map { ear(it, false) }.average().toFloat(),
        )
    }

    /** Hangi MediaPipe kırpma puanı sola ait: sol göz kapatıldığında daha çok artan. */
    fun leftIsMpLeft(open: EyeSample, wink: EyeSample) = (wink.mpLeft - open.mpLeft) >= (wink.mpRight - open.mpRight)

    fun compute(open: EyeSample?, wink: EyeSample?, both: EyeSample?): Result {
        if (open == null || wink == null || both == null) return Result(null, Error.NO_FACE)
        val leftIsMpLeft = leftIsMpLeft(open, wink)
        val rightIsMeshRight = (open.earMeshL - wink.earMeshL) >= (open.earMeshR - wink.earMeshR)
        fun l(s: EyeSample) = if (leftIsMpLeft) s.mpLeft else s.mpRight
        fun r(s: EyeSample) = if (leftIsMpLeft) s.mpRight else s.mpLeft

        val openL = l(open); val closedL = max(l(wink), l(both))
        if (l(wink) - openL < 0.18f) return Result(null, Error.LEFT_NOT_CLOSED)
        val openR = r(open); val squintR = r(wink); val closedR = r(both)
        if (closedR - max(openR, squintR) < 0.15f) {
            return Result(null, if (squintR - openR > closedR - squintR) Error.RIGHT_NOT_OPEN else Error.BOTH_NOT_CLOSED)
        }
        if (l(both) - openL < 0.18f) return Result(null, Error.BOTH_NOT_CLOSED)
        return Result(EyeProfile(leftIsMpLeft, rightIsMeshRight, openL, 0f, closedL, openR, 0f, closedR, squintR), null)
    }

    /**
     * Bakış kalibrasyonunda her noktada ölçülen açık göz puanlarından, bakış yüksekliğine bağlı
     * taban eğimini hesaplar (aşağı bakınca kapaklar iner).
     */
    fun slopes(ys: List<Float>, sL: List<Float>, sR: List<Float>): FloatArray {
        fun slope(v: List<Float>): Float {
            val my = ys.average(); val mv = v.average()
            var num = 0.0; var den = 0.0
            for (i in ys.indices) { num += (ys[i] - my) * (v[i] - mv); den += (ys[i] - my) * (ys[i] - my) }
            return if (den < 1e-6) 0f else (num / den).toFloat().coerceIn(-0.2f, 0.6f)
        }
        return floatArrayOf(slope(sL), slope(sR))
    }
}

sealed class GestureEvent {
    data class Tap(val x: Float, val y: Float) : GestureEvent()
    data class DragStart(val x: Float, val y: Float) : GestureEvent()
    data class DragMove(val x: Float, val y: Float) : GestureEvent()
    data class DragEnd(val x: Float, val y: Float) : GestureEvent()
    data object BothShort : GestureEvent()
    data object BothLong : GestureEvent()
}

data class GestureConfig(
    val minWinkMs: Long = 160,
    val holdMs: Long = 650,
    val bothMinMs: Long = 450,
    val bothLongMs: Long = 1500,
    val bothSyncMs: Long = 220,
    val maxWinkForTapMs: Long = 650,
)

/**
 * Göz durumlarından jest olayları:
 *  - Sol göz kısa kırpma (minWinkMs..holdMs)    → Tap (göz kapanmaya başlamadan önceki konum)
 *  - Sol göz kapalı kalır (≥ holdMs)             → DragStart; sağ gözle imleç oynadıkça DragMove; açılınca DragEnd
 *  - İki göz birlikte (≥ bothMinMs)             → BothShort; ≥ bothLongMs → BothLong (kapalıyken)
 *  - Doğal göz kırpma (iki göz, kısa)            → yok sayılır
 */
class EyeGestureMachine(var cfg: GestureConfig = GestureConfig()) {
    enum class Phase { IDLE, LEFT_PENDING, DRAGGING, BOTH, WAIT_OPEN }

    var phase = Phase.IDLE; private set
    private var phaseStart = 0L
    private var anchorX = 0f; private var anchorY = 0f
    private var longFired = false

    fun reset() { phase = Phase.IDLE; longFired = false }

    fun holdProgress(t: Long): Float =
        if (phase == Phase.LEFT_PENDING) ((t - phaseStart).toFloat() / cfg.holdMs).coerceIn(0f, 1f) else 0f

    /**
     * @param anchor sol göz kapanmaya başlamadan hemen önceki imleç konumu
     * @param x,y şu anki imleç konumu
     */
    fun update(t: Long, leftClosed: Boolean, rightClosed: Boolean, anchor: FloatArray, x: Float, y: Float): List<GestureEvent> {
        val out = ArrayList<GestureEvent>(2)
        when (phase) {
            Phase.IDLE -> when {
                leftClosed && rightClosed -> { phase = Phase.BOTH; phaseStart = t; longFired = false }
                leftClosed -> { phase = Phase.LEFT_PENDING; phaseStart = t; anchorX = anchor[0]; anchorY = anchor[1] }
            }
            Phase.LEFT_PENDING -> {
                val dur = t - phaseStart
                when {
                    rightClosed && dur <= cfg.bothSyncMs -> { phase = Phase.BOTH; longFired = false }
                    !leftClosed -> {
                        if (dur >= cfg.minWinkMs) out += GestureEvent.Tap(anchorX, anchorY)
                        phase = if (rightClosed) Phase.WAIT_OPEN else Phase.IDLE
                    }
                    rightClosed -> phase = Phase.WAIT_OPEN // iki göz geç kapandı: belirsiz, yok say
                    dur >= cfg.holdMs -> {
                        out += GestureEvent.DragStart(anchorX, anchorY)
                        phase = Phase.DRAGGING
                    }
                }
            }
            Phase.DRAGGING -> when {
                !leftClosed -> { out += GestureEvent.DragEnd(x, y); phase = if (rightClosed) Phase.WAIT_OPEN else Phase.IDLE }
                !rightClosed -> out += GestureEvent.DragMove(x, y)
            }
            Phase.BOTH -> {
                val dur = t - phaseStart
                if (leftClosed && rightClosed) {
                    if (!longFired && dur >= cfg.bothLongMs) { out += GestureEvent.BothLong; longFired = true }
                } else {
                    if (!longFired && dur >= cfg.bothMinMs) out += GestureEvent.BothShort
                    phase = if (leftClosed || rightClosed) Phase.WAIT_OPEN else Phase.IDLE
                }
            }
            Phase.WAIT_OPEN -> if (!leftClosed && !rightClosed) phase = Phase.IDLE
        }
        return out
    }
}
