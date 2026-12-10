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
                p.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, *useCases.toTypedArray())
                error = null
            } catch (e: Exception) {
                Log.e(VisionEngine.TAG, "Kamera açılamadı", e); error = e.message ?: "camera"
            }
        }, ContextCompat.getMainExecutor(ctx))
    }

    /** Ön kameranın desteklediği, üst sınırı 30 olan ve alt sınırı en yüksek kare hızı aralığı. */
    private fun bestFpsRange(): Range<Int>? = try {
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT }
        val ranges = id?.let { cm.getCameraCharacteristics(it).get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) }
        ranges?.filter { it.upper == 30 && it.lower >= 15 }?.maxByOrNull { it.lower }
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
            listener(eng.process(bmp, tMs, runFace, handsEnabled, wantEmb))
        } catch (e: Throwable) {
            Log.e(VisionEngine.TAG, "Kare işlenemedi", e)
        } finally {
            proxy.close()
        }
    }

    /** Kareyi tekrar kullanılan bitmaplere kopyalayıp dik konuma döndürür (her karede bellek ayırmaz). */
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
        if (rot == 0) return src
        val ow = if (rot % 180 == 0) w else h
        val oh = if (rot % 180 == 0) h else w
        val out = upright?.takeIf { it.width == ow && it.height == oh } ?: Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888).also { upright = it }
        val m = Matrix().apply {
            postTranslate(-w / 2f, -h / 2f)
            postRotate(rot.toFloat())
            postTranslate(ow / 2f, oh / 2f)
        }
        Canvas(out).drawBitmap(src, m, paint)
        return out
    }

    fun stopCamera() { provider?.unbindAll() }

    fun close() {
        closed = true
        provider?.unbindAll()
        executor.execute { engine?.close(); engine = null }
        executor.shutdown()
    }
}
