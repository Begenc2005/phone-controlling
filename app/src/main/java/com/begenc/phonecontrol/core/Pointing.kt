package com.begenc.phonecontrol.core

import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sqrt

/** El modunun alt modları. */
enum class HandPointerMode {
    /** Avuç nerede ise imleç orada (mutlak). */
    PALM,
    /** Avuç merkezden hangi yöne kaydıysa imleç o yöne sabit hızla akar. */
    PALM_JOYSTICK,
    /** İşaret parmağı ucu kamerada nerede ise imleç orada (mutlak). */
    FINGER,
    /** Kamera 9 kareye bölünür; işaret parmağı ortadaysa durur, diğer karelerde o yöne sabit hızla akar. */
    FINGER_GRID,
}

/** Sabit hızlı hareket (kısa yumuşak başlangıçla, sarsıntısız). */
class Joystick(var speedPxPerSec: Float, private val rampMs: Float = 160f) {
    private var ramp = 0f
    private var lastX = 0f; private var lastY = 0f

    fun reset() { ramp = 0f }

    /** @param dx,dy yön (birim vektör veya 0) @return bu adımdaki yer değiştirme */
    fun step(dx: Float, dy: Float, dtMs: Long): FloatArray {
        if (dx == 0f && dy == 0f) { ramp = 0f; return floatArrayOf(0f, 0f) }
        // Yön değişince hız sıfırlanmasın (çapraz → düz geçiş akıcı olsun)
        ramp = min(1f, ramp + dtMs / rampMs)
        lastX = dx; lastY = dy
        val d = speedPxPerSec * ramp * dtMs / 1000f
        return floatArrayOf(dx * d, dy * d)
    }
}

/**
 * 3×3 ızgara seçici (histerezisli). Nokta 0..1 aralığında; orta hücre genişliği [center] (0..1).
 * Kenara yakın titremelerde hücre değişip durmasın diye sınırda [hyst] kadar pay bırakılır.
 * @return yön: (-1, 0, 1) × (-1, 0, 1)
 */
class GridSelector(var center: Float = 1f / 3f, private val hyst: Float = 0.03f) {
    var cx = 0; private set
    var cy = 0; private set

    fun reset() { cx = 0; cy = 0 }

    private fun axis(v: Float, cur: Int): Int {
        val lo = 0.5f - center / 2; val hi = 0.5f + center / 2
        return when (cur) {
            -1 -> if (v > lo + hyst) (if (v > hi + hyst) 1 else 0) else -1
            1 -> if (v < hi - hyst) (if (v < lo - hyst) -1 else 0) else 1
            else -> if (v < lo - hyst) -1 else if (v > hi + hyst) 1 else 0
        }
    }

    fun update(x: Float, y: Float): IntArray {
        cx = axis(x, cx); cy = axis(y, cy)
        return intArrayOf(cx, cy)
    }

    /** Birim yön vektörü (çaprazda normalize). */
    fun dir(): FloatArray {
        if (cx == 0 && cy == 0) return floatArrayOf(0f, 0f)
        val n = sqrt((cx * cx + cy * cy).toFloat())
        return floatArrayOf(cx / n, cy / n)
    }
}

/** Ekrandaki ufak gösterge için anlık durum. */
data class Hud(
    /** 0 = mutlak (kutu), 1 = daire joystick, 2 = 3×3 ızgara */
    val kind: Int,
    /** İzlenen nokta, gösterge çerçevesinde 0..1 (aynalanmış). */
    val x: Float, val y: Float,
    /** Ölü bölge (daire yarıçapı ya da orta hücre genişliği), 0..1 */
    val zone: Float,
    val dirX: Float, val dirY: Float,
    /** Çerçeve en/boy oranı (genişlik/yükseklik) */
    val aspect: Float,
    val frozen: Boolean,
)

/**
 * El ile imleç: dört alt mod. Çimdik yaklaşırken imleç donar, çimdik bırakılınca ya da
 * sürükleme başlayınca imleç ZIPLAMAZ: aradaki fark bir ofsetle taşınır ve yavaşça erir.
 *
 * Girdi: kamera görüntüsünde izlenen nokta (0..1, aynalanmamış ham koordinat).
 */
class HandPointer(
    var mode: HandPointerMode,
    private val pxPerMm: Float,
) {
    var mirror = true
    var sensitivity = 1f
    var joySpeedMmS = 40f
    /** Daire joystick ölü bölge yarıçapı (görüntü genişliği oranı) */
    var joyRadius = 0.11f
    val grid = GridSelector()
    private val joystick = Joystick(0f)
    private val smoother = PointerSmoother(pxPerMm.toDouble())
    var x = -1f; private set
    var y = -1f; private set
    private var offX = 0f; private var offY = 0f
    private var lastT = 0L
    private var wasFrozen = false
    var hud: Hud? = null; private set
    /** Son karede mutlak modlardaki (ofsetsiz) hedef konum. */
    var targetX = 0f; private set
    var targetY = 0f; private set

    fun setSmoothing(s: Float) {
        smoother.minCutoff = 2.6 - 1.9 * s
        smoother.beta = 0.035 - 0.02 * s
        smoother.leashMm = 0.3 + 0.7 * s
    }

    fun reset() { smoother.reset(); joystick.reset(); grid.reset(); x = -1f; offX = 0f; offY = 0f; lastT = 0L; wasFrozen = false }

    private fun absoluteBox(): FloatArray = when (mode) {
        // Avuç: görüntünün ortadaki bölümü tüm ekrana yayılır
        HandPointerMode.PALM -> floatArrayOf(0.34f / sensitivity, 0.28f / sensitivity)
        // Parmak: kameradaki konum ≈ ekrandaki konum (kenarlardan küçük pay)
        else -> floatArrayOf(0.44f / sensitivity, 0.44f / sensitivity)
    }

    /**
     * @param frozen çimdik/poz geçişinde imleç sabit kalsın
     * @param decay ofset yavaşça erisin (sürüklemede false: sürüklenen öğe kaymasın)
     */
    fun update(t: Long, rawX: Float, rawY: Float, w: Float, h: Float, frozen: Boolean, decay: Boolean, imgAspect: Float): FloatArray {
        val mx = if (mirror) 1f - rawX else rawX
        val my = rawY
        val dt = if (lastT == 0L) 33L else (t - lastT).coerceIn(1L, 200L)
        lastT = t
        if (x < 0) { x = w / 2; y = h / 2 }
        when (mode) {
            HandPointerMode.PALM, HandPointerMode.FINGER -> {
                val box = absoluteBox()
                val ax = ((mx - 0.5f) / (2 * box[0]) + 0.5f) * w
                val ay = ((my - 0.5f) / (2 * box[1]) + 0.5f) * h
                smoother.update(t, ax.toDouble(), ay.toDouble())
                targetX = smoother.x.toFloat(); targetY = smoother.y.toFloat()
                if (frozen) {
                    // Donukken imleç yerinde; çözülünce aradaki fark ofsete aktarılır
                } else {
                    if (wasFrozen) { offX = x - targetX; offY = y - targetY }
                    if (decay) { val k = exp(-dt / 450f); offX *= k; offY *= k }
                    x = targetX + offX; y = targetY + offY
                }
                hud = Hud(0, mx, my, 0f, 0f, 0f, imgAspect, frozen)
            }
            HandPointerMode.PALM_JOYSTICK, HandPointerMode.FINGER_GRID -> {
                joystick.speedPxPerSec = joySpeedMmS * pxPerMm
                val dir: FloatArray
                val zone: Float
                if (mode == HandPointerMode.PALM_JOYSTICK) {
                    // Daire: en/boy oranını hesaba kat (görüntü dik, yükseklik > genişlik)
                    val dx = (mx - 0.5f); val dy = (my - 0.5f) / imgAspect
                    val d = hypot(dx, dy)
                    dir = if (d > joyRadius) floatArrayOf(dx / d, dy / d) else floatArrayOf(0f, 0f)
                    zone = joyRadius
                } else {
                    grid.update(mx, my); dir = grid.dir(); zone = grid.center
                }
                if (!frozen) {
                    val m = joystick.step(dir[0], dir[1], dt)
                    x += m[0]; y += m[1]
                } else joystick.reset()
                hud = Hud(if (mode == HandPointerMode.PALM_JOYSTICK) 1 else 2, mx, my, zone, dir[0], dir[1], imgAspect, frozen)
            }
        }
        wasFrozen = frozen
        x = x.coerceIn(0f, w - 1); y = y.coerceIn(0f, h - 1)
        return floatArrayOf(x, y)
    }
}

/**
 * Bakış joystick'i: bakılan nokta ekranın ortasındaysa imleç durur; kenar bölgelerine bakılınca
 * o yöne sabit hızla akar (8 yön). Bakış tahmini yumuşatılır ve bölge sınırlarında histerezis vardır,
 * böylece mutlak bakış doğruluğu düşük olsa bile güvenilir çalışır.
 */
class GazeJoystick(private val pxPerMm: Float) {
    var speedMmS = 30f
    /** Orta (duruş) bölgesinin ekrana oranı (0..1) */
    var center: Float
        get() = grid.center
        set(v) { grid.center = v }
    private val grid = GridSelector(0.45f, 0.04f)
    private val joystick = Joystick(0f, 220f)
    private var gx = -1f; private var gy = -1f
    private var lastT = 0L
    var hud: Hud? = null; private set

    fun reset() { gx = -1f; joystick.reset(); grid.reset(); lastT = 0L }

    /** Bakış ekran dışına taşmış olabilir; gösterge için 0..1'e sıkıştırılır. */
    fun update(t: Long, gazeX: Float, gazeY: Float, w: Float, h: Float, frozen: Boolean): FloatArray {
        val dt = if (lastT == 0L) 33L else (t - lastT).coerceIn(1L, 200L)
        lastT = t
        val nx = gazeX / w; val ny = gazeY / h
        val k = 1f - exp(-dt / 170f)
        if (gx < 0) { gx = nx; gy = ny } else { gx += (nx - gx) * k; gy += (ny - gy) * k }
        if (frozen) {
            joystick.reset()
            hud = Hud(2, gx.coerceIn(0f, 1f), gy.coerceIn(0f, 1f), grid.center, 0f, 0f, w / h, true)
            return floatArrayOf(0f, 0f)
        }
        grid.update(gx, gy)
        val d = grid.dir()
        joystick.speedPxPerSec = speedMmS * pxPerMm
        hud = Hud(2, gx.coerceIn(0f, 1f), gy.coerceIn(0f, 1f), grid.center, d[0], d[1], w / h, false)
        return joystick.step(d[0], d[1], dt)
    }
}
