package com.begenc.phonecontrol.core

/**
 * Başparmak + işaret parmağı birleştirilip (çimdik) yukarı/aşağı çekilince ses adımları üretir.
 * Çimdik başladığı yükseklik referanstır; her [stepNorm] kadar hareket bir ses adımıdır.
 */
class PinchVolume(
    var stepNorm: Float = 0.06f,
    private val enterRatio: Float = 0.30f,
    private val exitRatio: Float = 0.48f,
    private val confirmFrames: Int = 2,
    private val minIntervalMs: Long = 90,
) {
    var pinched = false; private set
    private var candidate = 0
    private var anchorY = 0f
    private var lastEmit = 0L

    fun reset() { pinched = false; candidate = 0 }

    /** @return +1 ses aç, -1 ses kıs, 0 değişiklik yok */
    fun update(tMs: Long, hand: HandObs?): Int {
        if (hand == null) { reset(); return 0 }
        if (!pinched) {
            candidate = if (hand.pinchRatio < enterRatio) candidate + 1 else 0
            if (candidate >= confirmFrames) { pinched = true; anchorY = hand.pinchY }
            return 0
        }
        if (hand.pinchRatio > exitRatio) { reset(); return 0 }
        if (tMs - lastEmit < minIntervalMs) return 0
        val dy = hand.pinchY - anchorY
        return when {
            dy > stepNorm -> { anchorY += stepNorm; lastEmit = tMs; -1 } // aşağı → kıs
            dy < -stepNorm -> { anchorY -= stepNorm; lastEmit = tMs; +1 } // yukarı → aç
            else -> 0
        }
    }
}

/** Kayıtlı yüz gömmeleriyle karşılaştırma; ardışık 2 başarısızlıkta kilitlenir. */
class FaceVerifier(private val enrolled: List<FloatArray>, var threshold: Float) {
    var verified = false; private set
    var lastSimilarity = 0f; private set
    private var fails = 0

    fun similarity(embedding: FloatArray): Float = enrolled.maxOfOrNull { dot(it, embedding) } ?: 0f

    fun update(embedding: FloatArray): Boolean {
        lastSimilarity = similarity(embedding)
        if (lastSimilarity >= threshold) { verified = true; fails = 0 }
        else if (++fails >= 2) verified = false
        return verified
    }

    /** Yüz kadrajdan çıktı: bir sonraki yüz yeniden doğrulanmalı. */
    fun invalidate() { verified = false; fails = 0 }
}
