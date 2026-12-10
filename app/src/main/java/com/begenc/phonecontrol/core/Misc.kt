package com.begenc.phonecontrol.core

/** Kayıtlı yüz gömmeleriyle karşılaştırma; ardışık 2 başarısızlıkta kilitlenir. */
class FaceVerifier(private val enrolled: List<FloatArray>, var threshold: Float) {
    var verified = false; private set
    var lastSimilarity = 0f; private set
    private var fails = 0

    fun similarity(embedding: FloatArray): Float = enrolled.maxOfOrNull { dot(it, embedding) } ?: 0f

    fun update(embedding: FloatArray): Boolean {
        lastSimilarity = similarity(embedding)
        if (lastSimilarity >= threshold) { verified = true; fails = 0 } else if (++fails >= 2) verified = false
        return verified
    }

    fun invalidate() { verified = false; fails = 0 }

    companion object {
        /**
         * Kayıt örneklerinin kendi aralarındaki benzerliğinden kişiye özel önerilen eşik.
         * (Farklı kişiler tipik olarak 0.35–0.45 arası; aynı kişi 0.55+.)
         */
        fun suggestThreshold(samples: List<FloatArray>): Float {
            if (samples.size < 3) return 0.5f
            val sims = ArrayList<Float>()
            for (i in samples.indices) for (j in i + 1 until samples.size) sims += dot(samples[i], samples[j])
            sims.sort()
            val low = sims[(sims.size * 0.1).toInt()]
            return (low - 0.12f).coerceIn(0.45f, 0.6f)
        }
    }
}

/** İmleç konum geçmişi: "göz/parmak hareketi başlamadan hemen önce imleç neredeydi?" */
class PositionHistory(private val keepMs: Long = 800) {
    private class P(val t: Long, val x: Float, val y: Float)
    private val q = ArrayDeque<P>()

    fun add(t: Long, x: Float, y: Float) {
        q.addLast(P(t, x, y))
        while (q.size > 2 && t - q.first().t > keepMs) q.removeFirst()
    }

    fun at(t: Long, fallbackX: Float, fallbackY: Float): FloatArray {
        var best: P? = null
        for (p in q) if (p.t <= t) best = p else break
        val b = best ?: q.firstOrNull() ?: return floatArrayOf(fallbackX, fallbackY)
        return floatArrayOf(b.x, b.y)
    }

    fun clear() = q.clear()
}

/**
 * Doğal (dik) yönelimdeki ekran koordinatını, telefonun o anki dönüşüne göre ekran koordinatına çevirir.
 * Kamera görüntüsü hep doğal yönelimde işlendiği için kalibrasyonlar da doğal yönelimdedir.
 * @param rotation Surface.ROTATION_* (0..3)
 */
object ScreenRotation {
    fun toDisplay(x: Float, y: Float, naturalW: Int, naturalH: Int, rotation: Int): FloatArray = when (rotation and 3) {
        1 -> floatArrayOf(y, naturalW - x)
        2 -> floatArrayOf(naturalW - x, naturalH - y)
        3 -> floatArrayOf(naturalH - y, x)
        else -> floatArrayOf(x, y)
    }
}
