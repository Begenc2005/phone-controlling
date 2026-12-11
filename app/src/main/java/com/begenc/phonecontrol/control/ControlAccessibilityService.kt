package com.begenc.phonecontrol.control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.Surface
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.begenc.phonecontrol.data.Action
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/**
 * İmleç katmanını çizer, dokunma/sürükleme/sistem eylemlerini enjekte eder ve tıklanabilir
 * öğeleri izleyerek "hedefe yapışma" sağlar. Public metotlar ana iş parçacığında çağrılmalı.
 */
class ControlAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var instance: ControlAccessibilityService? = null
            private set

        fun isEnabled(ctx: Context): Boolean {
            val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            val full = "${ctx.packageName}/${ControlAccessibilityService::class.java.name}"
            val short = "${ctx.packageName}/.control.ControlAccessibilityService"
            return enabled.split(':').any { it.equals(full, true) || it.equals(short, true) }
        }

        private const val SEG_MS = 40L
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var overlay: CursorOverlayView? = null
    val targets = TargetFinder(this)

    override fun onServiceConnected() {
        super.onServiceConnected()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (overlay != null) targets.requestRefresh()
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        removeOverlay()
        targets.close()
        super.onDestroy()
    }

    // ---------------- Ekran ----------------

    fun rotation(): Int = @Suppress("DEPRECATION") wm.defaultDisplay.rotation

    /** Doğal (dik) yönelimde ekran boyutu. */
    fun naturalSize(): Point {
        val p = Point()
        if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds; p.set(b.width(), b.height())
        } else {
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealSize(p)
        }
        val r = rotation()
        if (r == Surface.ROTATION_90 || r == Surface.ROTATION_270) p.set(p.y, p.x)
        if (p.x <= 0 || p.y <= 0) resources.displayMetrics.let { p.set(minOf(it.widthPixels, it.heightPixels), maxOf(it.widthPixels, it.heightPixels)) }
        return p
    }

    // ---------------- İmleç ----------------

    private fun ensureOverlay(): CursorOverlayView? {
        overlay?.let { return it }
        val v = CursorOverlayView(this)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            if (Build.VERSION.SDK_INT >= 30) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        return try { wm.addView(v, lp); overlay = v; targets.requestRefresh(); v } catch (_: Exception) { null }
    }

    private fun removeOverlay() {
        overlay?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        overlay = null
    }

    fun showCursor(x: Float, y: Float, state: CursorState, progress: Float, tauMs: Float, magnet: Boolean, magnetRadiusPx: Float) {
        val v = ensureOverlay() ?: return
        v.tauMs = tauMs
        v.state = state; v.progress = progress
        v.setTarget(x, y)
        v.setHighlight(if (magnet && state != CursorState.DRAGGING && state != CursorState.PAUSED) targets.find(x, y, magnetRadiusPx)?.rect else null)
    }

    fun hideCursor() { overlay?.hide() }

    fun setHud(h: com.begenc.phonecontrol.core.Hud?) { if (h == null) overlay?.setHud(null) else ensureOverlay()?.setHud(h) }

    fun stopOverlay() = removeOverlay()

    // ---------------- Dokunma ----------------

    /** Hedefe yapışarak dokun. */
    fun tap(x: Float, y: Float, magnet: Boolean, magnetRadiusPx: Float) {
        var px = x; var py = y
        if (magnet) targets.find(x, y, magnetRadiusPx)?.let { px = it.x; py = it.y }
        cancelDrag()
        val path = Path().apply { moveTo(px.coerceAtLeast(0f), py.coerceAtLeast(0f)) }
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 55)).build(), null, main)
        overlay?.showRipple(px, py)
    }

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long) {
        cancelDrag()
        val path = Path().apply { moveTo(max(0f, x1), max(0f, y1)); lineTo(max(0f, x2), max(0f, y2)) }
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, durationMs)).build(), null, main)
    }

    // Sürükleme: parmak kalkmadan ardışık 40 ms'lik parçalar (continueStroke).
    private var dragActive = false
    private var inFlight = false
    private var stroke: GestureDescription.StrokeDescription? = null
    private var lastX = 0f; private var lastY = 0f
    private var pendX = 0f; private var pendY = 0f; private var hasPending = false
    private var endPending = false
    private var flip = false
    private var gen = 0

    fun dragStart(x: Float, y: Float) {
        cancelDrag()
        dragActive = true
        lastX = max(0f, x); lastY = max(0f, y)
        stroke = null
        send(lastX, lastY, true)
    }

    fun dragMove(x: Float, y: Float) {
        if (!dragActive) return
        pendX = x; pendY = y; hasPending = true
        if (!inFlight) pump()
    }

    fun dragEnd(x: Float, y: Float) {
        if (!dragActive) return
        pendX = x; pendY = y; hasPending = true; endPending = true
        if (!inFlight) pump()
    }

    /** Süren bir sürüklemeyi bulunduğu yerde bitir (mod değişimi vb.). */
    fun endDragHere() { if (dragActive) dragEnd(lastX, lastY) }

    private fun cancelDrag() { dragActive = false; inFlight = false; stroke = null; hasPending = false; endPending = false; gen++ }

    private fun pump() {
        if (!dragActive || inFlight) return
        val tx = if (hasPending) pendX else lastX
        val ty = if (hasPending) pendY else lastY
        hasPending = false
        if (endPending) { endPending = false; send(tx, ty, false); dragActive = false } else send(tx, ty, true)
    }

    private fun send(toX: Float, toY: Float, willContinue: Boolean) {
        var tx = max(0f, toX); var ty = max(0f, toY)
        // Bir parçada en fazla ~60 px: hızlı imleç sıçramaları uygulamalarda "fırlatma" yaratmasın
        val dist = hypot(tx - lastX, ty - lastY)
        val maxStep = 60f
        if (dist > maxStep && willContinue) { tx = lastX + (tx - lastX) * maxStep / dist; ty = lastY + (ty - lastY) * maxStep / dist; pendX = toX; pendY = toY; hasPending = true }
        if (abs(tx - lastX) < 0.5f && abs(ty - lastY) < 0.5f) {
            tx = lastX + if (flip) 0.6f else -0.6f
            if (tx < 0f) tx = lastX + 0.6f
            ty = lastY; flip = !flip
        }
        val path = Path().apply { moveTo(lastX, lastY); lineTo(tx, ty) }
        val prev = stroke
        val s = try {
            if (prev == null) GestureDescription.StrokeDescription(path, 0, SEG_MS, willContinue)
            else prev.continueStroke(path, 0, SEG_MS, willContinue)
        } catch (_: Exception) { cancelDrag(); return }
        stroke = if (willContinue) s else null
        lastX = tx; lastY = ty
        inFlight = true
        val g = gen
        val ok = dispatchGesture(GestureDescription.Builder().addStroke(s).build(), object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) { if (g == gen) { inFlight = false; pump() } }
            override fun onCancelled(gestureDescription: GestureDescription?) { if (g == gen) cancelDrag() }
        }, main)
        if (!ok) cancelDrag()
    }

    // ---------------- Sistem eylemleri ----------------

    fun perform(a: Action, x: Float, y: Float) {
        val p = Point()
        if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds.let { p.set(it.width(), it.height()) }
        else @Suppress("DEPRECATION") wm.defaultDisplay.getRealSize(p)
        val sx = x.coerceIn(p.x * 0.15f, p.x * 0.85f)
        when (a) {
            Action.BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
            Action.HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
            Action.RECENTS -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            Action.NOTIFICATIONS -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            Action.QUICK_SETTINGS -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            Action.SCREENSHOT -> if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
            Action.LOCK_SCREEN -> if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            Action.SCROLL_DOWN -> swipe(sx, p.y * 0.70f, sx, p.y * 0.30f, 300)
            Action.SCROLL_UP -> swipe(sx, p.y * 0.30f, sx, p.y * 0.70f, 300)
            Action.VOLUME_UP, Action.VOLUME_DOWN, Action.NONE, Action.TOGGLE_PAUSE -> Unit
        }
    }
}

/**
 * Ekrandaki tıklanabilir öğelerin konumlarını arka planda toplar; imlece en uygun hedefi bulur.
 * İmleç bir öğenin içindeyse o öğe; değilse belirli yarıçaptaki en yakın küçük öğe seçilir.
 */
class TargetFinder(private val service: AccessibilityService) {
    class Target(val rect: Rect, val x: Float, val y: Float)

    private val thread = HandlerThread("targets").apply { start() }
    private val handler = Handler(thread.looper)
    @Volatile private var rects: List<Rect> = emptyList()
    @Volatile private var scheduled = false
    private var lastRun = 0L

    fun requestRefresh() {
        if (scheduled) return
        scheduled = true
        val wait = max(0L, 250L - (SystemClock.uptimeMillis() - lastRun))
        handler.postDelayed({ scheduled = false; lastRun = SystemClock.uptimeMillis(); refresh() }, wait)
    }

    fun close() = thread.quitSafely()

    private fun refresh() {
        val out = ArrayList<Rect>()
        try {
            val covered = ArrayList<Rect>()
            val wins = service.windows
            if (wins.isNullOrEmpty()) {
                service.rootInActiveWindow?.let { collect(it, out, covered, 0) }
            } else {
                for (w in wins.sortedByDescending { it.layer }) { // üstten alta
                    if (w.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue
                    val root = w.root ?: continue
                    collect(root, out, covered, 0)
                    val b = Rect(); w.getBoundsInScreen(b); covered += b
                }
            }
        } catch (_: Exception) {}
        rects = out
    }

    private fun collect(n: AccessibilityNodeInfo, out: ArrayList<Rect>, covered: List<Rect>, depth: Int) {
        if (depth > 45 || out.size > 700) return
        if (!n.isVisibleToUser) return
        if (n.isClickable || n.isLongClickable || n.isCheckable || n.isEditable) {
            val r = Rect(); n.getBoundsInScreen(r)
            val dm = service.resources.displayMetrics
            val tooBig = r.width().toLong() * r.height() > dm.widthPixels.toLong() * dm.heightPixels * 0.35
            if (!tooBig && r.width() > 4 && r.height() > 4 && covered.none { it.contains(r.centerX(), r.centerY()) }) out += r
        }
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            collect(c, out, covered, depth + 1)
            @Suppress("DEPRECATION") if (Build.VERSION.SDK_INT < 33) c.recycle()
        }
    }

    fun find(x: Float, y: Float, radius: Float): Target? {
        var best: Rect? = null; var bestD = Float.MAX_VALUE; var bestArea = Long.MAX_VALUE
        val xi = x.toInt(); val yi = y.toInt()
        for (r in rects) {
            val dx = max(0f, max(r.left - x, x - r.right)); val dy = max(0f, max(r.top - y, y - r.bottom))
            val dd = hypot(dx, dy)
            if (dd > radius) continue
            val area = r.width().toLong() * r.height()
            // İçeride olanlar arasında en küçüğü; dışarıdakiler arasında en yakını
            if (dd < bestD - 0.5f || (abs(dd - bestD) <= 0.5f && area < bestArea)) { best = r; bestD = dd; bestArea = area }
        }
        val r = best ?: return null
        if (r.contains(xi, yi)) return Target(r, x, y)
        // Dışındaysa: küçük öğenin ortasına, büyük öğenin en yakın iç noktasına
        val inset = 6f
        val tx = if (r.width() < radius * 2) r.exactCenterX() else x.coerceIn(r.left + inset, r.right - inset)
        val ty = if (r.height() < radius * 2) r.exactCenterY() else y.coerceIn(r.top + inset, r.bottom - inset)
        return Target(r, tx, ty)
    }
}
