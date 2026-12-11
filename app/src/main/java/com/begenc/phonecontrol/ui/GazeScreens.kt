package com.begenc.phonecontrol.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.begenc.phonecontrol.R
import com.begenc.phonecontrol.core.Affine2D
import com.begenc.phonecontrol.core.CalibPoint
import com.begenc.phonecontrol.core.EyeCalibration
import com.begenc.phonecontrol.core.EyeProfile
import com.begenc.phonecontrol.core.EyeState
import com.begenc.phonecontrol.core.GazeCalibration
import com.begenc.phonecontrol.core.GazeRaw
import com.begenc.phonecontrol.data.ProfileStore
import com.begenc.phonecontrol.ui.theme.Ic
import com.begenc.phonecontrol.ui.theme.LocalExtra
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.hypot

/** 3 sütun × 5 satır, yılan sırası (göz en kısa yoldan ilerler). */
private val GRID: List<Offset> = buildList {
    val xs = listOf(0.08f, 0.5f, 0.92f)
    val ys = listOf(0.06f, 0.28f, 0.5f, 0.72f, 0.94f)
    ys.forEachIndexed { row, y -> (if (row % 2 == 0) xs else xs.reversed()).forEach { x -> add(Offset(x, y)) } }
}
private val VALIDATION = listOf(Offset(0.3f, 0.17f), Offset(0.72f, 0.4f), Offset(0.28f, 0.6f), Offset(0.7f, 0.83f), Offset(0.5f, 0.5f))
private val QUICK = listOf(Offset(0.5f, 0.5f), Offset(0.2f, 0.18f), Offset(0.8f, 0.18f), Offset(0.8f, 0.82f), Offset(0.2f, 0.82f))

private enum class GPhase { INTRO, COUNTDOWN, RUN, FIT, RESULT }

private class Collected(val target: Offset, val px: DoubleArray, val samples: List<GazeRaw>, val sL: Float, val sR: Float)

class CalibResult(val meanMm: Double, val maxMm: Double, val targets: List<Offset>, val preds: List<Offset>, val beforeMm: Double?)

@Composable
fun GazeCalibScreen(act: MainActivity, step: Int, total: Int, quick: Boolean, onDone: () -> Unit, onCancel: () -> Unit) {
    SetupLifecycle(act)
    HideSystemBars()
    val profile = remember { ProfileStore.loadEye(act) }
    val existing = remember { ProfileStore.loadGaze(act) }
    var phase by remember { mutableStateOf(GPhase.INTRO) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var dot by remember { mutableStateOf(Offset(0.5f, 0.5f)) }
    var collecting by remember { mutableStateOf(false) }
    var count by remember { mutableIntStateOf(3) }
    var progress by remember { mutableIntStateOf(0) }
    var faceOk by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<Int?>(null) }
    var result by remember { mutableStateOf<CalibResult?>(null) }
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val totalPoints = if (quick) QUICK.size else GRID.size + VALIDATION.size
    val pxPerMm = act.pxPerMm()

    var lastFrame by remember { mutableStateOf(0L) }
    var lowLight by remember { mutableStateOf(false) }
    var now by remember { mutableStateOf(0L) }
    LaunchedEffect(Unit) {
        act.startCamera(null, face = true)
        act.frames.collect { lastFrame = System.currentTimeMillis(); lowLight = it.luma < 35f }
    }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(500) } }
    val noFrames = phase == GPhase.RUN && now - lastFrame > 1500

    // DİKKAT: anahtar yalnızca 'attempt'. 'phase' anahtar olsaydı, aşağıda phase = RUN yapıldığı anda
    // bu coroutine iptal olur ve kalibrasyon ilk noktada takılı kalırdı.
    LaunchedEffect(attempt) {
        if (attempt == 0) return@LaunchedEffect
        phase = GPhase.COUNTDOWN
        CalibProbe.progress = 0; CalibProbe.done = false
        val p = profile ?: run { error = R.string.gaze_err_need_eye; phase = GPhase.INTRO; return@LaunchedEffect }
        if (quick && existing == null) { error = R.string.gaze_err_need_gaze; phase = GPhase.INTRO; return@LaunchedEffect }
        for (i in 3 downTo 1) { count = i; delay(700) }
        phase = GPhase.RUN
        error = null; progress = 0
        val st = EyeState(p)

        suspend fun collectAt(target: Offset): Collected? {
            for (tryNo in 0..1) {
                dot = target; collecting = false; CalibProbe.target = target
                delay(if (progress == 0) 700 else 520) // hareket + gözün yerleşmesi
                delay(380)
                collecting = true
                val samples = ArrayList<GazeRaw>()
                var sl = 0f; var sr = 0f; var n = 0
                var seen = 0
                withTimeoutOrNull(if (quick) 900 else 1000) {
                    act.frames.collect { r ->
                        val f = r.face ?: run { faceOk = false; return@collect }
                        faceOk = true; seen++
                        st.update(f, target.y)
                        if (st.closureL < 0.45f && st.closureR < 0.45f) {
                            samples += f.gazeRaw()
                            sl += p.scoreLeft(f); sr += p.scoreRight(f); n++
                        }
                    }
                }
                collecting = false
                if (samples.size >= 8) {
                    val px = doubleArrayOf(origin.x + target.x * size.width.toDouble(), origin.y + target.y * size.height.toDouble())
                    return Collected(target, px, samples, sl / n, sr / n)
                }
            }
            return null
        }

        val all = ArrayList<Collected>()
        val list = if (quick) QUICK else GRID + VALIDATION
        for (t in list) {
            val c = collectAt(t) ?: run { error = R.string.gaze_err_samples; phase = GPhase.INTRO; return@LaunchedEffect }
            all += c; progress++; CalibProbe.progress = progress
        }
        act.beep(2)
        phase = GPhase.FIT
        val scr = act.naturalScreenSize()
        fun mm(a: DoubleArray, b: DoubleArray) = hypot(a[0] - b[0], a[1] - b[1]) / pxPerMm
        fun meanPred(cal: GazeCalibration, c: Collected): DoubleArray {
            var x = 0.0; var y = 0.0; val o = DoubleArray(2)
            for (s in c.samples) { cal.predict(s, false, o); x += o[0]; y += o[1] }
            return doubleArrayOf(x / c.samples.size, y / c.samples.size)
        }
        fun toLocal(p: DoubleArray) = Offset(((p[0] - origin.x) / size.width).toFloat(), ((p[1] - origin.y) / size.height).toFloat())

        if (quick) {
            val old = existing!!
            val preds = all.map { meanPred(old, it) }
            val before = all.indices.map { mm(preds[it], all[it].px) }.average()
            val n = preds.size
            val mx = preds.sumOf { it[0] } / n; val my = preds.sumOf { it[1] } / n
            val varSrc = preds.sumOf { (it[0] - mx) * (it[0] - mx) + (it[1] - my) * (it[1] - my) } / (2 * n)
            val a = Affine2D.fit(preds, all.map { it.px }, shrink = 0.35 * varSrc)
            val fixed = old.withCorrection(a.after(old.correction))
            val after = all.map { meanPred(fixed, it) }
            val errs = all.indices.map { mm(after[it], all[it].px) }
            result = CalibResult(errs.average(), errs.max(), all.map { it.target }, after.map { toLocal(it) }, before)
            pending = { ProfileStore.saveGaze(act, fixed) }
        } else {
            val grid = all.take(GRID.size); val valid = all.drop(GRID.size)
            val (cal, final) = withContext(Dispatchers.Default) {
                val c1 = GazeCalibration.fit(grid.map { CalibPoint(it.px[0], it.px[1], it.samples) }, p.rightIsMeshRight, scr.x, scr.y)
                val c2 = GazeCalibration.fit(all.map { CalibPoint(it.px[0], it.px[1], it.samples) }, p.rightIsMeshRight, scr.x, scr.y)
                c1 to c2
            }
            val preds = valid.map { meanPred(cal, it) }
            val errs = valid.indices.map { mm(preds[it], valid[it].px) }
            result = CalibResult(errs.average(), errs.max(), valid.map { it.target }, preds.map { toLocal(it) }, null)
            val slopes = EyeCalibration.slopes(all.map { it.target.y }, all.map { it.sL }, all.map { it.sR })
            pending = {
                ProfileStore.saveGaze(act, final)
                ProfileStore.saveEye(act, p.withSlopes(slopes[0], slopes[1]))
            }
        }
        phase = GPhase.RESULT
        CalibProbe.meanMm = result?.meanMm ?: -1.0
        CalibProbe.done = true
    }

    Box(
        Modifier.fillMaxSize().background(Color(0xFF05070D)).onGloballyPositioned { c ->
            size = c.size; origin = c.positionOnScreen()
        },
    ) {
        when (phase) {
            GPhase.INTRO -> GazeIntro(quick, step, total, error, onCancel) { attempt++ }
            GPhase.COUNTDOWN -> Text("$count", color = Color.White, fontSize = 96.sp, modifier = Modifier.align(Alignment.Center))
            GPhase.RUN -> {
                CalibDot(dot, collecting)
                Text(
                    "$progress / $totalPoints", color = Color.White.copy(alpha = 0.35f), style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp),
                )
                if (lowLight) LowLightBadge(Modifier.align(Alignment.TopCenter).padding(top = 80.dp))
                IconButton(onClick = onCancel, modifier = Modifier.align(Alignment.TopEnd).padding(top = 24.dp, end = 12.dp)) {
                    androidx.compose.material3.Icon(Ic.Close, stringResource(R.string.cancel), tint = Color.White.copy(alpha = 0.5f))
                }
                if (noFrames || !faceOk) {
                    Text(
                        stringResource(if (noFrames) R.string.camera_waiting else R.string.q_no_face), color = Color(0xFFFFB95C), style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = 40.dp),
                    )
                }
            }
            GPhase.FIT -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Color.White)
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.gaze_fitting), color = Color.White)
            }
            GPhase.RESULT -> GazeResult(
                result!!, quick,
                onRetry = { result = null; pending = null; attempt++ },
                onSave = { pending?.invoke(); onDone() },
                onCancel = onCancel,
            )
        }
    }
}

@Composable
private fun CalibDot(target: Offset, collecting: Boolean) {
    val pos by animateOffsetAsState(target, tween(420), label = "dot")
    val r by animateFloatAsState(if (collecting) 7f else 18f, tween(if (collecting) 900 else 300), label = "r")
    val pulse = rememberInfiniteTransition(label = "pl")
    val halo by pulse.animateFloat(0f, 1f, infiniteRepeatable(tween(900), RepeatMode.Restart), label = "h")
    val c = Color(0xFF8E9BFF)
    Canvas(Modifier.fillMaxSize()) {
        val p = Offset(pos.x * size.width, pos.y * size.height)
        if (!collecting) drawCircle(c.copy(alpha = 0.35f * (1 - halo)), (18f + 22f * halo).dp.toPx(), p)
        drawCircle(c, r.dp.toPx(), p)
        drawCircle(Color.White, 2.5.dp.toPx(), p)
    }
}

@Composable
private fun GazeIntro(quick: Boolean, step: Int, total: Int, error: Int?, onCancel: () -> Unit, onStart: () -> Unit) {
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        WizardHeader(step, total, stringResource(if (quick) R.string.quick_fix else R.string.gaze_title), onCancel, light = true)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(84.dp).clip(RoundedCornerShape(26.dp)).background(Color(0xFF262E5C)), contentAlignment = Alignment.Center) {
                androidx.compose.material3.Icon(if (quick) Ic.QuickFix else Ic.Target, null, tint = Color(0xFF8E9BFF), modifier = Modifier.size(44.dp))
            }
            Spacer(Modifier.height(20.dp))
            Text(stringResource(if (quick) R.string.quick_title else R.string.gaze_intro_title), color = Color.White, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Spacer(Modifier.height(10.dp))
            Text(stringResource(if (quick) R.string.quick_body else R.string.gaze_intro_body), color = Color(0xFFB7BFD3), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            Spacer(Modifier.height(20.dp))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color(0xFF111626)).padding(18.dp)) {
                listOf(R.string.gaze_tip1, R.string.gaze_tip2, R.string.gaze_tip3).forEach { t ->
                    Row(Modifier.padding(vertical = 5.dp)) {
                        androidx.compose.material3.Icon(Ic.CheckOutline, null, tint = Color(0xFF3DDCC4), modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(t), color = Color(0xFFDDE1EE), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            error?.let { Spacer(Modifier.height(14.dp)); Text(stringResource(it), color = Color(0xFFFF7A7A), textAlign = TextAlign.Center) }
        }
        PrimaryButton(stringResource(if (error == null) R.string.start else R.string.try_again), onStart, Modifier.fillMaxWidth().padding(20.dp), Ic.Play)
    }
}

@Composable
private fun GazeResult(r: CalibResult, quick: Boolean, onRetry: () -> Unit, onSave: () -> Unit, onCancel: () -> Unit) {
    val ex = LocalExtra.current
    val (grade, color) = when {
        r.meanMm < 6 -> R.string.grade_excellent to ex.success
        r.meanMm < 10 -> R.string.grade_good to Color(0xFF8E9BFF)
        r.meanMm < 16 -> R.string.grade_fair to Color(0xFFFFB95C)
        else -> R.string.grade_poor to Color(0xFFFF7A7A)
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().background(MaterialTheme.colorScheme.background)) {
        WizardHeader(0, 0, stringResource(R.string.result), onCancel)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(8.dp))
            Text(stringResource(grade), style = MaterialTheme.typography.displaySmall, color = color)
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.result_desc), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            Spacer(Modifier.height(18.dp))
            AppCard {
                Row(Modifier.fillMaxWidth()) {
                    r.beforeMm?.let { Stat(stringResource(R.string.before), "%.1f mm".format(it)) }
                    Stat(stringResource(R.string.avg_error), "%.1f mm".format(r.meanMm), color)
                    Stat(stringResource(R.string.max_error), "%.1f mm".format(r.maxMm))
                }
            }
            Spacer(Modifier.height(14.dp))
            // Mini harita: hedefler (halka) ve tahminler (nokta)
            val outline = MaterialTheme.colorScheme.outline
            val primary = MaterialTheme.colorScheme.primary
            val frame = MaterialTheme.colorScheme.surfaceContainerHigh
            Box(Modifier.fillMaxWidth(0.55f).aspectRatio(0.47f).clip(RoundedCornerShape(26.dp)).background(frame)) {
                Canvas(Modifier.fillMaxSize().padding(6.dp)) {
                    drawRoundRect(outline, style = Stroke(1.5.dp.toPx()), cornerRadius = CornerRadius(22.dp.toPx()), size = Size(size.width, size.height))
                    r.targets.forEachIndexed { i, t ->
                        val a = Offset(t.x * size.width, t.y * size.height)
                        val b = Offset(r.preds[i].x.coerceIn(-0.1f, 1.1f) * size.width, r.preds[i].y.coerceIn(-0.1f, 1.1f) * size.height)
                        drawLine(color.copy(alpha = 0.6f), a, b, 2.dp.toPx())
                        drawCircle(outline, 9.dp.toPx(), a, style = Stroke(2.dp.toPx()))
                        drawCircle(primary, 4.dp.toPx(), b)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                stringResource(if (r.meanMm < 10) R.string.result_tip_good else R.string.result_tip_bad),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
        }
        Row(Modifier.fillMaxWidth().padding(20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SecondaryButton(stringResource(R.string.again), onRetry, Modifier.weight(1f), Ic.Refresh)
            PrimaryButton(stringResource(if (quick) R.string.save else R.string.next), onSave, Modifier.weight(1f))
        }
    }
}

/** Testler için kalibrasyon ilerlemesi. */
object CalibProbe {
    /** Sihirbazın o anki adımı (testler kareleri buna göre üretir). */
    @Volatile var phase = ""
    @Volatile var index = 0
    @Volatile var error = ""
    @Volatile var progress = 0
    @Volatile var done = false
    @Volatile var target = Offset(0.5f, 0.5f)
    @Volatile var meanMm = -1.0
}
