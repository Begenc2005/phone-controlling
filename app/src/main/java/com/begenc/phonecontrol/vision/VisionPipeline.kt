package com.begenc.phonecontrol.vision

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.begenc.phonecontrol.core.FaceObs
import com.begenc.phonecontrol.core.HandObs
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class FrameResult(
    val tMs: Long,
    val imgW: Int,
    val imgH: Int,
    val face: FaceObs?,
    val hand: HandObs?,
    val embedding: FloatArray?,
    /** Bu karede yüz modeli çalıştırıldı mı (el modunda yüz yalnızca istenince çalışır). */
    val faceRan: Boolean,
    /** Aydınlatma sonrası tahmini ortalama parlaklık (0..255); < 35 ise ortam çok karanlık. */
    val luma: Float = 128f,
)

/** MediaPipe yüz + el modelleri ve MobileFaceNet. Tek iş parçacığından kullanılmalı. */
class VisionEngine(ctx: Context) : AutoCloseable {
    private val face: FaceLandmarker = FaceLandmarker.createFromOptions(
        ctx,
        FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath("face_landmarker.task").setDelegate(Delegate.CPU).build())
            .setRunningMode(RunningMode.VIDEO)
            .setNumFaces(1)
            .setMinFaceDetectionConfidence(0.5f)
            .setMinFacePresenceConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .setOutputFaceBlendshapes(true)
            .setOutputFacialTransformationMatrixes(true)
            .build(),
    )
    private var hands: HandLandmarker? = null
    private val appCtx = ctx.applicationContext
    val embedder: FaceEmbedder? = try { FaceEmbedder(ctx) } catch (e: Exception) { Log.e(TAG, "Yüz tanıma modeli yüklenemedi", e); null }
    private var lastFaceTs = 0L
    private var lastHandTs = 0L

    private fun handsModel(): HandLandmarker = hands ?: HandLandmarker.createFromOptions(
        appCtx,
        HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath("hand_landmarker.task").setDelegate(Delegate.CPU).build())
            .setRunningMode(RunningMode.VIDEO)
            .setNumHands(1)
            .setMinHandDetectionConfidence(0.55f)
            .setMinHandPresenceConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .build(),
    ).also { hands = it }

    fun process(bmp: Bitmap, tMs: Long, runFace: Boolean, runHands: Boolean, wantEmbedding: Boolean): FrameResult {
        val img = BitmapImageBuilder(bmp).build()
        val w = bmp.width; val h = bmp.height

        var faceObs: FaceObs? = null
        if (runFace) {
            val ts = if (tMs <= lastFaceTs) lastFaceTs + 1 else tMs
            lastFaceTs = ts
            val fr = face.detectForVideo(img, ts)
            val lms = fr.faceLandmarks().firstOrNull()
            if (lms != null && lms.size >= FaceObs.LANDMARKS) {
                val px = FloatArray(lms.size) { lms[it].x() * w }
                val py = FloatArray(lms.size) { lms[it].y() * h }
                var bl = 0f; var br = 0f
                fr.faceBlendshapes().orElse(null)?.firstOrNull()?.forEach { c ->
                    when (c.categoryName()) {
                        "eyeBlinkLeft" -> bl = c.score()
                        "eyeBlinkRight" -> br = c.score()
                    }
                }
                val pose = fr.facialTransformationMatrixes().orElse(null)?.firstOrNull()
                faceObs = FaceObs(w, h, px, py, bl, br, FaceObs.normalizePose(pose))
            }
        }

        var handObs: HandObs? = null
        if (runHands) {
            val ts = if (tMs <= lastHandTs) lastHandTs + 1 else tMs
            lastHandTs = ts
            val hr = handsModel().detectForVideo(img, ts)
            val hl = hr.landmarks().firstOrNull()
            val wl = hr.worldLandmarks().firstOrNull()
            if (hl != null && wl != null && hl.size >= 21 && wl.size >= 21) {
                val lm = FloatArray(42) { i -> if (i % 2 == 0) hl[i / 2].x() else hl[i / 2].y() }
                val world = FloatArray(63) { i -> wl[i / 3].let { p -> when (i % 3) { 0 -> p.x(); 1 -> p.y(); else -> p.z() } } }
                handObs = HandObs(lm, world)
            }
        }

        val emb = if (wantEmbedding && faceObs != null) embedder?.embed(bmp, faceObs) else null
        return FrameResult(tMs, w, h, faceObs, handObs, emb, runFace)
    }

    override fun close() {
        face.close(); hands?.close(); embedder?.close()
    }

    companion object { const val TAG = "Vision" }
}

/**
 * Ön kamera (CameraX, ~720p, 30 fps sabit) → [VisionEngine] → [listener].
 * İşleme ve listener tek bir arka plan iş parçacığında çalışır.
 */
class VisionPipeline(
    private val ctx: Context,
    private val owner: LifecycleOwner,
    private val listener: (FrameResult) -> Unit,
) {
    enum class FaceRun { EVERY_FRAME, ON_REQUEST, OFF }

    @Volatile var faceRun = FaceRun.EVERY_FRAME
    @Volatile var handsEnabled = false
    @Volatile var paused = false
    @Volatile var error: String? = null
        private set

    private val executor: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "vision").apply { priority = Thread.MAX_PRIORITY - 1 } }
    private var engine: VisionEngine? = null
    private var provider: ProcessCameraProvider? = null
    private val embedRequest = AtomicBoolean(false)
    @Volatile private var closed = false
    private var rgba: Bitmap? = null
    private var upright: Bitmap? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    fun requestEmbedding() = embedRequest.set(true)

    @SuppressLint("UnsafeOptInUsageError")
    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    fun start(previewView: PreviewView? = null) {
        executor.execute {
            if (engine == null && !closed) {
                engine = try { VisionEngine(ctx) } catch (e: Throwable) {
                    Log.e(VisionEngine.TAG, "Model yüklenemedi", e); error = e.message ?: e.javaClass.simpleName; null
                }
            }
        }
        val fut = ProcessCameraProvider.getInstance(ctx)
        fut.addListener({
            if (closed) return@addListener
            val p = try { fut.get() } catch (e: Exception) { error = e.message; return@addListener }
            provider = p
            val builder = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder().setResolutionStrategy(
                        ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
                    ).build(),
                )
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setTargetRotation(Surface.ROTATION_0)
            // Az ışıkta kare hızı düşmesin (gecikme ve titreme artar)
            bestFpsRange()?.let { Camera2Interop.Extender(builder).setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
            val analysis = builder.build()
            analysis.setAnalyzer(executor) { proxy -> analyze(proxy) }
            val useCases = mutableListOf<UseCase>(analysis)
            if (previewView != null) {
                useCases += Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            }
            try {
                p.unbindAll()
                val cam = p.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, *useCases.toTypedArray())
                tuneExposure(cam)
                error = null
            } catch (e: Exception) {
                Log.e(VisionEngine.TAG, "Kamera açılamadı", e); error = e.message ?: "camera"
            }
        }, ContextCompat.getMainExecutor(ctx))
    }

    /**
     * Pozlamayı yüz/el bölgesine göre ölç (arkadaki lamba/pencere görüntüyü karartmasın) ve
     * yaklaşık +0.7 EV aydınlat. Desteklemeyen cihazlarda sessizce atlanır.
     */
    private fun tuneExposure(cam: androidx.camera.core.Camera) {
        try {
            val ex = cam.cameraInfo.exposureState
            if (ex.isExposureCompensationSupported) {
                val step = ex.exposureCompensationStep.toFloat().takeIf { it > 0f } ?: 0.5f
                val idx = Math.round(0.7f / step).coerceIn(ex.exposureCompensationRange.lower, ex.exposureCompensationRange.upper)
                cam.cameraControl.setExposureCompensationIndex(idx)
            }
            val pt = androidx.camera.core.SurfaceOrientedMeteringPointFactory(1f, 1f).createPoint(0.5f, 0.45f, 0.55f)
            val action = androidx.camera.core.FocusMeteringAction.Builder(pt, androidx.camera.core.FocusMeteringAction.FLAG_AE)
                .disableAutoCancel().build()
            if (cam.cameraInfo.isFocusMeteringSupported(action)) cam.cameraControl.startFocusAndMetering(action)
        } catch (e: Exception) { Log.w(VisionEngine.TAG, "Pozlama ayarı uygulanamadı", e) }
    }

    /** Ön kameranın desteklediği, üst sınırı ~30 ve alt sınırı en düşük kare hızı aralığı. */
    private fun bestFpsRange(): Range<Int>? = try {
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT }
        val ranges = id?.let { cm.getCameraCharacteristics(it).get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) }
        // Alt sınırı düşük aralık: loş ışıkta kamera pozlamayı uzatabilsin (sabit 30 fps görüntüyü karartıyordu)
        ranges?.filter { it.upper in 24..30 && it.lower <= 15 }?.minByOrNull { it.lower }
    } catch (_: Exception) { null }

    private fun analyze(proxy: ImageProxy) {
        try {
            val eng = engine
            if (paused || eng == null || closed) return
            val bmp = toUpright(proxy)
            val tMs = proxy.imageInfo.timestamp / 1_000_000
            val wantEmb = embedRequest.getAndSet(false)
            val runFace = when (faceRun) {
                FaceRun.EVERY_FRAME -> true
                FaceRun.ON_REQUEST -> wantEmb
                FaceRun.OFF -> false
            }
            val r = eng.process(bmp, tMs, runFace, handsEnabled, wantEmb)
            listener(FrameResult(r.tMs, r.imgW, r.imgH, r.face, r.hand, r.embedding, r.faceRan, meanLuma * brightnessGain))
        } catch (e: Throwable) {
            Log.e(VisionEngine.TAG, "Kare işlenemedi", e)
        } finally {
            proxy.close()
        }
    }

    /** Kareyi tekrar kullanılan bitmaplere kopyalayıp dik konuma döndürür (her karede bellek ayırmaz). */
    /** Önceki karenin ortalama parlaklığından hesaplanan yazılımsal kazanç (1 = değişiklik yok). */
    @Volatile var brightnessGain = 1f
        private set
    @Volatile var meanLuma = 0f
        private set
    private var gainPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var appliedGain = 1f

    /** Kareyi tekrar kullanılan bitmaplere kopyalayıp dik konuma döndürür; karanlıksa aydınlatır. */
    private fun toUpright(proxy: ImageProxy): Bitmap {
        val w = proxy.width; val h = proxy.height
        val plane = proxy.planes[0]
        val src: Bitmap = if (plane.pixelStride == 4 && plane.rowStride == w * 4) {
            val b = rgba?.takeIf { it.width == w && it.height == h } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { rgba = it }
            plane.buffer.rewind()
            b.copyPixelsFromBuffer(plane.buffer)
            b
        } else {
            proxy.toBitmap()
        }
        val rot = proxy.imageInfo.rotationDegrees
        val ow = if (rot % 180 == 0) w else h
        val oh = if (rot % 180 == 0) h else w
        val out = upright?.takeIf { it.width == ow && it.height == oh } ?: Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888).also { upright = it }
        val m = Matrix().apply {
            postTranslate(-w / 2f, -h / 2f)
            postRotate(rot.toFloat())
            postTranslate(ow / 2f, oh / 2f)
        }
        // Kazanç değiştiyse renk matrisini güncelle (her karede nesne oluşturma)
        val g = brightnessGain
        if (kotlin.math.abs(g - appliedGain) > 0.02f) {
            appliedGain = g
            gainPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                if (g > 1.02f) colorFilter = android.graphics.ColorMatrixColorFilter(
                    android.graphics.ColorMatrix(floatArrayOf(
                        g, 0f, 0f, 0f, 4f,
                        0f, g, 0f, 0f, 4f,
                        0f, 0f, g, 0f, 4f,
                        0f, 0f, 0f, 1f, 0f,
                    )),
                )
            }
        }
        Canvas(out).drawBitmap(src, m, gainPaint)
        updateGain(src)
        return out
    }

    /** Ham karenin orta bölgesinin ortalama parlaklığı → bir sonraki kare için kazanç (hedef ≈ 115/255). */
    private fun updateGain(src: Bitmap) {
        val sw = src.width; val sh = src.height
        val stepX = (sw / 64).coerceAtLeast(1); val stepY = (sh / 64).coerceAtLeast(1)
        var sum = 0L; var n = 0
        var yy = sh / 8
        while (yy < sh * 7 / 8) {
            var xx = sw / 8
            while (xx < sw * 7 / 8) {
                val c = src.getPixel(xx, yy)
                sum += ((c shr 16 and 0xFF) * 77 + (c shr 8 and 0xFF) * 150 + (c and 0xFF) * 29) shr 8
                n++; xx += stepX
            }
            yy += stepY
        }
        if (n == 0) return
        val mean = sum.toFloat() / n
        meanLuma = mean
        val target = (115f / mean.coerceAtLeast(6f)).coerceIn(1f, 4f)
        brightnessGain += (target - brightnessGain) * 0.25f
    }

    fun stopCamera() { provider?.unbindAll() }

    fun close() {
        closed = true
        provider?.unbindAll()
        executor.execute { engine?.close(); engine = null }
        executor.shutdown()
    }
}
