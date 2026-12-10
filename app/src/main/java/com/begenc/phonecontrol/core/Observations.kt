package com.begenc.phonecontrol.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Bir karedeki yüz. Koordinatlar piksel (dik çevrilmiş, aynalanmamış ön kamera görüntüsü).
 *
 * @param pose MediaPipe yüz dönüşüm matrisi (4×4, satır öncelikli olarak normalize edilmiş) veya null.
 */
class FaceObs(
    val imgW: Int,
    val imgH: Int,
    val px: FloatArray,
    val py: FloatArray,
    val blinkMpLeft: Float,
    val blinkMpRight: Float,
    val pose: FloatArray?,
) {
    private fun cx(outer: Int, inner: Int) = (px[outer] + px[inner]) / 2f
    private fun cy(outer: Int, inner: Int) = (py[outer] + py[inner]) / 2f

    /** Mesh-sağ göz merkezi (33/133 köşelerinin ortası). */
    fun eyeCenter(meshRight: Boolean): FloatArray =
        if (meshRight) floatArrayOf(cx(33, 133), cy(33, 133)) else floatArrayOf(cx(263, 362), cy(263, 362))

    fun interocular(): Float {
        val a = eyeCenter(true); val b = eyeCenter(false)
        return hypot(a[0] - b[0], a[1] - b[1])
    }

    /** Yüzün görüntüye göre yatay dönüklüğü (0 = karşıdan). Kayıt kalitesi kontrolü için. */
    fun yawProxy(): Float {
        val a = eyeCenter(true); val b = eyeCenter(false)
        val mx = (a[0] + b[0]) / 2f
        return (px[NOSE_TIP] - mx) / interocular().coerceAtLeast(1f)
    }

    /**
     * Bakış için ham ölçümler. İris kaymaları göz köşelerinin ortasına göre, gözler arası
     * mesafeye bölünerek görüntü eksenlerinde ölçülür; böylece iki göz aynı işarete sahip olur
     * ve ortalaması alınabilir (gürültü √2 azalır).
     */
    fun gazeRaw(): GazeRaw {
        val iod = interocular().coerceAtLeast(1e-3f)
        val r = eyeCenter(true); val l = eyeCenter(false)
        val rx = (px[468] - r[0]) / iod; val ry = (py[468] - r[1]) / iod
        val lx = (px[473] - l[0]) / iod; val ly = (py[473] - l[1]) / iod
        val p = pose
        return if (p != null) {
            GazeRaw(
                rx.toDouble(), ry.toDouble(), lx.toDouble(), ly.toDouble(),
                fx = p[2].toDouble(), fy = p[6].toDouble(),
                tx = p[3].toDouble(), ty = p[7].toDouble(), tz = abs(p[11].toDouble()).coerceAtLeast(5.0),
            )
        } else {
            // Poz yoksa 2B yaklaşık: burun ucunun göz ortasına göre konumu, mesafe ≈ 1/iod
            val mx = (r[0] + l[0]) / 2f; val my = (r[1] + l[1]) / 2f
            GazeRaw(
                rx.toDouble(), ry.toDouble(), lx.toDouble(), ly.toDouble(),
                fx = ((px[NOSE_TIP] - mx) / iod).toDouble(), fy = ((py[NOSE_TIP] - my) / iod).toDouble(),
                tx = (mx / imgW - 0.5) * 30.0, ty = (my / imgH - 0.5) * 30.0, tz = 6000.0 / iod,
            )
        }
    }

    companion object {
        const val NOSE_TIP = 1
        const val LANDMARKS = 478

        /** MediaPipe matrisini satır öncelikli düzene getirir (sütun öncelikli gelirse çevirir). */
        fun normalizePose(m: FloatArray?): FloatArray? {
            if (m == null || m.size != 16) return null
            val colMajor = abs(m[3]) + abs(m[7]) + abs(m[11]) < 1e-5f && abs(m[12]) + abs(m[13]) + abs(m[14]) > 1e-3f
            return if (!colMajor) m else FloatArray(16) { i -> m[(i % 4) * 4 + i / 4] }
        }
    }
}

/**
 * Bakış ham ölçümleri.
 * r*, l*: sağ/sol (mesh) iris kayması; fx, fy: baş ileri yönü; tx, ty: baş konumu (cm); tz: mesafe (cm).
 */
data class GazeRaw(
    val rx: Double, val ry: Double, val lx: Double, val ly: Double,
    val fx: Double, val fy: Double, val tx: Double, val ty: Double, val tz: Double,
) {
    fun eyeX(both: Boolean, rightIsMeshRight: Boolean) = when {
        both -> (rx + lx) / 2
        rightIsMeshRight -> rx
        else -> lx
    }

    fun eyeY(both: Boolean, rightIsMeshRight: Boolean) = when {
        both -> (ry + ly) / 2
        rightIsMeshRight -> ry
        else -> ly
    }
}

/**
 * Bir karedeki el. [lm] normalize görüntü koordinatları (21×2), [world] metre cinsinden
 * 3B el koordinatları (21×3; ölçek ve döndürmeden bağımsız parmak mesafeleri için).
 */
class HandObs(val lm: FloatArray, val world: FloatArray) {
    fun x(i: Int) = lm[i * 2]
    fun y(i: Int) = lm[i * 2 + 1]

    fun dist3(a: Int, b: Int): Float {
        val dx = world[a * 3] - world[b * 3]
        val dy = world[a * 3 + 1] - world[b * 3 + 1]
        val dz = world[a * 3 + 2] - world[b * 3 + 2]
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    /** Avuç merkezi (bilek + 4 parmak kökü) — parmaklar oynarken bile kararlı kalır. */
    fun palmX() = (x(0) + x(5) + x(9) + x(13) + x(17)) / 5f
    fun palmY() = (y(0) + y(5) + y(9) + y(13) + y(17)) / 5f

    /** Başparmak ucu ile işaret / orta parmak ucu arası (metre). */
    fun pinchIndex() = dist3(4, 8)
    fun pinchMiddle() = dist3(4, 12)

    /** Parmak açık mı: uç bileğe, orta ekleminden belirgin şekilde daha uzak. */
    fun extended(tip: Int, pip: Int): Boolean = dist3(tip, 0) > dist3(pip, 0) * 1.12f

    fun pose(): HandPose {
        val idx = extended(8, 6); val mid = extended(12, 10)
        val ring = extended(16, 14); val pinky = extended(20, 18)
        return when {
            !idx && !mid && !ring && !pinky -> HandPose.FIST
            idx && mid && !ring && !pinky && dist3(8, 12) > 0.025f -> HandPose.VICTORY
            else -> HandPose.OPEN
        }
    }
}

enum class HandPose { OPEN, FIST, VICTORY }
