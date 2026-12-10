package com.begenc.phonecontrol.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Point
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.camera.view.PreviewView
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.begenc.phonecontrol.control.TrackingService
import com.begenc.phonecontrol.data.AppSettings
import com.begenc.phonecontrol.data.LocaleHelper
import com.begenc.phonecontrol.data.SettingsStore
import com.begenc.phonecontrol.ui.theme.AppTheme
import com.begenc.phonecontrol.ui.theme.isDark
import com.begenc.phonecontrol.vision.FrameResult
import com.begenc.phonecontrol.vision.VisionPipeline
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onEach

class MainActivity : ComponentActivity() {

    private val _frames = MutableSharedFlow<FrameResult>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Kurulum ekranlarında kameradan gelen işlenmiş kareler (görüntü iş parçacığından yayınlanır). */
    val frames: SharedFlow<FrameResult> = _frames

    private var pipeline: VisionPipeline? = null
    var resumeTick by mutableIntStateOf(0)
        private set
    private val main = Handler(Looper.getMainLooper())

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(LocaleHelper.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Dil değişince arayüzü yeniden oluştur
        SettingsStore.flow(this).map { it.language }.distinctUntilChanged().drop(1).onEach { recreate() }.launchIn(lifecycleScope)
        setContent {
            val settings by remember { SettingsStore.flow(this) }.collectAsState(initial = SettingsStore.load(this))
            val dark = isDark(settings.theme)
            LaunchedEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                    navigationBarStyle = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                )
            }
            AppTheme(settings.theme) { AppRoot(this, settings) }
        }
    }

    override fun onResume() { super.onResume(); resumeTick++ }

    override fun onDestroy() { pipeline?.close(); pipeline = null; super.onDestroy() }

    val settings: AppSettings get() = SettingsStore.load(this)

    /** Kurulum için kamerayı açar. Kamera tek kullanıcılı olduğundan çalışan takip durdurulur. */
    fun startCamera(preview: PreviewView?, face: Boolean = true, hands: Boolean = false) {
        val wasRunning = TrackingService.running.value
        if (wasRunning) TrackingService.stop(this)
        val p = pipeline ?: VisionPipeline(this, this) { _frames.tryEmit(it) }.also { pipeline = it }
        p.faceRun = if (face) VisionPipeline.FaceRun.EVERY_FRAME else VisionPipeline.FaceRun.ON_REQUEST
        p.handsEnabled = hands
        main.postDelayed({ p.start(preview) }, if (wasRunning) 700 else 0)
    }

    private var cameraUsers = 0

    /** Kurulum ekranı açıldı: kamera ve ekran açık kalsın. */
    fun acquireCamera() {
        cameraUsers++
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /** Kurulum ekranı kapandı. Geçiş animasyonunda yeni ekran zaten kamerayı aldıysa kapatılmaz. */
    fun releaseCamera() {
        cameraUsers = (cameraUsers - 1).coerceAtLeast(0)
        if (cameraUsers == 0) {
            pipeline?.stopCamera()
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
    fun requestEmbedding() { pipeline?.requestEmbedding() }

    /** Testler için: kameradan gelmiş gibi kare yayınla. */
    internal fun emitFrameForTest(r: FrameResult) { _frames.tryEmit(r) }
    val cameraError: String? get() = pipeline?.error

    /** Doğal (dik) yönelimde gerçek ekran boyutu. */
    fun naturalScreenSize(): Point {
        val p = Point()
        if (Build.VERSION.SDK_INT >= 30) windowManager.maximumWindowMetrics.bounds.let { p.set(it.width(), it.height()) }
        else @Suppress("DEPRECATION") windowManager.defaultDisplay.getRealSize(p)
        @Suppress("DEPRECATION") val r = windowManager.defaultDisplay.rotation
        if (r == Surface.ROTATION_90 || r == Surface.ROTATION_270) p.set(p.y, p.x)
        if (p.x <= 0 || p.y <= 0) resources.displayMetrics.let { p.set(minOf(it.widthPixels, it.heightPixels), maxOf(it.widthPixels, it.heightPixels)) }
        return p
    }

    fun pxPerMm(): Float {
        val dm = resources.displayMetrics
        val dpi = (dm.xdpi + dm.ydpi) / 2f
        return (if (dpi > dm.densityDpi * 0.6f && dpi < dm.densityDpi * 1.6f) dpi else dm.densityDpi.toFloat()) / 25.4f
    }

    fun beep(times: Int = 1) {
        if (!settings.sounds) return
        try {
            val tg = ToneGenerator(AudioManager.STREAM_MUSIC, 70)
            for (i in 0 until times) main.postDelayed({ tg.startTone(ToneGenerator.TONE_PROP_BEEP, 120) }, i * 220L)
            main.postDelayed({ tg.release() }, times * 220L + 300)
        } catch (_: Exception) {}
    }
}
