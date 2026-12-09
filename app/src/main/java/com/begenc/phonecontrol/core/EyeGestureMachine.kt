package com.begenc.phonecontrol.core

sealed class GestureEvent {
    data class Tap(val x: Float, val y: Float) : GestureEvent()
    data class DragStart(val x: Float, val y: Float) : GestureEvent()
    data class DragMove(val x: Float, val y: Float) : GestureEvent()
    data class DragEnd(val x: Float, val y: Float) : GestureEvent()
    /** İki göz bilerek kısa kapatıldı (ör. 0.45–1.5 sn). */
    data object BothShort : GestureEvent()
    /** İki göz uzun kapatıldı (≥ bothLongMs) — kapalıyken tetiklenir. */
    data object BothLong : GestureEvent()
}

data class GestureConfig(
    /** Bundan kısa sol göz kapanması yok sayılır (doğal göz kırpma / gürültü). */
    val minWinkMs: Long = 180,
    /** Sol göz bu kadar kapalı kalırsa tıklama yerine basılı tut + sürükleme başlar. */
    val holdMs: Long = 600,
    /** İki göz bu süreden kısa kapanırsa doğal göz kırpmadır, yok sayılır. */
    val bothMinMs: Long = 450,
    val bothLongMs: Long = 1500,
    /** Sol göz kapandıktan sonra sağ göz bu süre içinde kapanırsa "iki göz" sayılır. */
    val bothSyncMs: Long = 200,
    /** Tıklama noktası, göz kapanmaya başlamadan bu kadar önceki imleç konumundan alınır. */
    val lookbackMs: Long = 150,
)

/**
 * Göz durumlarından (sol kapalı mı, sağ kapalı mı) tıklama / sürükleme / iki-göz olaylarını üretir.
 *
 *  - Sol göz kısa kırpılır (minWinkMs..holdMs)         → Tap (göz kapanmadan hemen önceki konuma)
 *  - Sol göz kapalı kalır (≥ holdMs)                    → DragStart, sağ gözle imleç oynadıkça DragMove,
 *                                                          sol göz açılınca DragEnd
 *  - İki göz birlikte kapanır (≥ bothMinMs)             → BothShort (açılınca); ≥ bothLongMs → BothLong
 *  - Sadece sağ göz kapanır                             → yok sayılır (imleç donar)
 */
class EyeGestureMachine(var cfg: GestureConfig = GestureConfig()) {
    enum class Phase { IDLE, LEFT_PENDING, DRAGGING, BOTH, WAIT_OPEN }

    var phase = Phase.IDLE; private set
    var phaseStart = 0L; private set
    private var anchorX = 0f; private var anchorY = 0f
    private var lastX = 0f; private var lastY = 0f
    private var longFired = false
    private class H(val t: Long, val x: Float, val y: Float)
    private val hist = ArrayDeque<H>()

    fun reset() {
        phase = Phase.IDLE
        hist.clear()
        longFired = false
    }

    /** Sol göz basılıyken (LEFT_PENDING) sürüklemeye geçişe kalan oran 0..1 — imleç animasyonu için. */
    fun holdProgress(t: Long): Float =
        if (phase == Phase.LEFT_PENDING) ((t - phaseStart).toFloat() / cfg.holdMs).coerceIn(0f, 1f) else 0f

    private fun pointBefore(t: Long): H {
        val target = t - cfg.lookbackMs
        var best: H? = null
        for (h in hist) { if (h.t <= target) best = h else break }
        return best ?: hist.firstOrNull() ?: H(t, lastX, lastY)
    }

    fun update(t: Long, leftClosed: Boolean, rightClosed: Boolean, x: Float, y: Float): List<GestureEvent> {
        val out = ArrayList<GestureEvent>(2)
        // İmleç geçmişi (yalnızca sağ göz açıkken güvenilir)
        if (!rightClosed) {
            hist.addLast(H(t, x, y))
            while (hist.isNotEmpty() && t - hist.first().t > 600) hist.removeFirst()
            lastX = x; lastY = y
        }
        when (phase) {
            Phase.IDLE -> when {
                leftClosed && rightClosed -> { phase = Phase.BOTH; phaseStart = t; longFired = false }
                leftClosed -> {
                    phase = Phase.LEFT_PENDING; phaseStart = t
                    val p = pointBefore(t); anchorX = p.x; anchorY = p.y
                }
            }
            Phase.LEFT_PENDING -> {
                val dur = t - phaseStart
                when {
                    rightClosed && dur <= cfg.bothSyncMs -> { phase = Phase.BOTH; longFired = false }
                    !leftClosed -> {
                        if (dur >= cfg.minWinkMs) out += GestureEvent.Tap(anchorX, anchorY)
                        phase = if (rightClosed) Phase.WAIT_OPEN else Phase.IDLE
                    }
                    dur >= cfg.holdMs -> {
                        out += GestureEvent.DragStart(anchorX, anchorY)
                        phase = Phase.DRAGGING
                        if (!rightClosed) out += GestureEvent.DragMove(x, y)
                    }
                }
            }
            Phase.DRAGGING -> when {
                !leftClosed -> {
                    out += GestureEvent.DragEnd(lastX, lastY)
                    phase = if (rightClosed) Phase.WAIT_OPEN else Phase.IDLE
                }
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
