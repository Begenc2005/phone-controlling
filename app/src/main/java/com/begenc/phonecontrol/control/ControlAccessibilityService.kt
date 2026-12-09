package com.begenc.phonecontrol.control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Point
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.begenc.phonecontrol.data.BlinkAction
import kotlin.math.abs

/**
 * Ekrana ok imlecini çizer ve tıklama / sürükleme / sistem eylemlerini enjekte eder.
 * Tüm public metotlar ana iş parçacığında çağrılmalıdır.
 */
class ControlAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var instance: ControlAccessibilityService? = null
            private set

        fun isEnabled(ctx: Context): Boolean {
            val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            val me = "${ctx.packageName}/${ControlAccessibilityService::class.java.name}"
            val meShort = "${ctx.packageName}/.control.ControlAccessibilityService"
            return enabled.split(':').any { it.equals(me, true) || it.equals(meShort, true) }
        }

        private const val SEG_MS = 50L
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var cursor: CursorView? = null
    private var lp: WindowManager.LayoutParams? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        hideCursor()
        super.onDestroy()
    }

    // ---------------- İmleç ----------------

    fun screenSize(): Point {
        val p = Point()
        if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds
            p.set(b.width(), b.height())
        } else {
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealSize(p)
        }
        return p
    }

    fun showCursor(x: Float, y: Float, state: CursorState, progress: Float) {
        var v = cursor
        if (v == null) {
            v = CursorView(this)
            val params = WindowManager.LayoutParams(
                v.sizePx, v.sizePx,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                if (Build.VERSION.SDK_INT >= 28) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            try { wm.addView(v, params) } catch (_: Exception) { return }
            cursor = v; lp = params
        }
        v.state = state
        v.progress = progress
        val params = lp ?: return
        params.x = (x - v.pad).toInt()
        params.y = (y - v.pad).toInt()
        try { wm.updateViewLayout(v, params) } catch (_: Exception) {}
    }

    fun hideCursor() {
        cursor?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        cursor = null; lp = null
    }

    // ---------------- Dokunma ----------------

    fun tap(x: Float, y: Float) {
        cancelDrag()
        val path = Path().apply { moveTo(x.coerceAtLeast(0f), y.coerceAtLeast(0f)) }
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build()
        dispatchGesture(g, null, main)
    }

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long) {
        cancelDrag()
        val path = Path().apply {
            moveTo(x1.coerceAtLeast(0f), y1.coerceAtLeast(0f)); lineTo(x2.coerceAtLeast(0f), y2.coerceAtLeast(0f))
        }
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, durationMs)).build(), null, main)
    }

    // Sürükleme: parmak kalkmadan ardışık 50 ms'lik parçalar (continueStroke) gönderilir.
    private var dragActive = false
    private var dragInFlight = false
    private var dragStroke: GestureDescription.StrokeDescription? = null
    private var lastX = 0f; private var lastY = 0f
    private var pendX = 0f; private var pendY = 0f; private var hasPending = false
    private var endPending = false
    private var flip = false
    private var dragGen = 0

    fun dragStart(x: Float, y: Float) {
        cancelDrag()
        dragActive = true
        lastX = x.coerceAtLeast(0f); lastY = y.coerceAtLeast(0f)
        dragStroke = null
        sendSegment(lastX, lastY, true)
    }

    fun dragMove(x: Float, y: Float) {
        if (!dragActive) return
        pendX = x; pendY = y; hasPending = true
        if (!dragInFlight) pump()
    }

    fun dragEnd(x: Float, y: Float) {
        if (!dragActive) return
        pendX = x; pendY = y; hasPending = true; endPending = true
        if (!dragInFlight) pump()
    }

    private fun cancelDrag() {
        dragActive = false; dragInFlight = false; dragStroke = null
        hasPending = false; endPending = false; dragGen++
    }

    private fun pump() {
        if (!dragActive || dragInFlight) return
        val tx = if (hasPending) pendX else lastX
        val ty = if (hasPending) pendY else lastY
        hasPending = false
        if (endPending) {
            endPending = false
            sendSegment(tx, ty, false)
            dragActive = false
        } else {
            sendSegment(tx, ty, true) // hareket yoksa aynı yerde basılı tutmaya devam
        }
    }

    private fun sendSegment(toX: Float, toY: Float, willContinue: Boolean) {
        var tx = toX.coerceAtLeast(0f); var ty = toY.coerceAtLeast(0f)
        if (abs(tx - lastX) < 0.5f && abs(ty - lastY) < 0.5f) {
            // Boş yol kabul edilmez; görünmez 0.6 px'lik titreşimle aynı noktada kalınır.
            tx = lastX + if (flip) 0.6f else -0.6f
            if (tx < 0f) tx = lastX + 0.6f
            ty = lastY; flip = !flip
        }
        val path = Path().apply { moveTo(lastX, lastY); lineTo(tx, ty) }
        val prev = dragStroke
        val stroke = try {
            if (prev == null) GestureDescription.StrokeDescription(path, 0, SEG_MS, willContinue)
            else prev.continueStroke(path, 0, SEG_MS, willContinue)
        } catch (_: Exception) { cancelDrag(); return }
        dragStroke = if (willContinue) stroke else null
        lastX = tx; lastY = ty
        dragInFlight = true
        val gen = dragGen
        val ok = dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                if (gen != dragGen) return
                dragInFlight = false
                pump()
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                if (gen != dragGen) return
                cancelDrag()
            }
        }, main)
        if (!ok) cancelDrag()
    }

    // ---------------- Sistem eylemleri ----------------

    fun perform(action: BlinkAction, x: Float, y: Float) {
        val size = screenSize()
        when (action) {
            BlinkAction.BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
            BlinkAction.HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
            BlinkAction.RECENTS -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            BlinkAction.NOTIFICATIONS -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            BlinkAction.QUICK_SETTINGS -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            BlinkAction.SCREENSHOT -> if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
            BlinkAction.LOCK_SCREEN -> if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            BlinkAction.SCROLL_DOWN -> {
                val sx = x.coerceIn(size.x * 0.1f, size.x * 0.9f)
                swipe(sx, size.y * 0.72f, sx, size.y * 0.32f, 280)
            }
            BlinkAction.SCROLL_UP -> {
                val sx = x.coerceIn(size.x * 0.1f, size.x * 0.9f)
                swipe(sx, size.y * 0.32f, sx, size.y * 0.72f, 280)
            }
            BlinkAction.NONE, BlinkAction.TOGGLE_PAUSE -> Unit
        }
    }
}
