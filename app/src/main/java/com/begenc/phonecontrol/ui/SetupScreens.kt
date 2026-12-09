package com.begenc.phonecontrol.ui

import android.app.Activity
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.begenc.phonecontrol.core.BlinkState
import com.begenc.phonecontrol.core.CursorMapper
import com.begenc.phonecontrol.core.EyeCalibration
import com.begenc.phonecontrol.core.EyeGestureMachine
import com.begenc.phonecontrol.core.EyeProfile
import com.begenc.phonecontrol.core.FaceObs
import com.begenc.phonecontrol.core.FaceVerifier
import com.begenc.phonecontrol.core.GazeModel
import com.begenc.phonecontrol.core.GestureConfig
import com.begenc.phonecontrol.core.GestureEvent
import com.begenc.phonecontrol.data.ProfileStore
import com.begenc.phonecontrol.data.SettingsStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.hypot

private val Muted = Color(0xFFAFC2DA)

private fun isFrontal(f: FaceObs): Boolean {
    val g = f.gazeFeatures(true)
    return abs(g[2]) < 0.22 && f.interocular() > f.imgW * 0.12f
}

@Composable
private fun CameraPreview(act: MainActivity, modifier: Modifier) {
    AndroidView(
        factory = { ctx ->
            PreviewView(ctx).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                act.startCamera(this)
            }
        },
        modifier = modifier,
    )
}

@Composable
private fun SetupLifecycle(act: MainActivity) {
    DisposableEffect(Unit) {
        act.keepScreenOn(true)
        onDispose { act.stopCamera(); act.keepScreenOn(false) }
    }
}

@Composable
private fun HideSystemBars() {
    val view = LocalView.current
    DisposableEffect(Unit) {
        val window = (view.context as Activity).window
        val c = WindowCompat.getInsetsController(window, view)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { c.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

// =====================================================================================
// 1) Yüz kaydı
// =====================================================================================

private enum class EnrollPhase { READY, COLLECTING, VERIFY }

@Composable
fun EnrollScreen(act: MainActivity, onDone: () -> Unit, onCancel: () -> Unit) {
    SetupLifecycle(act)
    var phase by remember { mutableStateOf(EnrollPhase.READY) }
    var faceVisible by remember { mutableStateOf(false) }
    var frontal by remember { mutableStateOf(false) }
    var collected by remember { mutableIntStateOf(0) }
    var similarity by remember { mutableStateOf<Float?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val target = 12

    LaunchedEffect(Unit) {
        act.frames.collect { r ->
            faceVisible = r.face != null
            frontal = r.face?.let(::isFrontal) == true
        }
    }
    LaunchedEffect(phase) {
        when (phase) {
            EnrollPhase.COLLECTING -> {
                error = null; collected = 0
                val list = mutableListOf<FloatArray>()
                var lastReq = 0L
                withTimeoutOrNull(25_000) {
                    act.frames.first { r ->
                        val e = r.embedding
                        val f = r.face
                        if (e != null && f != null && isFrontal(f)) { list += e; collected = list.size }
                        if (r.tMs - lastReq > 250) { lastReq = r.tMs; act.requestEmbedding() }
                        list.size >= target
                    }
                }
                if (list.size >= 8) {
                    ProfileStore.saveFace(act, list)
                    act.beep()
                    phase = EnrollPhase.VERIFY
                } else {
                    error = act.cameraError ?: "Yeterli yüz örneği alınamadı. Yüzünü iyi aydınlatılmış şekilde, telefona düz bakarak tut ve tekrar dene."
                    phase = EnrollPhase.READY
                }
            }
            EnrollPhase.VERIFY -> {
                val v = FaceVerifier(ProfileStore.loadFace(act) ?: return@LaunchedEffect, 0f)
                var lastReq = 0L
                act.frames.collect { r ->
                    r.embedding?.let { similarity = v.similarity(it) }
                    if (r.face == null) similarity = null
                    if (r.tMs - lastReq > 300) { lastReq = r.tMs; act.requestEmbedding() }
                }
            }
            EnrollPhase.READY -> Unit
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        CameraPreview(act, Modifier.fillMaxSize())
        Column(Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(16.dp)) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("1/3 · Yüz kaydı", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    when (phase) {
                        EnrollPhase.READY -> {
                            Text("Telefonu normal kullandığın mesafede tut, yüzün tamamen görünsün ve ışık yüzüne gelsin. Kayıt sırasında başını çok hafif sağa-sola oynatabilirsin.")
                            Text(
                                when { !faceVisible -> "⚠️ Yüz görünmüyor"; !frontal -> "↔️ Telefona düz bak / biraz yaklaş"; else -> "✅ Yüz algılandı" },
                                color = Muted,
                            )
                        }
                        EnrollPhase.COLLECTING -> {
                            Text("Kaydediliyor… telefona bak.")
                            LinearProgressIndicator(progress = { collected / target.toFloat() }, modifier = Modifier.fillMaxWidth())
                        }
                        EnrollPhase.VERIFY -> {
                            Text("Yüzün kaydedildi. Doğrulama testi:")
                            val s = similarity
                            Text(
                                if (s == null) "Yüz bekleniyor…"
                                else "Benzerlik: %.2f  %s".format(s, if (s >= SettingsStore.load(act).faceThreshold) "✅ sen" else "❌ tanınmadı"),
                                fontSize = 18.sp,
                            )
                            Text("Başka biri kameraya baktığında değer eşiğin altında kalmalı.", color = Muted, fontSize = 13.sp)
                        }
                    }
                    error?.let { Text(it, color = Color(0xFFFF8A80)) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = onCancel) { Text("İptal") }
                        when (phase) {
                            EnrollPhase.READY -> Button(onClick = { phase = EnrollPhase.COLLECTING }, enabled = faceVisible) { Text("Kaydı başlat") }
                            EnrollPhase.COLLECTING -> Unit
                            EnrollPhase.VERIFY -> {
                                OutlinedButton(onClick = { phase = EnrollPhase.COLLECTING }) { Text("Tekrar") }
                                Button(onClick = onDone) { Text("Devam") }
                            }
                        }
                    }
                }
            }
        }
    }
}

// =====================================================================================
// 2) Göz kalibrasyonu: açık / sadece sol kapalı / iki göz kapalı
// =====================================================================================

@Composable
fun EyeCalibScreen(act: MainActivity, onDone: (EyeProfile) -> Unit, onCancel: () -> Unit) {
    SetupLifecycle(act)
    var running by remember { mutableStateOf(false) }
    var instruction by remember { mutableStateOf("") }
    var stepNo by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var faceVisible by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { act.frames.collect { faceVisible = it.face != null } }
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        error = null
        suspend fun phase(no: Int, text: String, settleMs: Long, collectMs: Long, endBeeps: Int): List<FaceObs> {
            stepNo = no; instruction = text
            act.beep(1)
            delay(settleMs)
            val list = mutableListOf<FaceObs>()
            withTimeoutOrNull(collectMs) { act.frames.collect { r -> r.face?.let { list += it } } }
            act.beep(endBeeps)
            return list
        }
        delay(600)
        val open = phase(1, "İki gözün AÇIK, ekrana bak", 900, 1500, 1)
        val left = phase(2, "Sadece SOL gözünü kapat\n(kendi solun — sağ gözün açık kalsın)", 1300, 1700, 1)
        stepNo = 0; instruction = "Gözlerini aç…"; delay(1000)
        val both = phase(3, "İKİ gözünü birden kapat\nçift bip sesini duyunca aç", 1300, 1700, 2)
        delay(500)
        val res = EyeCalibration.compute(EyeCalibration.mean(open), EyeCalibration.mean(left), EyeCalibration.mean(both))
        running = false
        val p = res.profile
        if (p != null) onDone(p) else error = res.error
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("2/3 · Göz kalibrasyonu", fontWeight = FontWeight.Bold, fontSize = 20.sp)
        Box(Modifier.fillMaxWidth().height(260.dp).clip(RoundedCornerShape(16.dp)).background(Color.Black)) {
            CameraPreview(act, Modifier.fillMaxSize())
            if (!faceVisible) Text("Yüz görünmüyor", Modifier.align(Alignment.Center), color = Color(0xFFFF8A80))
        }
        if (!running) {
            Text("Göz kırpmalarını sana göre ayarlamak için 3 kısa adım var. Sesli uyarıları takip et (sesi açık tut).")
            Text("• Gözler açık  • Sadece sol göz kapalı  • İki göz kapalı", color = Muted)
            error?.let { Text(it, color = Color(0xFFFF8A80)) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onCancel) { Text("İptal") }
                Button(onClick = { running = true }, enabled = faceVisible) { Text(if (error == null) "Başla" else "Tekrar dene") }
            }
        } else {
            if (stepNo > 0) Text("Adım $stepNo / 3", color = Muted)
            Text(instruction, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, lineHeight = 34.sp)
        }
    }
}

// =====================================================================================
// 3) Bakış kalibrasyonu: 9 nokta
// =====================================================================================

private val CALIB_POINTS = listOf(
    Offset(0.5f, 0.5f),
    Offset(0.07f, 0.06f), Offset(0.5f, 0.06f), Offset(0.93f, 0.06f),
    Offset(0.93f, 0.5f), Offset(0.93f, 0.94f), Offset(0.5f, 0.94f),
    Offset(0.07f, 0.94f), Offset(0.07f, 0.5f),
    Offset(0.3f, 0.28f), Offset(0.7f, 0.72f),
)

@Composable
fun GazeCalibScreen(act: MainActivity, eye: EyeProfile, onDone: (GazeModel) -> Unit, onCancel: () -> Unit) {
    SetupLifecycle(act)
    HideSystemBars()
    val view = LocalView.current
    var origin by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var target by remember { mutableStateOf(CALIB_POINTS[0]) }
    var collecting by remember { mutableStateOf(false) }
    var intro by remember { mutableStateOf(true) }
    var progress by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }

    DisposableEffect(Unit) { act.startCamera(null); onDispose { } }

    LaunchedEffect(size, attempt) {
        if (size == IntSize.Zero) return@LaunchedEffect
        error = null; intro = true; progress = 0
        target = CALIB_POINTS[0]
        delay(3000)
        intro = false
        val blink = BlinkState(eye)
        val feats = ArrayList<DoubleArray>()
        val targets = ArrayList<DoubleArray>()
        for ((i, p) in CALIB_POINTS.withIndex()) {
            target = p; collecting = false
            delay(if (i == 0) 600 else 1100)
            collecting = true
            val per = ArrayList<DoubleArray>()
            withTimeoutOrNull(1000) {
                act.frames.collect { r ->
                    val f = r.face ?: return@collect
                    blink.update(f)
                    if (!blink.leftClosed && !blink.rightClosed && !blink.rightClosing) per += f.gazeFeatures(eye.rightEyeIsMeshRight)
                }
            }
            collecting = false
            if (per.size < 4) {
                error = "Gözlerin bu noktada algılanamadı. Yüzün kamerada tam görünsün, ışığı artır ve gözlerini açık tut."
                return@LaunchedEffect
            }
            val sx = origin.x + p.x * size.width
            val sy = origin.y + p.y * size.height
            GazeModel.trimOutliers(per).forEach { feats += it; targets += doubleArrayOf(sx.toDouble(), sy.toDouble()) }
            progress = i + 1
        }
        act.beep(2)
        val scr = act.realScreenSize()
        onDone(GazeModel.fit(feats, targets, scr.x, scr.y))
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black).onGloballyPositioned { c ->
            size = c.size
            val loc = IntArray(2); view.rootView.getLocationOnScreen(loc)
            val p = c.positionInWindow()
            origin = Offset(loc[0] + p.x, loc[1] + p.y)
        },
    ) {
        val anim by animateOffsetAsState(target, tween(650), label = "dot")
        val radius by animateFloatAsState(if (collecting) 9f else 22f, tween(if (collecting) 900 else 300), label = "r")
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(anim.x * this.size.width, anim.y * this.size.height)
            drawCircle(Color(0xFFFF4D4D), radius = radius.dp.toPx(), center = c)
            drawCircle(Color.White, radius = 3.dp.toPx(), center = c)
        }
        if (intro || error != null) {
            Column(
                Modifier.align(Alignment.Center).padding(top = 160.dp).padding(horizontal = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("3/3 · Bakış kalibrasyonu", fontWeight = FontWeight.Bold, fontSize = 20.sp, color = Color.White)
                if (error == null) {
                    Text(
                        "Kırmızı noktaya bak ve gözlerinle takip et. Nokta küçülürken bakışını ayırma. Başını doğal şekilde hafif oynatabilirsin.",
                        textAlign = TextAlign.Center, color = Muted,
                    )
                } else {
                    Text(error!!, textAlign = TextAlign.Center, color = Color(0xFFFF8A80))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = onCancel) { Text("İptal") }
                        Button(onClick = { attempt++ }) { Text("Tekrar dene") }
                    }
                }
            }
        } else {
            Text(
                "$progress / ${CALIB_POINTS.size}", color = Color(0x66FFFFFF), fontSize = 12.sp,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 72.dp),
            )
        }
    }
}

// =====================================================================================
// 4) Test: oku hedeflere götür, sol göz kırparak tıkla
// =====================================================================================

private val TEST_TARGETS = listOf(
    Offset(0.15f, 0.12f), Offset(0.85f, 0.12f), Offset(0.5f, 0.38f), Offset(0.15f, 0.62f), Offset(0.85f, 0.62f),
)

@Composable
fun GazeTestScreen(
    act: MainActivity, eye: EyeProfile, gaze: GazeModel,
    onSave: () -> Unit, onRetry: () -> Unit, onCancel: () -> Unit,
) {
    SetupLifecycle(act)
    HideSystemBars()
    val view = LocalView.current
    var origin by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var cursor by remember { mutableStateOf(Offset(-500f, -500f)) }
    var hits by remember { mutableStateOf(setOf<Int>()) }
    var lastTap by remember { mutableStateOf<Offset?>(null) }
    var pressing by remember { mutableStateOf(false) }

    DisposableEffect(Unit) { act.startCamera(null); onDispose { } }

    LaunchedEffect(Unit) {
        val s = SettingsStore.load(act)
        val mapper = CursorMapper(gaze).apply { gain = s.gain.toDouble(); setSmoothing(s.smoothing) }
        val blink = BlinkState(eye)
        val machine = EyeGestureMachine(GestureConfig(minWinkMs = s.minWinkMs.toLong(), holdMs = s.holdMs.toLong()))
        val scr = act.realScreenSize()
        act.frames.collect { r ->
            val f = r.face ?: return@collect
            blink.update(f)
            val pos = if (!blink.rightClosing) mapper.update(f.gazeFeatures(eye.rightEyeIsMeshRight), r.tMs, scr.x, scr.y)
            else floatArrayOf(mapper.x, mapper.y)
            cursor = Offset(pos[0], pos[1])
            for (e in machine.update(r.tMs, blink.leftClosed, blink.rightClosed, pos[0], pos[1])) {
                if (e is GestureEvent.Tap) {
                    val local = Offset(e.x - origin.x, e.y - origin.y)
                    lastTap = local
                    val hitR = size.width * 0.13f
                    val idx = TEST_TARGETS.indexOfFirst { t -> hypot(local.x - t.x * size.width, local.y - t.y * size.height) < hitR }
                    if (idx >= 0) hits = hits + idx
                    act.beep()
                }
            }
            pressing = machine.phase == EyeGestureMachine.Phase.LEFT_PENDING || machine.phase == EyeGestureMachine.Phase.DRAGGING
        }
    }

    Box(
        Modifier.fillMaxSize().background(Color(0xFF0B1220)).onGloballyPositioned { c ->
            size = c.size
            val loc = IntArray(2); view.rootView.getLocationOnScreen(loc)
            val p = c.positionInWindow()
            origin = Offset(loc[0] + p.x, loc[1] + p.y)
        },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = this.size.width * 0.13f
            TEST_TARGETS.forEachIndexed { i, t ->
                val c = Offset(t.x * this.size.width, t.y * this.size.height)
                drawCircle(if (i in hits) Color(0x5544DD77) else Color(0x22FFFFFF), r, c)
                drawCircle(if (i in hits) Color(0xFF44DD77) else Color(0x88FFFFFF), r, c, style = Stroke(2.dp.toPx()))
            }
            lastTap?.let { drawCircle(Color(0xFFFFC83D), 6.dp.toPx(), it) }
            // Ok imleci
            val tip = Offset(cursor.x - origin.x, cursor.y - origin.y)
            val s = 1.15f * density
            val arrow = Path().apply {
                moveTo(0f, 0f); lineTo(0f, 30f * s); lineTo(7.5f * s, 23f * s); lineTo(12.5f * s, 34f * s)
                lineTo(17f * s, 32f * s); lineTo(12f * s, 21f * s); lineTo(22f * s, 21f * s); close()
                translate(tip)
            }
            drawPath(arrow, if (pressing) Color(0xFFFFC83D) else Color.White)
            drawPath(arrow, Color.Black, style = Stroke(2.dp.toPx()))
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(16.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Test: oku dairelere götür ve SOL gözünü kırparak tıkla.", color = Color.White, fontWeight = FontWeight.SemiBold)
            Text("İsabet: ${hits.size} / ${TEST_TARGETS.size} · İmleç kayıyorsa ayarlardan hassasiyeti değiştirebilir ya da tekrar kalibre edebilirsin.", color = Muted, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onCancel) { Text("İptal") }
                OutlinedButton(onClick = onRetry) { Text("Tekrar kalibre et") }
                Button(onClick = onSave) { Text("Kaydet") }
            }
        }
    }
}
