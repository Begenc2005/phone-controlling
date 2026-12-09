package com.begenc.phonecontrol.control

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.begenc.phonecontrol.R
import com.begenc.phonecontrol.data.AppSettings
import com.begenc.phonecontrol.data.BlinkAction
import com.begenc.phonecontrol.data.ProfileStore
import com.begenc.phonecontrol.data.SettingsStore
import com.begenc.phonecontrol.ui.MainActivity
import com.begenc.phonecontrol.vision.VisionPipeline
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Arka planda çalışan ön plan servisi: ön kamerayı açık tutar, kareleri işler ve
 * [ControlAccessibilityService] üzerinden imleci / tıklamaları yönetir.
 */
class TrackingService : LifecycleService(), Actuator {

    companion object {
        const val ACTION_START = "start"
        const val ACTION_STOP = "stop"
        const val ACTION_TOGGLE_PAUSE = "toggle_pause"
        private const val CHANNEL = "tracking"
        private const val NOTIF_ID = 7

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running
        private val _status = MutableStateFlow("")
        val status: StateFlow<String> = _status

        fun start(ctx: Context) = ContextCompat.startForegroundService(ctx, Intent(ctx, TrackingService::class.java).setAction(ACTION_START))
        fun stop(ctx: Context) { ctx.startService(Intent(ctx, TrackingService::class.java).setAction(ACTION_STOP)) }
    }

    private val main = Handler(Looper.getMainLooper())
    private var pipeline: VisionPipeline? = null
    private var controller: TrackingController? = null
    private lateinit var audio: AudioManager
    private var vibrator: Vibrator? = null
    @Volatile private var settings = AppSettings()
    @Volatile private var screen = intArrayOf(1080, 2400)

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        val s = SettingsStore.load(this)
        settings = s
        controller?.applySettings(s)
        pipeline?.handsEnabled = s.volumeGesture
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            when (i?.action) {
                Intent.ACTION_SCREEN_OFF -> { pipeline?.paused = true; pipeline?.stopCamera(); hideCursor() }
                Intent.ACTION_SCREEN_ON -> { pipeline?.paused = false; pipeline?.start() }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        audio = getSystemService(AUDIO_SERVICE) as AudioManager
        vibrator = if (Build.VERSION.SDK_INT >= 31) {
            (getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION") getSystemService(VIBRATOR_SERVICE) as Vibrator
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_TOGGLE_PAUSE -> {
                controller?.let { it.paused = !it.paused; if (it.paused) hideCursor() }
                updateNotification()
                return START_NOT_STICKY
            }
        }
        if (pipeline != null) return START_NOT_STICKY

        createChannel()
        ServiceCompat.startForeground(
            this, NOTIF_ID, buildNotification("Başlatılıyor…"),
            if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0,
        )

        val eye = ProfileStore.loadEye(this)
        val gaze = ProfileStore.loadGaze(this)
        if (eye == null || gaze == null) {
            _status.value = "Önce kurulumu tamamla"
            stopSelf(); return START_NOT_STICKY
        }
        settings = SettingsStore.load(this)
        SettingsStore.prefs(this).registerOnSharedPreferenceChangeListener(prefListener)
        controller = TrackingController(eye, gaze, ProfileStore.loadFace(this), settings, this)
        pipeline = VisionPipeline(this, this, withHands = true) { r -> controller?.onFrame(r) }.also {
            it.handsEnabled = settings.volumeGesture
            it.start()
        }

        ContextCompat.registerReceiver(
            this, screenReceiver,
            IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON) },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        _running.value = true
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        _running.value = false
        SettingsStore.prefs(this).unregisterOnSharedPreferenceChangeListener(prefListener)
        runCatching { unregisterReceiver(screenReceiver) }
        pipeline?.close(); pipeline = null
        controller = null
        main.post { ControlAccessibilityService.instance?.hideCursor() }
        super.onDestroy()
    }

    // ---------------- Bildirim ----------------

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL, "Göz takibi", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
        }
    }

    private fun buildNotification(text: String): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val pause = PendingIntent.getService(this, 1, Intent(this, TrackingService::class.java).setAction(ACTION_TOGGLE_PAUSE), flags)
        val stop = PendingIntent.getService(this, 2, Intent(this, TrackingService::class.java).setAction(ACTION_STOP), flags)
        val paused = controller?.paused == true
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_fg)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, if (paused) "Devam" else "Duraklat", pause)
            .addAction(0, "Durdur", stop)
            .build()
    }

    private fun updateNotification() {
        val n = buildNotification(_status.value.ifEmpty { "Aktif" })
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ID, n)
    }

    // ---------------- Actuator (kamera iş parçacığından çağrılır) ----------------

    private inline fun ui(crossinline f: ControlAccessibilityService.() -> Unit) {
        main.post { ControlAccessibilityService.instance?.f() }
    }

    override fun screenSize(): IntArray {
        ControlAccessibilityService.instance?.let { val p = it.screenSize(); screen = intArrayOf(p.x, p.y) }
        return screen
    }

    override fun cursor(x: Float, y: Float, state: CursorState, progress: Float) = ui { showCursor(x, y, state, progress) }
    override fun hideCursor() = ui { hideCursor() }
    override fun tap(x: Float, y: Float) = ui { tap(x, y) }
    override fun dragStart(x: Float, y: Float) = ui { dragStart(x, y) }
    override fun dragMove(x: Float, y: Float) = ui { dragMove(x, y) }
    override fun dragEnd(x: Float, y: Float) = ui { dragEnd(x, y) }
    override fun action(a: BlinkAction, x: Float, y: Float) = ui { perform(a, x, y) }
    override fun requestEmbedding() { pipeline?.requestEmbedding() }

    override fun volume(direction: Int) {
        main.post {
            audio.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                if (direction > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                AudioManager.FLAG_SHOW_UI,
            )
        }
    }

    override fun haptic(strong: Boolean) {
        if (!settings.haptics) return
        val v = vibrator ?: return
        v.vibrate(VibrationEffect.createOneShot(if (strong) 45 else 18, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    override fun status(text: String) {
        val a11y = if (ControlAccessibilityService.instance == null) " · Erişilebilirlik servisi kapalı!" else ""
        _status.value = text + a11y
        main.post { updateNotification() }
    }
}
