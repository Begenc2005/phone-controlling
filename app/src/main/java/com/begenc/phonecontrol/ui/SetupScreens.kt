package com.begenc.phonecontrol.ui

import android.app.Activity
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.begenc.phonecontrol.R
import com.begenc.phonecontrol.core.EyeCalibration
import com.begenc.phonecontrol.core.EyeGestureMachine
import com.begenc.phonecontrol.core.EyeProfile
import com.begenc.phonecontrol.core.EyeState
import com.begenc.phonecontrol.core.FaceObs
import com.begenc.phonecontrol.core.FaceVerifier
import com.begenc.phonecontrol.core.GestureConfig
import com.begenc.phonecontrol.core.GestureEvent
import com.begenc.phonecontrol.data.ProfileStore
import com.begenc.phonecontrol.data.SettingsStore
import com.begenc.phonecontrol.ui.theme.Ic
import com.begenc.phonecontrol.ui.theme.LocalExtra
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

// ---------------- Ortak parçalar ----------------

@Composable
fun SetupLifecycle(act: MainActivity) {
    DisposableEffect(Unit) {
        act.acquireCamera()
        onDispose { act.releaseCamera() }
    }
}

@Composable
fun HideSystemBars() {
    val view = LocalView.current
    DisposableEffect(Unit) {
        val window = (view.context as Activity).window
        val c = WindowCompat.getInsetsController(window, view)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { c.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

/** Yuvarlatılmış kamera önizlemesi + üstüne çizim. */
@Composable
fun CameraBox(act: MainActivity, modifier: Modifier, face: Boolean = true, hands: Boolean = false, overlay: @Composable BoxScope.() -> Unit = {}) {
    var dark by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { act.frames.collect { r -> dark = r.luma < 35f } }
    Box(modifier.clip(RoundedCornerShape(28.dp)).background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                PreviewView(ctx).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    act.startCamera(this, face, hands)
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
        overlay()
        if (dark) LowLightBadge(Modifier.align(Alignment.TopCenter).padding(12.dp))
    }
}

@Composable
fun LowLightBadge(modifier: Modifier = Modifier) {
    Row(
        modifier.clip(CircleShape).background(Color(0xE6FFB95C)).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Ic.Light, null, tint = Color(0xFF2A1700), modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.low_light), color = Color(0xFF2A1700), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun FaceOval(progress: Float, ok: Boolean) {
    val p by animateFloatAsState(progress, tween(250), label = "p")
    val ex = LocalExtra.current
    val primary = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width * 0.62f; val h = w * 1.3f
        val tl = Offset((size.width - w) / 2, (size.height - h) / 2 - size.height * 0.03f)
        drawOval(Color.Black.copy(alpha = 0.0f), tl, Size(w, h))
        drawOval(
            if (ok) Color.White.copy(alpha = 0.9f) else Color.White.copy(alpha = 0.45f), tl, Size(w, h),
            style = Stroke(3.dp.toPx(), pathEffect = if (ok) null else PathEffect.dashPathEffect(floatArrayOf(18f, 14f))),
        )
        if (p > 0f) drawArc(if (p >= 1f) ex.success else primary, -90f, 360f * p, false, tl, Size(w, h), style = Stroke(6.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
fun WizardBody(title: String, body: String, tone: Color? = null) {
    Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), color = tone ?: MaterialTheme.colorScheme.onSurface)
    Spacer(Modifier.height(6.dp))
    Text(body, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth())
}

private fun faceQuality(f: FaceObs?): Int = when {
    f == null -> R.string.q_no_face
    f.interocular() < f.imgW * 0.085f -> R.string.q_too_far
    abs(f.yawProxy()) > 0.35f -> R.string.q_look_straight
    else -> 0
}

// =====================================================================================
// Yüz kaydı
// =====================================================================================

private enum class EnrollPhase { READY, COLLECTING, VERIFY }

@Composable
fun FaceEnrollScreen(act: MainActivity, step: Int, total: Int, onDone: () -> Unit, onCancel: () -> Unit) {
    SetupLifecycle(act)
    var phase by remember { mutableStateOf(EnrollPhase.READY) }
    var quality by remember { mutableIntStateOf(R.string.q_no_face) }
    var progress by remember { mutableFloatStateOf(0f) }
    var similarity by remember { mutableStateOf<Float?>(null) }
    var threshold by remember { mutableFloatStateOf(SettingsStore.load(act).faceThreshold) }
    var error by remember { mutableStateOf<String?>(null) }
    val target = 16

    LaunchedEffect(Unit) { act.frames.collect { r -> quality = faceQuality(r.face) } }
    LaunchedEffect(phase) {
        CalibProbe.phase = "face_" + phase.name
        when (phase) {
            EnrollPhase.COLLECTING -> {
                error = null; progress = 0f
                val list = mutableListOf<FloatArray>()
                var lastReq = 0L
                withTimeoutOrNull(30_000) {
                    act.frames.first { r ->
                        val e = r.embedding; val f = r.face
                        if (e != null && f != null && faceQuality(f) == 0) { list += e; progress = list.size / target.toFloat() }
                        if (r.tMs - lastReq > 220) { lastReq = r.tMs; act.requestEmbedding() }
                        list.size >= target
                    }
                }
                if (list.size >= 10) {
                    ProfileStore.saveFace(act, list)
                    val thr = FaceVerifier.suggestThreshold(list)
                    threshold = thr
                    SettingsStore.update(act) { it.copy(faceThreshold = thr) }
                    act.beep(); progress = 1f
                    phase = EnrollPhase.VERIFY
                } else {
                    error = act.cameraError ?: act.getString(R.string.enroll_failed)
                    phase = EnrollPhase.READY
                }
            }
            EnrollPhase.VERIFY -> {
                val v = FaceVerifier(ProfileStore.loadFace(act) ?: return@LaunchedEffect, 0f)
                var lastReq = 0L
                act.frames.collect { r ->
                    if (r.face == null) similarity = null
                    r.embedding?.let { similarity = v.similarity(it) }
                    if (r.tMs - lastReq > 300) { lastReq = r.tMs; act.requestEmbedding() }
                }
            }
            EnrollPhase.READY -> Unit
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        WizardHeader(step, total, stringResource(R.string.face_title), onCancel)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(8.dp))
            CameraBox(act, Modifier.fillMaxWidth(0.82f).aspectRatio(3f / 4f)) {
                FaceOval(progress, quality == 0)
                if (quality != 0 && phase != EnrollPhase.VERIFY) {
                    Text(
                        stringResource(quality), color = Color.White, style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(14.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
            when (phase) {
                EnrollPhase.READY -> WizardBody(stringResource(R.string.face_ready_title), stringResource(R.string.face_ready_body))
                EnrollPhase.COLLECTING -> WizardBody(stringResource(R.string.face_collect_title), stringResource(R.string.face_collect_body))
                EnrollPhase.VERIFY -> {
                    WizardBody(stringResource(R.string.face_done_title), stringResource(R.string.face_done_body))
                    Spacer(Modifier.height(16.dp))
                    val s = similarity
                    AppCard {
                        LiveMeter(
                            stringResource(R.string.face_similarity), s ?: 0f, threshold, active = (s ?: 0f) >= threshold,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(if (s == null) R.string.q_no_face else if (s >= threshold) R.string.face_match else R.string.face_no_match),
                            style = MaterialTheme.typography.titleSmall,
                            color = if (s != null && s >= threshold) LocalExtra.current.success else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            error?.let { Spacer(Modifier.height(10.dp)); Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
            Spacer(Modifier.height(16.dp))
        }
        Row(Modifier.fillMaxWidth().padding(20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            when (phase) {
                EnrollPhase.READY -> PrimaryButton(stringResource(R.string.start), { phase = EnrollPhase.COLLECTING }, Modifier.fillMaxWidth(), Ic.Face, enabled = quality == 0)
                EnrollPhase.COLLECTING -> PrimaryButton(stringResource(R.string.collecting), {}, Modifier.fillMaxWidth(), enabled = false)
                EnrollPhase.VERIFY -> {
                    SecondaryButton(stringResource(R.string.again), { phase = EnrollPhase.COLLECTING }, Modifier.weight(1f), Ic.Refresh)
                    PrimaryButton(stringResource(R.string.next), onDone, Modifier.weight(1f))
                }
            }
        }
    }
}

// =====================================================================================
// Göz kırpma kalibrasyonu
// =====================================================================================

private enum class EyePhase { INTRO, OPEN, WINK, RELEASE, BOTH, PRACTICE }

@Composable
fun EyeSetupScreen(act: MainActivity, step: Int, total: Int, onDone: () -> Unit, onCancel: () -> Unit) {
    SetupLifecycle(act)
    var phase by remember { mutableStateOf(EyePhase.INTRO) }
    var mpL by remember { mutableFloatStateOf(0f) }
    var mpR by remember { mutableFloatStateOf(0f) }
    var leftIsMpLeft by remember { mutableStateOf(true) }
    var faceOk by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var profile by remember { mutableStateOf<EyeProfile?>(null) }
    var taps by remember { mutableIntStateOf(0) }
    var phaseProgress by remember { mutableFloatStateOf(0f) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        act.frames.collect { r ->
            faceOk = r.face != null
            r.face?.let { mpL = it.blinkMpLeft; mpR = it.blinkMpRight }
        }
    }

    LaunchedEffect(phase, attempt) {
        CalibProbe.phase = "eye_" + phase.name
        suspend fun collect(ms: Long, ok: (FaceObs) -> Boolean = { true }): List<FaceObs> {
            val list = mutableListOf<FaceObs>()
            val start = System.currentTimeMillis()
            withTimeoutOrNull(ms) {
                act.frames.collect { r ->
                    r.face?.let { if (ok(it)) list += it }
                    phaseProgress = ((System.currentTimeMillis() - start) / ms.toFloat()).coerceIn(0f, 1f)
                }
            }
            return list
        }
        /** Koşul [holdMs] boyunca sürekli sağlanana kadar bekle; sağlanan kareleri döndür. */
        suspend fun waitHold(holdMs: Long, timeoutMs: Long, cond: (FaceObs) -> Boolean): List<FaceObs>? {
            val got = mutableListOf<FaceObs>()
            var since = -1L
            return withTimeoutOrNull(timeoutMs) {
                act.frames.first { r ->
                    val f = r.face
                    if (f != null && cond(f)) {
                        if (since < 0) since = r.tMs
                        got += f
                        phaseProgress = ((r.tMs - since) / holdMs.toFloat()).coerceIn(0f, 1f)
                    } else { since = -1; got.clear(); phaseProgress = 0f }
                    since >= 0 && r.tMs - since >= holdMs
                }
                got.toList()
            }
        }
        when (phase) {
            EyePhase.INTRO, EyePhase.PRACTICE -> Unit
            EyePhase.OPEN -> {
                error = null
                delay(700)
                act.beep()
                val open = collect(1400)
                val o = EyeCalibration.mean(open) ?: run { error = R.string.eye_err_no_face; phase = EyePhase.INTRO; return@LaunchedEffect }
                // Sonraki adım için açık düzey
                OpenRef.v = o
                phase = EyePhase.WINK
            }
            EyePhase.WINK -> {
                val o = OpenRef.v!!
                act.beep()
                val frames = waitHold(900, 12_000) { f ->
                    val dl = f.blinkMpLeft - o.mpLeft; val dr = f.blinkMpRight - o.mpRight
                    (dl > 0.25f && dr < dl * 0.6f) || (dr > 0.25f && dl < dr * 0.6f)
                }
                if (frames == null) { error = R.string.eye_err_wink; phase = EyePhase.INTRO; return@LaunchedEffect }
                WinkRef.v = EyeCalibration.mean(frames)
                leftIsMpLeft = EyeCalibration.leftIsMpLeft(o, WinkRef.v!!)
                act.beep()
                phase = EyePhase.RELEASE
            }
            EyePhase.RELEASE -> {
                val o = OpenRef.v!!
                waitHold(400, 6000) { f -> f.blinkMpLeft < o.mpLeft + 0.15f && f.blinkMpRight < o.mpRight + 0.15f }
                phase = EyePhase.BOTH
            }
            EyePhase.BOTH -> {
                val o = OpenRef.v!!
                act.beep()
                val frames = waitHold(900, 12_000) { f -> f.blinkMpLeft > o.mpLeft + 0.25f && f.blinkMpRight > o.mpRight + 0.25f }
                act.beep(2)
                if (frames == null) { error = R.string.eye_err_both; phase = EyePhase.INTRO; return@LaunchedEffect }
                val res = EyeCalibration.compute(o, WinkRef.v, EyeCalibration.mean(frames))
                val p = res.profile
                if (p == null) {
                    error = when (res.error) {
                        EyeCalibration.Error.LEFT_NOT_CLOSED -> R.string.eye_err_wink
                        EyeCalibration.Error.RIGHT_NOT_OPEN -> R.string.eye_err_right_open
                        EyeCalibration.Error.BOTH_NOT_CLOSED -> R.string.eye_err_both
                        else -> R.string.eye_err_no_face
                    }
                    phase = EyePhase.INTRO; return@LaunchedEffect
                }
                // Önceki bakış kalibrasyonundan aşağı bakış eğimlerini koru
                val old = ProfileStore.loadEye(act)
                profile = if (old != null) p.withSlopes(old.slopeL, old.slopeR) else p
                taps = 0
                phase = EyePhase.PRACTICE
            }
        }
    }

    // Alıştırma: gerçek algılayıcıyla 3 sol göz kırpması
    LaunchedEffect(phase, profile) {
        val p = profile ?: return@LaunchedEffect
        if (phase != EyePhase.PRACTICE) return@LaunchedEffect
        val s = SettingsStore.load(act)
        val st = EyeState(p)
        val m = EyeGestureMachine(GestureConfig(minWinkMs = s.minWinkMs.toLong(), holdMs = s.holdMs.toLong(), bothMinMs = s.bothMinMs.toLong(), bothLongMs = s.bothLongMs.toLong()))
        val a = floatArrayOf(0f, 0f)
        act.frames.collect { r ->
            val f = r.face ?: return@collect
            st.update(f, 0.5f)
            for (e in m.update(r.tMs, st.leftClosed, st.rightClosed, a, 0f, 0f)) {
                if (e is GestureEvent.Tap && taps < 3) { taps++; CalibProbe.index = taps; act.beep() }
            }
        }
    }

    val lScore = if (leftIsMpLeft) mpL else mpR
    val rScore = if (leftIsMpLeft) mpR else mpL

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        WizardHeader(step, total, stringResource(R.string.eye_title), onCancel)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(8.dp))
            CameraBox(act, Modifier.fillMaxWidth(0.62f).aspectRatio(3f / 4f)) {
                if (!faceOk) Text(stringResource(R.string.q_no_face), color = Color.White, modifier = Modifier.align(Alignment.Center))
            }
            Spacer(Modifier.height(18.dp))
            val (title, body) = when (phase) {
                EyePhase.INTRO -> R.string.eye_intro_title to R.string.eye_intro_body
                EyePhase.OPEN -> R.string.eye_open_title to R.string.eye_open_body
                EyePhase.WINK -> R.string.eye_wink_title to R.string.eye_wink_body
                EyePhase.RELEASE -> R.string.eye_release_title to R.string.eye_release_body
                EyePhase.BOTH -> R.string.eye_both_title to R.string.eye_both_body
                EyePhase.PRACTICE -> R.string.eye_practice_title to R.string.eye_practice_body
            }
            WizardBody(stringResource(title), stringResource(body))
            Spacer(Modifier.height(16.dp))
            AppCard {
                val p = profile
                val cl = p?.closureL(lScore, 0.5f) ?: lScore
                val cr = p?.closureR(rScore, 0.5f) ?: rScore
                LiveMeter(stringResource(R.string.eye_left), cl.coerceIn(0f, 1f), if (p != null) EyeState.ON else null, active = p != null && cl > EyeState.ON)
                Spacer(Modifier.height(12.dp))
                LiveMeter(stringResource(R.string.eye_right), cr.coerceIn(0f, 1f), if (p != null) EyeState.ON else null, active = p != null && cr > EyeState.ON)
                if (phase in listOf(EyePhase.OPEN, EyePhase.WINK, EyePhase.BOTH)) {
                    Spacer(Modifier.height(14.dp))
                    androidx.compose.material3.LinearProgressIndicator(progress = { phaseProgress }, modifier = Modifier.fillMaxWidth().clip(CircleShape))
                }
                if (phase == EyePhase.PRACTICE) {
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        repeat(3) { i ->
                            val on = i < taps
                            Box(
                                Modifier.padding(horizontal = 8.dp).size(44.dp).clip(CircleShape)
                                    .background(if (on) LocalExtra.current.success else MaterialTheme.colorScheme.surfaceContainerHighest),
                                contentAlignment = Alignment.Center,
                            ) { Icon(if (on) Ic.Done else Ic.Eye, null, tint = if (on) Color.White else MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
            }
            error?.let {
                Spacer(Modifier.height(12.dp))
                Text(stringResource(it), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(12.dp))
        }
        Row(Modifier.fillMaxWidth().padding(20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            when (phase) {
                EyePhase.INTRO -> PrimaryButton(stringResource(if (error == null) R.string.start else R.string.try_again), { attempt++; phase = EyePhase.OPEN }, Modifier.fillMaxWidth(), Ic.Play, enabled = faceOk)
                EyePhase.PRACTICE -> {
                    SecondaryButton(stringResource(R.string.again), { phase = EyePhase.INTRO; profile = null }, Modifier.weight(1f), Ic.Refresh)
                    PrimaryButton(stringResource(if (taps >= 3) R.string.next else R.string.skip), {
                        profile?.let { ProfileStore.saveEye(act, it) }
                        onDone()
                    }, Modifier.weight(1f))
                }
                else -> PrimaryButton(stringResource(R.string.follow_instructions), {}, Modifier.fillMaxWidth(), enabled = false)
            }
        }
    }
}

private object OpenRef { var v: com.begenc.phonecontrol.core.EyeSample? = null }
private object WinkRef { var v: com.begenc.phonecontrol.core.EyeSample? = null }

@Composable
fun Bullet(text: String) {
    Row(Modifier.padding(vertical = 3.dp)) {
        Box(Modifier.padding(top = 8.dp).size(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
