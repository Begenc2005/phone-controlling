package com.begenc.phonecontrol.core

import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Tek bir kameradaki yüzün ölçümleri. Koordinatlar piksel cinsindendir (dik çevrilmiş görüntü).
 *
 * MediaPipe "sağ/sol" adlandırması ile kullanıcının gerçek sağ/sol gözü arasındaki eşleşme
 * kalibrasyonda ölçülür (bkz. [EyeCalibration]); bu yüzden burada "mesh" önekli tarafsız adlar kullanılır.
 */
class FaceObs(
    val imgW: Int,
    val imgH: Int,
    val px: FloatArray,
    val py: FloatArray,
    /** MediaPipe blendshape "eyeBlinkLeft" puanı (0..1). */
    val blinkMpLeft: Float,
    /** MediaPipe blendshape "eyeBlinkRight" puanı (0..1). */
    val blinkMpRight: Float,
) {
    private class Eye(val outer: Int, val inner: Int, val iris: Int, val vPairs: Array<IntArray>)

    private fun eye(meshRight: Boolean) = if (meshRight) MESH_RIGHT else MESH_LEFT

    private fun dist(a: Int, b: Int) = hypot(px[a] - px[b], py[a] - py[b])

    /** Göz açıklık oranı (Eye Aspect Ratio). Kapalı gözde küçülür. */
    fun ear(meshRight: Boolean): Float {
        val e = eye(meshRight)
        val w = dist(e.outer, e.inner).coerceAtLeast(1e-3f)
        var v = 0f
        for (p in e.vPairs) v += dist(p[0], p[1])
        return v / e.vPairs.size / w
    }

    fun eyeCenter(meshRight: Boolean): FloatArray {
        val e = eye(meshRight)
        return floatArrayOf((px[e.outer] + px[e.inner]) / 2f, (py[e.outer] + py[e.inner]) / 2f)
    }

    /** İki göz merkezi arası mesafe (piksel). */
    fun interocular(): Float {
        val a = eyeCenter(true); val b = eyeCenter(false)
        return hypot(a[0] - b[0], a[1] - b[1])
    }

    /**
     * Bakış özellikleri: [irisX, irisY, başX, başY].
     *  - iris: irisin göz köşelerine göre konumu (göz genişliğine bölünmüş)
     *  - baş: burun ucunun iki göz ortasına göre konumu (göz arası mesafeye bölünmüş) → baş dönüşü
     * Hepsi yüz eksenine göre ölçülür; böylece telefonun uzaklığı ve hafif yatma etkisizleşir.
     */
    fun gazeFeatures(trackMeshRight: Boolean): DoubleArray {
        val e = eye(trackMeshRight)
        val ox = px[e.outer]; val oy = py[e.outer]
        val ix = px[e.inner]; val iy = py[e.inner]
        val w = hypot(ix - ox, iy - oy).coerceAtLeast(1e-3f)
        val ux = (ix - ox) / w; val uy = (iy - oy) / w
        val cx = (ox + ix) / 2f; val cy = (oy + iy) / 2f
        val rx = px[e.iris] - cx; val ry = py[e.iris] - cy
        val irisX = (rx * ux + ry * uy) / w
        val irisY = (-rx * uy + ry * ux) / w

        // Yüz ekseni: mesh-sağ gözden mesh-sol göze
        val a = eyeCenter(true); val b = eyeCenter(false)
        val iod = hypot(b[0] - a[0], b[1] - a[1]).coerceAtLeast(1e-3f)
        val fx = (b[0] - a[0]) / iod; val fy = (b[1] - a[1]) / iod
        val mx = (a[0] + b[0]) / 2f; val my = (a[1] + b[1]) / 2f
        val nx = px[NOSE_TIP] - mx; val ny = py[NOSE_TIP] - my
        val headX = (nx * fx + ny * fy) / iod
        val headY = (-nx * fy + ny * fx) / iod
        return doubleArrayOf(irisX.toDouble(), irisY.toDouble(), headX.toDouble(), headY.toDouble())
    }

    companion object {
        const val NOSE_TIP = 1
        const val LANDMARKS = 478
        // MediaPipe Face Mesh indeksleri
        private val MESH_RIGHT = Eye(
            outer = 33, inner = 133, iris = 468,
            vPairs = arrayOf(intArrayOf(159, 145), intArrayOf(160, 144), intArrayOf(158, 153)),
        )
        private val MESH_LEFT = Eye(
            outer = 263, inner = 362, iris = 473,
            vPairs = arrayOf(intArrayOf(386, 374), intArrayOf(387, 373), intArrayOf(385, 380)),
        )
    }
}

/** El ölçümü: başparmak ucu (4) ile işaret parmağı ucu (8). */
class HandObs(
    /** Başparmak–işaret parmağı uç mesafesi / el boyu (bilek→orta parmak kökü). */
    val pinchRatio: Float,
    /** İki parmak ucunun orta noktası, görüntü yüksekliğine göre 0..1 (aşağı doğru artar). */
    val pinchY: Float,
)

fun l2normalize(v: FloatArray): FloatArray {
    var s = 0.0
    for (x in v) s += x * x
    val n = sqrt(s).toFloat().coerceAtLeast(1e-9f)
    return FloatArray(v.size) { v[it] / n }
}

fun dot(a: FloatArray, b: FloatArray): Float {
    var s = 0f
    for (i in a.indices) s += a[i] * b[i]
    return s
}
