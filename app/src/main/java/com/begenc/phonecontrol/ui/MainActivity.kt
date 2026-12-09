package com.begenc.phonecontrol.ui

import android.graphics.Point
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.camera.view.PreviewView
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.begenc.phonecontrol.control.TrackingService
import com.begenc.phonecontrol.vision.FrameResult
import com.begenc.phonecontrol.vision.VisionPipeline
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

class MainActivity : ComponentActivity() {

    private val _frames = MutableSharedFlow<FrameResult>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Kurulum ekranlarında kameradan gelen işlenmiş kareler. */
    val frames: SharedFlow<FrameResult> = _frames

    private var pipeline: VisionPipeline? = null
    var resumeTick by mutableIntStateOf(0)
        private set
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF5AA9FF),
                    secondary = Color(0xFFFFC83D),
                    background = Color(0xFF0B1220),
                    surface = Color(0xFF131C2E),
                ),
            ) { App(this) }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick++
    }

    override fun onDestroy() {
        pipeline?.close(); pipeline = null
        super.onDestroy()
    }

    /** Kurulum için kamerayı açar (çalışan takip servisini durdurur: kamera tek kullanıcılıdır). */
    fun startCamera(preview: PreviewView?) {
        if (TrackingService.running.value) TrackingService.stop(this)
        val p = pipeline ?: VisionPipeline(this, this, withHands = false) { _frames.tryEmit(it) }.also { pipeline = it }
        // Servisin kamerayı bırakması için kısa bir bekleme
        main.postDelayed({ p.start(preview) }, if (TrackingService.running.value) 600 else 0)
    }

    fun stopCamera() { pipeline?.stopCamera() }

    fun requestEmbedding() { pipeline?.requestEmbedding() }

    val cameraError: String? get() = pipeline?.error

    fun keepScreenOn(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    fun realScreenSize(): Point {
        val p = Point()
        if (Build.VERSION.SDK_INT >= 30) {
            val b = windowManager.maximumWindowMetrics.bounds
            p.set(b.width(), b.height())
        } else {
            @Suppress("DEPRECATION") windowManager.defaultDisplay.getRealSize(p)
        }
        return p
    }

    fun beep(times: Int = 1) {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_MUSIC, 90)
            for (i in 0 until times) main.postDelayed({ tg.startTone(ToneGenerator.TONE_PROP_BEEP, 140) }, i * 260L)
            main.postDelayed({ tg.release() }, times * 260L + 300)
        } catch (_: Exception) {}
    }
}
