package com.begenc.phonecontrol.ui

import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.begenc.phonecontrol.R
import com.begenc.phonecontrol.core.Affine2D
import com.begenc.phonecontrol.core.HandObs
import com.begenc.phonecontrol.core.HandProfile
import com.begenc.phonecontrol.data.ProfileStore
import com.begenc.phonecontrol.data.SettingsStore
import com.begenc.phonecontrol.ui.theme.Ic
import com.begenc.phonecontrol.ui.theme.LocalExtra
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.hypot
import kotlin.math.sqrt

private val HAND_BONES = listOf(
    0 to 1, 1 to 2, 2 to 3, 3 to 4, 0 to 5, 5 to 6, 6 to 7, 7 to 8, 5 to 9, 9 to 10, 10 to 11, 11 to 12,
    9 to 13, 13 to 14, 14 to 15, 15 to 16, 13 to 17, 17 to 18, 18 to 19, 19 to 20, 0 to 17,
)

/** Kamera önizlemesine el iskeleti (önizleme aynalı olduğu için x çevrilir, FILL_CENTER kırpması hesaba katılır). */
@Composable
fun HandSkeleton(hand: HandObs?, imgW: Int, imgH: Int, highlight: Set<Int> = emptySet()) {
    val primary = MaterialTheme.colorScheme.primary
    val hi = LocalExtra.current.success
    Canvas(Modifier.fillMaxSize()) {
        val h = hand ?: return@Canvas
        if (imgW == 0 || imgH == 0) return@Canvas
        val scale = maxOf(size.width / imgW, size.height / imgH)
        val ox = (size.width - imgW * scale) / 2; val oy = (size.height - imgH * scale) / 2
        fun p(i: Int) = Offset(size.width - (ox + h.x(i) * imgW * scale), oy + h.y(i) * imgH * scale)
        for ((a, b) in HAND_BONES) drawLine(Color.White.copy(alpha = 0.85f), p(a), p(b), 3.dp.toPx(), StrokeCap.Round)
        for (i in 0 until 21) drawCircle(if (i in highlight) hi else primary, if (i in highlight) 7.dp.toPx() else 4.dp.toPx(), p(i))
    }
}

private enum class HPhase { INTRO, OPEN, CLICK, VOLUME, RANGE_INTRO, RANGE }

private val RANGE_TARGETS = listOf(Offset(0.5f, 0.5f), Offset(0.1f, 0.08f), Offset(0.9f, 0.08f), Offset(0.9f, 0.92f), Offset(0.1f, 0.92f))

@Composable
fun HandSetupScreen(act: MainActivity, step: Int, total: Int, onDone: () -> Unit, onCancel: () -> Unit) {
    SetupLifecycle(act)
    val settings = remember { SettingsStore.load(act) }
    var phase by remember { mutableStateOf(HPhase.INTRO) }
    var hand by remember { mutableStateOf<HandObs?>(null) }
    var imgW by remember { mutableIntStateOf(0) }
    var imgH by remember { mutableIntStateOf(0) }
    var prog by remember { mutableFloatStateOf(0f) }
    var error by remember { mutableStateOf<Int?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var openIdx by remember { mutableFloatStateOf(0f) }
    var openMid by remember { mutableFloatStateOf(0f) }
    var closedIdx by remember { mutableFloatStateOf(0f) }
    var closedMid by remember { mutableFloatStateOf(0f) }
    var rangeIdx by remember { mutableIntStateOf(0) }
    var rangeHint by remember { mutableIntStateOf(R.string.hand_range_now) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(Unit) { act.frames.collect { r -> hand = r.hand; imgW = r.imgW; imgH = r.imgH } }

    LaunchedEffect(error) { CalibProbe.error = error?.let { act.resources.getResourceEntryName(it) } ?: "" }
    LaunchedEffect(phase, attempt) {
        CalibProbe.phase = "hand_" + phase.name
        suspend fun hold(ms: Long, timeout: Long, cond: (HandObs) -> Boolean): List<HandObs>? {
            val got = ArrayList<HandObs>(); var since = -1L
            return withTimeoutOrNull(timeout) {
                act.frames.first { r ->
                    val h = r.hand
                    if (h != null && cond(h)) { if (since < 0) since = r.tMs; got += h; prog = ((r.tMs - since) / ms.toFloat()).coerceIn(0f, 1f) }
                    else { since = -1; got.clear(); prog = 0f }
                    since >= 0 && r.tMs - since >= ms
                }
                got.toList()
            }
        }
        fun median(v: List<Float>) = v.sorted()[v.size / 2]
        when (phase) {
            HPhase.INTRO, HPhase.RANGE_INTRO -> Unit
            HPhase.OPEN -> {
                error = null
                val g = hold(1000, 15_000) { it.pinchIndex() > 0.045f && it.pinchMiddle() > 0.045f } ?: run { error = R.string.hand_err_open; phase = HPhase.INTRO; return@LaunchedEffect }
                openIdx = median(g.map { it.pinchIndex() }); openMid = median(g.map { it.pinchMiddle() })
                act.beep(); phase = HPhase.CLICK
            }
            HPhase.CLICK -> {
                val useMid = settings.clickWithMiddle
                val g = hold(700, 15_000) { if (useMid) it.pinchMiddle() < openMid * 0.45f else it.pinchIndex() < openIdx * 0.45f }
                    ?: run { error = R.string.hand_err_pinch; phase = HPhase.INTRO; return@LaunchedEffect }
                if (useMid) closedMid = median(g.map { it.pinchMiddle() }) else closedIdx = median(g.map { it.pinchIndex() })
                act.beep(); delay(400); phase = HPhase.VOLUME
            }
            HPhase.VOLUME -> {
                val useMid = !settings.clickWithMiddle
                val g = hold(700, 15_000) { if (useMid) it.pinchMiddle() < openMid * 0.45f else it.pinchIndex() < openIdx * 0.45f }
                    ?: run { error = R.string.hand_err_pinch; phase = HPhase.INTRO; return@LaunchedEffect }
                if (useMid) closedMid = median(g.map { it.pinchMiddle() }) else closedIdx = median(g.map { it.pinchIndex() })
                act.beep(); phase = HPhase.RANGE_INTRO
            }
            HPhase.RANGE -> {
                val src = ArrayList<DoubleArray>(); val dst = ArrayList<DoubleArray>()
                var prev: DoubleArray? = null
                for ((i, t) in RANGE_TARGETS.withIndex()) {
                    rangeIdx = i; CalibProbe.index = i; prog = 0f
                    delay(450) // nokta yerine kaysın
                    // 1) Önceki noktadan belirgin şekilde uzaklaşmasını bekle (tepki süresi ne olursa olsun)
                    val p0 = prev
                    if (p0 != null) {
                        rangeHint = R.string.hand_range_move
                        val moved = withTimeoutOrNull(20_000) {
                            act.frames.first { r -> r.hand?.let { hypot(it.palmX() - p0[0], it.palmY() - p0[1]) > 0.045 } == true }
                        }
                        if (moved == null) { error = R.string.hand_err_move; phase = HPhase.RANGE_INTRO; return@LaunchedEffect }
                    }
                    // 2) Sonra 0.7 sn sabit kalınca yakala (pencere içi sapma küçük)
                    rangeHint = R.string.hand_range_hold
                    val win = ArrayDeque<Triple<Long, Float, Float>>()
                    var cap: DoubleArray? = null
                    withTimeoutOrNull(20_000) {
                        act.frames.first { r ->
                            val h = r.hand
                            if (h == null) { win.clear(); prog = 0f; return@first false }
                            win.addLast(Triple(r.tMs, h.palmX(), h.palmY()))
                            while (win.size > 2 && r.tMs - win.elementAt(1).first >= 700) win.removeFirst()
                            val mx = win.map { it.second }.average(); val my = win.map { it.third }.average()
                            val dev = win.maxOf { hypot(it.second - mx, it.third - my) }
                            if (dev > 0.018) { while (win.size > 1) win.removeFirst(); prog = 0f; return@first false }
                            val span = r.tMs - win.first().first
                            prog = (span / 700f).coerceIn(0f, 1f)
                            if (span >= 700) { cap = doubleArrayOf(mx, my); true } else false
                        }
                    }
                    val c = cap ?: run { error = R.string.hand_err_still; phase = HPhase.RANGE_INTRO; return@LaunchedEffect }
                    prev = c
                    src += c
                    dst += doubleArrayOf(origin.x + t.x * size.width.toDouble(), origin.y + t.y * size.height.toDouble())
                    act.beep()
                }
                // Avuç alanı çok küçükse (el neredeyse hiç hareket etmedi) reddet
                val spanX = src.maxOf { it[0] } - src.minOf { it[0] }; val spanY = src.maxOf { it[1] } - src.minOf { it[1] }
                if (spanX < 0.05 || spanY < 0.04) { error = R.string.hand_err_range; phase = HPhase.RANGE_INTRO; return@LaunchedEffect }
                val map = Affine2D.fit(src, dst)
                val scr = act.naturalScreenSize()
                val p = HandProfile.build(openIdx, closedIdx, openMid, closedMid, map, scr.x, scr.y)
                if (p == null) { error = R.string.hand_err_pinch; phase = HPhase.INTRO; return@LaunchedEffect }
                ProfileStore.saveHand(act, p)
                act.beep(2)
                onDone()
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        WizardHeader(step, total, stringResource(R.string.hand_title), onCancel)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(8.dp))
            val clickTips = if (settings.clickWithMiddle) setOf(4, 12) else setOf(4, 8)
            val volTips = if (settings.clickWithMiddle) setOf(4, 8) else setOf(4, 12)
            CameraBox(act, Modifier.fillMaxWidth(0.78f).aspectRatio(3f / 4f), face = false, hands = true) {
                HandSkeleton(hand, imgW, imgH, when (phase) { HPhase.CLICK -> clickTips; HPhase.VOLUME -> volTips; else -> emptySet() })
                if (hand == null) {
                    Text(
                        stringResource(R.string.q_no_hand), color = Color.White, style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(14.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            val clickF = stringResource(if (settings.clickWithMiddle) R.string.finger_middle else R.string.finger_index)
            val volF = stringResource(if (settings.clickWithMiddle) R.string.finger_index else R.string.finger_middle)
            when (phase) {
                HPhase.INTRO -> WizardBody(stringResource(R.string.hand_intro_title), stringResource(R.string.hand_intro_body))
                HPhase.OPEN -> WizardBody(stringResource(R.string.hand_open_title), stringResource(R.string.hand_open_body))
                HPhase.CLICK -> WizardBody(stringResource(R.string.hand_pinch_title, clickF), stringResource(R.string.hand_pinch_click_body))
                HPhase.VOLUME -> WizardBody(stringResource(R.string.hand_pinch_title, volF), stringResource(R.string.hand_pinch_volume_body))
                HPhase.RANGE_INTRO -> WizardBody(stringResource(R.string.hand_range_title), stringResource(R.string.hand_range_body))
                HPhase.RANGE -> Unit
            }
            if (phase in listOf(HPhase.OPEN, HPhase.CLICK, HPhase.VOLUME)) {
                Spacer(Modifier.height(16.dp))
                LinearProgressIndicator(progress = { prog }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape))
            }
            error?.let { Spacer(Modifier.height(12.dp)); Text(stringResource(it), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
            Spacer(Modifier.height(12.dp))
        }
        Row(Modifier.fillMaxWidth().padding(20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            when (phase) {
                HPhase.INTRO -> PrimaryButton(stringResource(if (error == null) R.string.start else R.string.try_again), { attempt++; phase = HPhase.OPEN }, Modifier.fillMaxWidth(), Ic.Play)
                HPhase.RANGE_INTRO -> PrimaryButton(stringResource(if (error == null) R.string.start else R.string.try_again), { attempt++; phase = HPhase.RANGE }, Modifier.fillMaxWidth(), Ic.Play)
                else -> PrimaryButton(stringResource(R.string.follow_instructions), {}, Modifier.fillMaxWidth(), enabled = false)
            }
        }
    }
        if (phase == HPhase.RANGE) {
            HideSystemBars()
            Box(Modifier.fillMaxSize().background(Color(0xFF05070D)).onGloballyPositioned { size = it.size; origin = it.positionOnScreen() }) {
                val t by animateOffsetAsState(RANGE_TARGETS[rangeIdx], tween(450), label = "t")
                val c = Color(0xFF3DDCC4)
                Canvas(Modifier.fillMaxSize()) {
                    val p = Offset(t.x * size.width, t.y * size.height)
                    drawCircle(c.copy(alpha = 0.25f), 34.dp.toPx(), p)
                    drawCircle(c, 14.dp.toPx(), p)
                    drawArc(Color.White, -90f, 360f * prog, false, p - Offset(26.dp.toPx(), 26.dp.toPx()), androidx.compose.ui.geometry.Size(52.dp.toPx(), 52.dp.toPx()), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
                }
                Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(if (hand == null) R.string.q_no_hand else rangeHint), color = if (hand == null) Color(0xFFFFB95C) else Color.White, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                    Text("${rangeIdx + 1} / ${RANGE_TARGETS.size}", color = Color.White.copy(alpha = 0.6f))
                }
            }
        }
    }
}
