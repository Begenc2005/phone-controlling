package com.begenc.phonecontrol.core

/**
 * Kullanıcıya özgü göz ayarları (kalibrasyonla ölçülür).
 *
 * @param leftIsMpLeft kullanıcının SOL gözü MediaPipe "eyeBlinkLeft" blendshape'ine mi karşılık geliyor
 * @param rightEyeIsMeshRight kullanıcının SAĞ gözü (imleci yöneten göz) mesh 33/133/468 tarafı mı
 */
data class EyeProfile(
    val leftIsMpLeft: Boolean,
    val rightEyeIsMeshRight: Boolean,
    val openL: Float, val thrL: Float,
    val openR: Float, val thrR: Float,
) {
    val hystL get() = 0.25f * (thrL - openL)
    val hystR get() = 0.25f * (thrR - openR)

    fun scoreLeft(f: FaceObs) = if (leftIsMpLeft) f.blinkMpLeft else f.blinkMpRight
    fun scoreRight(f: FaceObs) = if (leftIsMpLeft) f.blinkMpRight else f.blinkMpLeft

    fun serialize() = "$leftIsMpLeft,$rightEyeIsMeshRight,$openL,$thrL,$openR,$thrR"

    companion object {
        fun deserialize(s: String?): EyeProfile? = try {
            val p = s!!.split(",")
            EyeProfile(p[0].toBooleanStrict(), p[1].toBooleanStrict(), p[2].toFloat(), p[3].toFloat(), p[4].toFloat(), p[5].toFloat())
        } catch (_: Exception) { null }
    }
}

/** Histerezisli göz kapalı/açık algılayıcı (eşik çevresinde titremeyi önler). */
class BlinkState(private val profile: EyeProfile) {
    var leftClosed = false; private set
    var rightClosed = false; private set
    /** Sağ göz kapanmaya başladı mı (iris güvenilmez → imleç donar). */
    var rightClosing = false; private set

    fun update(f: FaceObs) {
        val sL = profile.scoreLeft(f)
        val sR = profile.scoreRight(f)
        leftClosed = if (leftClosed) sL > profile.thrL - profile.hystL else sL > profile.thrL
        rightClosed = if (rightClosed) sR > profile.thrR - profile.hystR else sR > profile.thrR
        rightClosing = sR > profile.openR + 0.5f * (profile.thrR - profile.openR)
    }

    fun reset() { leftClosed = false; rightClosed = false; rightClosing = false }
}

/** Göz kalibrasyonunun üç aşamasındaki ortalama ölçümler. */
class EyeCalibrationSample(
    val mpLeft: Float, val mpRight: Float,
    val earMeshRight: Float, val earMeshLeft: Float,
)

object EyeCalibration {
    class Result(val profile: EyeProfile?, val error: String?)

    fun mean(samples: List<FaceObs>): EyeCalibrationSample? {
        if (samples.size < 5) return null
        return EyeCalibrationSample(
            samples.map { it.blinkMpLeft }.average().toFloat(),
            samples.map { it.blinkMpRight }.average().toFloat(),
            samples.map { it.ear(true) }.average().toFloat(),
            samples.map { it.ear(false) }.average().toFloat(),
        )
    }

    /**
     * @param open iki göz açık
     * @param leftWink yalnızca sol göz kapalı
     * @param both iki göz kapalı
     */
    fun compute(open: EyeCalibrationSample?, leftWink: EyeCalibrationSample?, both: EyeCalibrationSample?): Result {
        if (open == null || leftWink == null || both == null) return Result(null, "Yüz yeterince algılanamadı. Işığı artırıp tekrar dene.")
        // Hangi blendshape sol göze ait? Sol göz kapanınca hangisi daha çok arttı?
        val dMpL = leftWink.mpLeft - open.mpLeft
        val dMpR = leftWink.mpRight - open.mpRight
        val leftIsMpLeft = dMpL >= dMpR
        // Hangi mesh gözü sol göz? Sol göz kapanınca hangisinin açıklığı daha çok azaldı?
        val dEarMeshL = open.earMeshLeft - leftWink.earMeshLeft
        val dEarMeshR = open.earMeshRight - leftWink.earMeshRight
        val rightEyeIsMeshRight = dEarMeshL >= dEarMeshR

        fun l(s: EyeCalibrationSample) = if (leftIsMpLeft) s.mpLeft else s.mpRight
        fun r(s: EyeCalibrationSample) = if (leftIsMpLeft) s.mpRight else s.mpLeft

        val openL = l(open); val closedL = l(leftWink)
        if (closedL - openL < 0.15f) return Result(null, "Sol gözün kapandığı algılanamadı. Sol gözünü tamamen kapatıp tekrar dene.")
        val thrL = openL + 0.5f * (closedL - openL)

        val openR = r(open)
        val baseR = maxOf(openR, r(leftWink)) // sol göz kırpılırken sağ göz de biraz kısılır
        val closedR = r(both)
        if (closedR - baseR < 0.12f) return Result(null, "Sol gözü kapatırken sağ gözünü açık tutmaya ve iki göz adımında ikisini de tam kapatmaya çalış.")
        val thrR = baseR + 0.5f * (closedR - baseR)
        if (l(both) < thrL) return Result(null, "İki göz kapalı adımında sol göz yeterince kapanmadı. Tekrar dene.")

        return Result(EyeProfile(leftIsMpLeft, rightEyeIsMeshRight, openL, thrL, openR, thrR), null)
    }
}
