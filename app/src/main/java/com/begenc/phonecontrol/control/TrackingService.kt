package com.begenc.phonecontrol.control

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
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
import com.begenc.phonecontrol.core.ScreenRotation
import com.begenc.phonecontrol.data.Action
import com.begenc.phonecontrol.data.AppSettings
import com.begenc.phonecontrol.data.ControlMode
import com.begenc.phonecontrol.data.LocaleHelper
import com.begenc.phonecontrol.data.PointerSource
import com.begenc.phonecontrol.data.ProfileStore
import com.begenc.phonecontrol.data.SettingsStore
import com.begenc.phonecontrol.ui.MainActivity
import com.begenc.phonecontrol.vision.VisionPipeline
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Hangi kurulum adımları eksik. */
object Readiness {
    class State(val camera: Boolean, val accessibility: Boolean, val face: Boolean, val eyes: Boolean, val gaze: Boolean, val hand: Boolean) {
        /** Göz modu: kırpma kalibrasyonu + (bakış kalibrasyonu ya da baş ile işaretleme). El modu: çimdik kalibrasyonu isteğe bağlı. */
        fun ready(mode: ControlMode, s: com.begenc.phonecontrol.data.AppSettings) = camera && accessibility && face &&
            (if (mode == ControlMode.EYE) eyeReady(s) else true)

        fun eyeReady(s: com.begenc.phonecontrol.data.AppSettings) =
            eyes && (gaze || (s.eyeMode == com.begenc.phonecontrol.data.EyeMode.POINT && s.pointerSource == PointerSource.HEAD))
    }

    fun check(ctx: Context) = State(
        camera = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        accessibility = ControlAccessibilityService.isEnabled(ctx),
        face = ProfileStore.loadFace(ctx) != null,
        eyes = ProfileStore.loadEye(ctx) != null,
        gaze = ProfileStore.loadGaze(ctx) != null,
        hand = ProfileStore.loadHand(ctx) != null,
    )
}

/**
 * Arka planda çalışan ön plan servisi: ön kamerayı açık tutar, seçili moda (göz VEYA el) göre
 * kareleri işler ve [ControlAccessibilityService] ile imleci yönetir. Aynı anda yalnızca bir mod çalışır.
 */
class TrackingService : LifecycleService(), Actuator {

    companion object {
        const val ACTION_START = "start"
        const val ACTION_STOP = "stop"
        const val ACTION_TOGGLE_PAUSE = "pause"
        const val ACTION_SWITCH_MODE = "switch"
        private const val CHANNEL = "tracking"
        private const val NOTIF_ID = 7

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running
        private val _status = MutableStateFlow(Status.STARTING)
        val status: StateFlow<Status> = _status

        fun start(ctx: Context) = ContextCompat.startForegroundService(ctx, Intent(ctx, TrackingService::class.java).setAction(ACTION_START))
        fun stop(ctx: Context) { if (_running.value) ctx.startService(Intent(ctx, TrackingService::class.java).setAction(ACTION_STOP)) }
    }

    private val main = Handler(Looper.getMainLooper())
    private var pipeline: VisionPipeline? = null
    @Volatile private var controller: ModeController? = null
    private var mode = ControlMode.EYE
    private var profileVersion = 0
    private lateinit var audio: AudioManager
    private var vibrator: Vibrator? = null
    @Volatile private var settings = AppSettings()
    @Volatile private var natural = intArrayOf(1080, 2400)
    @Volatile private var rotation = 0
    private var pxPerMm = 16f

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(LocaleHelper.wrap(newBase))

    private val settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        val s = SettingsStore.load(this)
        val modeChanged = s.mode != mode || s.pointerSource != settings.pointerSource || s.eyeMode != settings.eyeMode
        settings = s
        if (modeChanged) rebuild() else controller?.applySettings(s)
        updateNotification()
    }

    private val profileListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> main.post { rebuild() } }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            when (i?.action) {
                Intent.ACTION_SCREEN_OFF -> { pipeline?.paused = true; pipeline?.stopCamera(); hideCursor() }
                Intent.ACTION_USER_PRESENT, Intent.ACTION_SCREEN_ON -> { if (pipeline?.paused == true) { pipeline?.paused = false; pipeline?.start() } }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        audio = getSystemService(AUDIO_SERVICE) as AudioManager
        vibrator = if (Build.VERSION.SDK_INT >= 31) (getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        else @Suppress("DEPRECATION") (getSystemService(VIBRATOR_SERVICE) as Vibrator)
        val dm = resources.displayMetrics
        val dpi = (dm.xdpi + dm.ydpi) / 2f
        pxPerMm = (if (dpi > dm.densityDpi * 0.6f && dpi < dm.densityDpi * 1.6f) dpi else dm.densityDpi.toFloat()) / 25.4f
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_TOGGLE_PAUSE -> {
                controller?.let { it.paused = !it.paused; if (it.paused) hideCursor() }
                updateNotification(); return START_NOT_STICKY
            }
            ACTION_SWITCH_MODE -> {
                SettingsStore.update(this) { it.copy(mode = if (it.mode == ControlMode.EYE) ControlMode.HAND else ControlMode.EYE) }
                return START_NOT_STICKY
            }
        }
        if (pipeline != null) return START_NOT_STICKY

        createChannel()
        try {
            ServiceCompat.startForeground(
                this, NOTIF_ID, buildNotification(),
                if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0,
            )
        } catch (e: Exception) { stopSelf(); return START_NOT_STICKY }

        settings = SettingsStore.load(this)
        SettingsStore.prefs(this).registerOnSharedPreferenceChangeListener(settingsListener)
        ProfileStore.prefs(this).registerOnSharedPreferenceChangeListener(profileListener)
        pipeline = VisionPipeline(this, this) { r -> controller?.onFrame(r) }
        rebuild()
        pipeline?.start()
        ContextCompat.registerReceiver(
            this, screenReceiver,
            IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT) },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        _running.value = true
        return START_NOT_STICKY
    }

    /** Seçili moda göre kontrolcüyü kurar (modlar asla birlikte çalışmaz). */
    private fun rebuild() {
        val p = pipeline ?: return
        val s = settings
        mode = s.mode
        hideCursor()
        main.post { ControlAccessibilityService.instance?.endDragHere() }
        val face = ProfileStore.loadFace(this)
        val c: ModeController? = when (s.mode) {
            ControlMode.EYE -> ProfileStore.loadEye(this)?.let { eye ->
                val gaze = ProfileStore.loadGaze(this)
                if (gaze == null && (s.pointerSource == PointerSource.GAZE || s.eyeMode == com.begenc.phonecontrol.data.EyeMode.JOYSTICK)) null
                else EyeController(eye, gaze, face, s, this)
            }
            ControlMode.HAND -> HandController(ProfileStore.loadHand(this) ?: com.begenc.phonecontrol.core.HandProfile.DEFAULT, face, s, this)
        }
        p.faceRun = if (s.mode == ControlMode.EYE) VisionPipeline.FaceRun.EVERY_FRAME else VisionPipeline.FaceRun.ON_REQUEST
        p.handsEnabled = s.mode == ControlMode.HAND
        controller = c
        _status.value = if (c == null) Status.NEEDS_SETUP else Status.STARTING
        updateNotification()
    }

    override fun onDestroy() {
        _running.value = false
        SettingsStore.prefs(this).unregisterOnSharedPreferenceChangeListener(settingsListener)
        ProfileStore.prefs(this).unregisterOnSharedPreferenceChangeListener(profileListener)
        runCatching { unregisterReceiver(screenReceiver) }
        controller = null
        pipeline?.close(); pipeline = null
        main.post { ControlAccessibilityService.instance?.stopOverlay() }
        super.onDestroy()
    }

    // ---------------- Bildirim ----------------

    private fun createChannel() {
        val ch = NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW)
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
    }

    private fun statusText(s: Status): String = getString(
        when (s) {
            Status.STARTING -> R.string.status_starting
            Status.ACTIVE -> if (mode == ControlMode.EYE) R.string.status_active_eye else R.string.status_active_hand
            Status.PAUSED -> R.string.status_paused
            Status.NO_FACE -> R.string.status_no_face
            Status.NO_HAND -> R.string.status_no_hand
            Status.WRONG_FACE -> R.string.status_wrong_face
            Status.NEEDS_SETUP -> R.string.status_needs_setup
        },
    )

    private fun buildNotification(): Notification {
        val fl = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        fun svc(a: String, code: Int) = PendingIntent.getService(this, code, Intent(this, TrackingService::class.java).setAction(a), fl)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), fl)
        val paused = controller?.paused == true
        val a11y = ControlAccessibilityService.instance != null
        val text = if (!a11y) getString(R.string.status_a11y_off) else statusText(_status.value)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(if (mode == ControlMode.EYE) R.drawable.ic_stat_eye else R.drawable.ic_stat_hand)
            .setContentTitle(getString(if (mode == ControlMode.EYE) R.string.mode_eye else R.string.mode_hand))
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .setColor(0xFF6E7BFF.toInt())
            .addAction(0, getString(if (paused) R.string.resume else R.string.pause), svc(ACTION_TOGGLE_PAUSE, 1))
            .addAction(0, getString(if (mode == ControlMode.EYE) R.string.switch_to_hand else R.string.switch_to_eye), svc(ACTION_SWITCH_MODE, 3))
            .addAction(0, getString(R.string.stop), svc(ACTION_STOP, 2))
            .build()
    }

    private fun updateNotification() {
        if (!_running.value && pipeline == null) return
        runCatching { (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ID, buildNotification()) }
    }

    // ---------------- Actuator (görüntü iş parçacığından) ----------------

    private inline fun ui(crossinline f: ControlAccessibilityService.() -> Unit) { main.post { ControlAccessibilityService.instance?.f() } }

    private fun toDisplay(x: Float, y: Float): FloatArray = ScreenRotation.toDisplay(x, y, natural[0], natural[1], rotation)

    override fun screenSize(): IntArray {
        ControlAccessibilityService.instance?.let { s ->
            val p = s.naturalSize(); natural = intArrayOf(p.x, p.y); rotation = s.rotation()
        }
        return natural
    }

    override fun pxPerMm() = pxPerMm

    private fun tau(): Float = if (mode == ControlMode.EYE) 40f + 50f * settings.eyeSmooth else 22f + 40f * settings.handSmooth
    private fun magnetPx() = 5.5f * pxPerMm

    override fun cursor(x: Float, y: Float, state: CursorState, progress: Float) {
        val d = toDisplay(x, y); val tau = tau(); val mag = settings.magnet; val r = magnetPx()
        ui { showCursor(d[0], d[1], state, progress, tau, mag, r) }
    }

    override fun hideCursor() { ui { hideCursor() } }
    override fun hud(h: com.begenc.phonecontrol.core.Hud?) { ui { setHud(h) } }
    override fun tap(x: Float, y: Float) { val d = toDisplay(x, y); val m = settings.magnet; val r = magnetPx(); ui { tap(d[0], d[1], m, r) }; click() }
    override fun dragStart(x: Float, y: Float) { val d = toDisplay(x, y); ui { dragStart(d[0], d[1]) } }
    override fun dragMove(x: Float, y: Float) { val d = toDisplay(x, y); ui { dragMove(d[0], d[1]) } }
    override fun dragEnd(x: Float, y: Float) { val d = toDisplay(x, y); ui { dragEnd(d[0], d[1]) } }

    override fun action(a: Action, x: Float, y: Float) {
        when (a) {
            Action.VOLUME_UP -> volume(+1)
            Action.VOLUME_DOWN -> volume(-1)
            else -> { val d = toDisplay(x, y); ui { perform(a, d[0], d[1]) } }
        }
    }

    override fun requestEmbedding() { pipeline?.requestEmbedding() }

    override fun volume(direction: Int) {
        main.post { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (direction > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI) }
    }

    private fun click() { if (settings.sounds) main.post { audio.playSoundEffect(AudioManager.FX_KEY_CLICK, 0.6f) } }

    override fun feedback(strong: Boolean) {
        if (!settings.haptics) return
        val v = vibrator ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) v.vibrate(VibrationEffect.createPredefined(if (strong) VibrationEffect.EFFECT_HEAVY_CLICK else VibrationEffect.EFFECT_TICK))
            else v.vibrate(VibrationEffect.createOneShot(if (strong) 40 else 15, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    override fun status(s: Status) {
        if (_status.value != s) { _status.value = s; main.post { updateNotification() } }
    }
}
