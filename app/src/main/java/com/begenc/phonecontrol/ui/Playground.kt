package com.begenc.phonecontrol.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.begenc.phonecontrol.R
import com.begenc.phonecontrol.control.Actuator
import com.begenc.phonecontrol.control.CursorState
import com.begenc.phonecontrol.control.EyeController
import com.begenc.phonecontrol.control.HandController
import com.begenc.phonecontrol.control.ModeController
import com.begenc.phonecontrol.control.Status
import com.begenc.phonecontrol.core.HandProfile
import com.begenc.phonecontrol.core.Hud
import com.begenc.phonecontrol.data.Action
import com.begenc.phonecontrol.data.ControlMode
import com.begenc.phonecontrol.data.PointerSource
import com.begenc.phonecontrol.data.ProfileStore
import com.begenc.phonecontrol.data.SettingsStore
import com.begenc.phonecontrol.ui.theme.Ic
import com.begenc.phonecontrol.ui.theme.LocalExtra
import kotlinx.coroutines.delay
import kotlin.math.exp
import kotlin.math.hypot

private class TestTarget(val nx: Float, val ny: Float, val mm: Float)

private val TARGETS = listOf(
    TestTarget(0.18f, 0.14f, 10f), TestTarget(0.5f, 0.14f, 14f), TestTarget(0.82f, 0.14f, 10f),
    TestTarget(0.3f, 0.29f, 18f), TestTarget(0.7f, 0.29f, 8f),
    TestTarget(0.18f, 0.44f, 14f), TestTarget(0.5f, 0.44f, 10f), TestTarget(0.82f, 0.44f, 14f),
    TestTarget(0.3f, 0.59f, 8f), TestTarget(0.7f, 0.59f, 18f),
)

@Composable
fun PlaygroundScreen(act: MainActivity, mode: ControlMode, step: Int, total: Int, onDone: () -> Unit, onRecalibrate: () -> Unit) {
    SetupLifecycle(act)
    HideSystemBars()
    val pxPerMm = act.pxPerMm()
    var origin by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var target by remember { mutableStateOf(Offset(-1f, -1f)) }
    var shown by remember { mutableStateOf(Offset(-1f, -1f)) }
    var state by remember { mutableStateOf(CursorState.NORMAL) }
    var progress by remember { mutableFloatStateOf(0f) }
    var visible by remember { mutableStateOf(false) }
    val hits = remember { mutableStateListOf<Int>() }
    var taps by remember { mutableIntStateOf(0) }
    val trail = remember { mutableStateListOf<Offset>() }
    var lastTap by remember { mutableStateOf<Offset?>(null) }
    var lastTapAt by remember { mutableLongStateOf(0L) }
    var toast by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf(Status.STARTING) }
    var volume by remember { mutableIntStateOf(8) }
    var hudState by remember { mutableStateOf<Hud?>(null) }
    var lowLight by remember { mutableStateOf(false) }
    val settings = remember { SettingsStore.load(act) }

    fun local(x: Float, y: Float) = Offset(x - origin.x, y - origin.y)

    val actuator = remember {
        object : Actuator {
            override fun screenSize(): IntArray = act.naturalScreenSize().let { intArrayOf(it.x, it.y) }
            override fun pxPerMm() = pxPerMm
            override fun cursor(x: Float, y: Float, state: CursorState, progress: Float) {
                target = local(x, y); visible = true; setState(state, progress)
            }
            fun setState(s: CursorState, p: Float) { state = s; progress = p }
            override fun hideCursor() { visible = false }
            override fun hud(h: Hud?) { hudState = h }
            override fun tap(x: Float, y: Float) {
                val p = local(x, y); taps++; lastTap = p; lastTapAt = System.nanoTime()
                val idx = TARGETS.indexOfFirst { t -> hypot(p.x - t.nx * size.width, p.y - t.ny * size.height) <= t.mm * pxPerMm / 2 + 2.5f * pxPerMm }
                if (idx >= 0 && idx !in hits) hits += idx
                CalibProbe.index = hits.size
                act.beep()
            }
            override fun dragStart(x: Float, y: Float) { trail.clear(); trail += local(x, y) }
            override fun dragMove(x: Float, y: Float) { trail += local(x, y); if (trail.size > 400) trail.removeAt(0) }
            override fun dragEnd(x: Float, y: Float) { trail += local(x, y) }
            override fun action(a: Action, x: Float, y: Float) { toast = act.getString(a.label) }
            override fun volume(direction: Int) { volume = (volume + direction).coerceIn(0, 15); toast = act.getString(R.string.volume) + " $volume" }
            override fun feedback(strong: Boolean) {}
            override fun requestEmbedding() {}
            override fun status(s: Status) { status = s }
        }
    }

    val controller: ModeController? = remember {
        when (mode) {
            ControlMode.EYE -> ProfileStore.loadEye(act)?.let { e ->
                val g = ProfileStore.loadGaze(act)
                if (g == null && settings.pointerSource == PointerSource.GAZE) null else EyeController(e, g, null, settings, actuator)
            }
            ControlMode.HAND -> HandController(ProfileStore.loadHand(act) ?: HandProfile.DEFAULT, null, settings, actuator)
        }
    }

    LaunchedEffect(Unit) {
        act.startCamera(null, face = mode == ControlMode.EYE, hands = mode == ControlMode.HAND)
        act.frames.collect { r -> lowLight = r.luma < 35f; controller?.onFrame(r) }
    }
    // Ekran yenileme hızında akıcı imleç (servis katmanıyla aynı yumuşatma)
    LaunchedEffect(Unit) {
        var last = 0L
        val tau = if (mode == ControlMode.EYE) 40f + 50f * settings.eyeSmooth else 22f + 40f * settings.handSmooth
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 16f else ((now - last) / 1e6f).coerceIn(1f, 50f); last = now
                val t = target
                shown = if (shown.x < 0 || t.x < 0) t else { val k = 1 - exp(-dt / tau); Offset(shown.x + (t.x - shown.x) * k, shown.y + (t.y - shown.y) * k) }
            }
        }
    }
    LaunchedEffect(toast) { if (toast != null) { delay(1300); toast = null } }

    val ex = LocalExtra.current
    val primary = MaterialTheme.colorScheme.primary
    val bg = MaterialTheme.colorScheme.background
    val ring = MaterialTheme.colorScheme.outline

    Box(Modifier.fillMaxSize().background(bg).onGloballyPositioned { size = it.size; origin = it.positionOnScreen() }) {
        Canvas(Modifier.fillMaxSize()) {
            TARGETS.forEachIndexed { i, t ->
                val c = Offset(t.nx * size.width, t.ny * size.height)
                val r = t.mm * pxPerMm / 2
                val hit = i in hits
                drawCircle(if (hit) ex.success.copy(alpha = 0.25f) else primary.copy(alpha = 0.08f), r, c)
                drawCircle(if (hit) ex.success else ring, r, c, style = Stroke(2.dp.toPx()))
                drawCircle(if (hit) ex.success else ring, 3.dp.toPx(), c)
            }
            if (trail.size > 1) {
                val path = Path().apply { moveTo(trail[0].x, trail[0].y); trail.drop(1).forEach { lineTo(it.x, it.y) } }
                drawPath(path, primary, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            val age = (System.nanoTime() - lastTapAt) / 1e9f
            lastTap?.let { if (age < 0.6f) drawCircle(Color(0xFFFFB95C).copy(alpha = 1 - age / 0.6f), (8 + 40 * age).dp.toPx(), it, style = Stroke(3.dp.toPx())) }
            hudState?.let { drawHud(it, primary) }
            if (visible && shown.x >= 0) drawArrow(shown, state, progress)
        }

        // Üst bilgi
        Column(Modifier.align(Alignment.TopCenter).padding(top = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val ok = status == Status.ACTIVE
            StatusPill(
                statusLabel(status, mode), if (ok) ex.success else MaterialTheme.colorScheme.tertiary,
                MaterialTheme.colorScheme.surfaceContainerHigh,
            )
            if (controller == null) Text(stringResource(R.string.status_needs_setup), color = MaterialTheme.colorScheme.error)
            if (lowLight) { Spacer(Modifier.height(8.dp)); LowLightBadge() }
        }
        toast?.let {
            Text(
                it, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.inverseOnSurface,
                modifier = Modifier.align(Alignment.Center).clip(CircleShape).background(MaterialTheme.colorScheme.inverseSurface).padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }

        // Alt panel
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().clip(MaterialTheme.shapes.extraLarge)
                .background(MaterialTheme.colorScheme.surfaceContainer).padding(18.dp),
        ) {
            Text(
                stringResource(if (mode == ControlMode.EYE) R.string.test_hint_eye else R.string.test_hint_hand),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth()) {
                Stat(stringResource(R.string.targets), "${hits.size}/${TARGETS.size}", if (hits.size == TARGETS.size) ex.success else MaterialTheme.colorScheme.onSurface)
                Stat(stringResource(R.string.taps), "$taps")
                Stat(stringResource(R.string.accuracy), if (taps == 0) "—" else "${(100 * hits.size / taps.coerceAtLeast(1)).coerceAtMost(100)}%")
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton(stringResource(R.string.recalibrate), onRecalibrate, Modifier.weight(1f), Ic.Refresh)
                PrimaryButton(stringResource(R.string.done), onDone, Modifier.weight(1f), Ic.Done)
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawArrow(p: Offset, state: CursorState, progress: Float) {
    val s = density * 1.1f
    val arrow = Path().apply {
        moveTo(0f, 0f); lineTo(0f, 26f * s); lineTo(7f * s, 20.6f * s); lineTo(11.4f * s, 30.4f * s)
        lineTo(16.2f * s, 28.6f * s); lineTo(12.6f * s, 18.4f * s); lineTo(19.8f * s, 18.4f * s); close()
    }
    val fill = when (state) {
        CursorState.NORMAL -> Color.White
        CursorState.PRESSING -> Color(0xFFFFC45C)
        CursorState.DRAGGING -> Color(0xFF8E9BFF)
        CursorState.PAUSED -> Color(0x99AAB0BE)
    }
    if (state == CursorState.PRESSING && progress > 0f) {
        drawArc(Color(0xFFFFB547), -90f, 360f * progress, false, p - Offset(13f * density, 13f * density), androidx.compose.ui.geometry.Size(26f * density, 26f * density), style = Stroke(3f * density, cap = StrokeCap.Round))
    }
    translate(p.x, p.y) {
        translate(1.2f * density, 2f * density) { drawPath(arrow, Color.Black.copy(alpha = 0.3f)) }
        drawPath(arrow, fill)
        drawPath(arrow, Color(0xFF0F121E), style = Stroke(1.6f * density, join = StrokeJoin.Round))
    }
}

/** Sağ üst köşede konum göstergesi (servisteki katmanla aynı mantık). */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawHud(h: Hud, accent: Color) {
    val hh = 130f * density
    val ww = (hh * h.aspect).coerceIn(60f * density, 150f * density)
    val left = size.width - ww - 14f * density; val top = 80f * density
    drawRoundRect(Color(0x99090C14), topLeft = Offset(left, top), size = androidx.compose.ui.geometry.Size(ww, hh), cornerRadius = androidx.compose.ui.geometry.CornerRadius(12f * density))
    val line = Color.White.copy(alpha = 0.45f)
    when (h.kind) {
        0 -> {
            val tl = Offset(left + h.boxL * ww, top + h.boxT * hh)
            val sz = androidx.compose.ui.geometry.Size((h.boxR - h.boxL) * ww, (h.boxB - h.boxT) * hh)
            drawRect(accent.copy(alpha = 0.25f), tl, sz)
            drawRect(line, tl, sz, style = Stroke(1.2f * density))
        }
        2 -> {
            val lo = 0.5f - h.zone / 2; val hi = 0.5f + h.zone / 2
            val xs = floatArrayOf(0f, lo, hi, 1f)
            val ix = if (h.dirX > 0.3f) 2 else if (h.dirX < -0.3f) 0 else 1
            val iy = if (h.dirY > 0.3f) 2 else if (h.dirY < -0.3f) 0 else 1
            drawRect(accent.copy(alpha = 0.4f), Offset(left + xs[ix] * ww, top + xs[iy] * hh), androidx.compose.ui.geometry.Size((xs[ix + 1] - xs[ix]) * ww, (xs[iy + 1] - xs[iy]) * hh))
            for (v in floatArrayOf(lo, hi)) {
                drawLine(line, Offset(left + v * ww, top), Offset(left + v * ww, top + hh), 1.2f * density)
                drawLine(line, Offset(left, top + v * hh), Offset(left + ww, top + v * hh), 1.2f * density)
            }
        }
        1 -> {
            val c = Offset(left + ww / 2, top + hh / 2)
            drawCircle(line, h.zone * ww, c, style = Stroke(1.2f * density))
            if (h.dirX != 0f || h.dirY != 0f) drawLine(accent, c, c + Offset(h.dirX * ww * 0.45f, h.dirY * ww * 0.45f), 3f * density)
        }
    }
    drawCircle(if (h.frozen) Color(0xFFFFC45C) else Color(0xFF3DDCC4), 5.5f * density, Offset(left + h.x.coerceIn(0f, 1f) * ww, top + h.y.coerceIn(0f, 1f) * hh))
}
