package com.begenc.phonecontrol.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Surface
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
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
import kotlin.math.hypot

class FrameResult(
    val tMs: Long,
    val face: FaceObs?,
    val hand: HandObs?,
    val embedding: FloatArray?,
)

/** MediaPipe yüz + el modelleri ve MobileFaceNet. Tek bir iş parçacığından kullanılmalıdır. */
class VisionEngine(ctx: Context, withHands: Boolean) : AutoCloseable {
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
            .build(),
    )
    private val hands: HandLandmarker? = if (!withHands) null else HandLandmarker.createFromOptions(
        ctx,
        HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath("hand_landmarker.task").setDelegate(Delegate.CPU).build())
            .setRunningMode(RunningMode.VIDEO)
            .setNumHands(1)
            .setMinHandDetectionConfidence(0.5f)
            .setMinHandPresenceConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .build(),
    )
    val embedder: FaceEmbedder? = try { FaceEmbedder(ctx) } catch (e: Exception) {
        Log.e(TAG, "Yüz tanıma modeli yüklenemedi", e); null
    }
    private var lastTs = 0L

    fun process(bmp: Bitmap, runHands: Boolean, wantEmbedding: Boolean): FrameResult {
        var ts = SystemClock.uptimeMillis()
        if (ts <= lastTs) ts = lastTs + 1
        lastTs = ts
        val img = BitmapImageBuilder(bmp).build()
        val w = bmp.width; val h = bmp.height

        var faceObs: FaceObs? = null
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
            faceObs = FaceObs(w, h, px, py, bl, br)
        }

        var handObs: HandObs? = null
        if (runHands && hands != null) {
            val hl = hands.detectForVideo(img, ts).landmarks().firstOrNull()
            if (hl != null && hl.size >= 21) {
                fun x(i: Int) = hl[i].x() * w
                fun y(i: Int) = hl[i].y() * h
                val size = hypot(x(9) - x(0), y(9) - y(0)).coerceAtLeast(1f)
                val pinch = hypot(x(4) - x(8), y(4) - y(8)) / size
                handObs = HandObs(pinch, (hl[4].y() + hl[8].y()) / 2f)
            }
        }

        val emb = if (wantEmbedding && faceObs != null) embedder?.embed(bmp, faceObs) else null
        return FrameResult(ts, faceObs, handObs, emb)
    }

    override fun close() {
        face.close(); hands?.close(); embedder?.close()
    }

    companion object { const val TAG = "VisionEngine" }
}

/**
 * Ön kamera (CameraX) → [VisionEngine] → [listener]. Tüm işleme tek bir arka plan
 * iş parçacığında yapılır; listener da o iş parçacığında çağrılır.
 */
class VisionPipeline(
    private val ctx: Context,
    private val owner: LifecycleOwner,
    private val withHands: Boolean,
    private val listener: (FrameResult) -> Unit,
) {
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private var engine: VisionEngine? = null
    private var provider: ProcessCameraProvider? = null
    private val embedRequest = AtomicBoolean(false)
    @Volatile var handsEveryN = 3
    @Volatile var handsEnabled = true
    @Volatile var paused = false
    @Volatile var error: String? = null
    private var frameNo = 0L
    @Volatile private var closed = false

    /** Bir sonraki yüzlü karede gömme (kimlik vektörü) hesaplansın. */
    fun requestEmbedding() = embedRequest.set(true)

    val hasEmbedder: Boolean get() = engine?.embedder != null

    fun start(previewView: PreviewView? = null) {
        executor.execute {
            if (engine == null && !closed) {
                engine = try { VisionEngine(ctx, withHands) } catch (e: Exception) {
                    Log.e(VisionEngine.TAG, "Model yüklenemedi", e); error = "Model yüklenemedi: ${e.message}"; null
                }
            }
        }
        val fut = ProcessCameraProvider.getInstance(ctx)
        fut.addListener({
            if (closed) return@addListener
            val p = fut.get(); provider = p
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder().setResolutionStrategy(
                        ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                    ).build(),
                )
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setTargetRotation(Surface.ROTATION_0)
                .build()
            analysis.setAnalyzer(executor) { proxy ->
                try {
                    val eng = engine
                    if (paused || eng == null || closed) return@setAnalyzer
                    val raw = proxy.toBitmap()
                    val rot = proxy.imageInfo.rotationDegrees
                    val bmp = if (rot == 0) raw else Bitmap.createBitmap(
                        raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(rot.toFloat()) }, true,
                    )
                    frameNo++
                    val runHands = withHands && handsEnabled && frameNo % handsEveryN == 0L
                    val result = eng.process(bmp, runHands, embedRequest.getAndSet(false))
                    listener(result)
                } catch (e: Exception) {
                    Log.e(VisionEngine.TAG, "Kare işlenemedi", e)
                } finally {
                    proxy.close()
                }
            }
            val useCases = mutableListOf<UseCase>(analysis)
            if (previewView != null) {
                useCases += Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            }
            try {
                p.unbindAll()
                p.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, *useCases.toTypedArray())
            } catch (e: Exception) {
                Log.e(VisionEngine.TAG, "Kamera açılamadı", e); error = "Kamera açılamadı: ${e.message}"
            }
        }, ContextCompat.getMainExecutor(ctx))
    }

    /** Kamerayı kapatır (motor hazır kalır, tekrar [start] edilebilir). */
    fun stopCamera() {
        provider?.unbindAll()
    }

    fun close() {
        closed = true
        provider?.unbindAll()
        executor.execute { engine?.close(); engine = null }
        executor.shutdown()
    }
}
