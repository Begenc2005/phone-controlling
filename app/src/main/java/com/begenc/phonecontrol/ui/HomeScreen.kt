package com.begenc.phonecontrol.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.begenc.phonecontrol.control.ControlAccessibilityService
import com.begenc.phonecontrol.control.TrackingService
import com.begenc.phonecontrol.core.EyeProfile
import com.begenc.phonecontrol.core.GazeModel
import com.begenc.phonecontrol.data.AppSettings
import com.begenc.phonecontrol.data.BlinkAction
import com.begenc.phonecontrol.data.ProfileStore
import com.begenc.phonecontrol.data.SettingsStore
import kotlin.math.roundToInt

enum class Screen { HOME, ENROLL, EYES, GAZE, TEST }

@Composable
fun App(act: MainActivity) {
    var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
    var pendingEye by remember { mutableStateOf<EyeProfile?>(null) }
    var pendingGaze by remember { mutableStateOf<GazeModel?>(null) }
    BackHandler(enabled = screen != Screen.HOME) { screen = Screen.HOME }

    // Uygulama yeniden oluşturulduysa ara durum kaybolmuş olabilir
    if ((screen == Screen.GAZE && pendingEye == null) || (screen == Screen.TEST && (pendingEye == null || pendingGaze == null))) {
        screen = Screen.HOME
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when (screen) {
            Screen.HOME -> HomeScreen(act, onEnroll = { screen = Screen.ENROLL }, onCalibrate = { screen = Screen.EYES })
            Screen.ENROLL -> EnrollScreen(act, onDone = { screen = Screen.EYES }, onCancel = { screen = Screen.HOME })
            Screen.EYES -> EyeCalibScreen(act, onDone = { pendingEye = it; screen = Screen.GAZE }, onCancel = { screen = Screen.HOME })
            Screen.GAZE -> GazeCalibScreen(act, pendingEye!!, onDone = { pendingGaze = it; screen = Screen.TEST }, onCancel = { screen = Screen.HOME })
            Screen.TEST -> GazeTestScreen(
                act, pendingEye!!, pendingGaze!!,
                onSave = {
                    ProfileStore.saveEye(act, pendingEye!!)
                    ProfileStore.saveGaze(act, pendingGaze!!)
                    screen = Screen.HOME
                },
                onRetry = { screen = Screen.GAZE },
                onCancel = { screen = Screen.HOME },
            )
        }
    }
}

private fun hasPerm(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

@Composable
fun HomeScreen(act: MainActivity, onEnroll: () -> Unit, onCalibrate: () -> Unit) {
    @Suppress("UNUSED_VARIABLE") val tick = act.resumeTick // onResume'da durumları yenile
    var permTick by remember { mutableStateOf(0) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permTick++ }

    val cam = remember(tick, permTick) { hasPerm(act, Manifest.permission.CAMERA) }
    val notif = remember(tick, permTick) { Build.VERSION.SDK_INT < 33 || hasPerm(act, Manifest.permission.POST_NOTIFICATIONS) }
    val a11y = remember(tick) { ControlAccessibilityService.isEnabled(act) }
    val face = remember(tick) { ProfileStore.loadFace(act) != null }
    val calib = remember(tick) { ProfileStore.loadEye(act) != null && ProfileStore.loadGaze(act) != null }
    val running by TrackingService.running.collectAsState()
    val status by TrackingService.status.collectAsState()
    val ready = cam && a11y && face && calib

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Göz Kontrol", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text("Telefonu dokunmadan, gözlerinle ve elinle kontrol et.", color = Color(0xFFAFC2DA))

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Hazırlık", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                StatusRow("Kamera izni", cam) {
                    val perms = mutableListOf(Manifest.permission.CAMERA)
                    if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
                    permLauncher.launch(perms.toTypedArray())
                }
                if (!notif) StatusRow("Bildirim izni", false) { permLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) }
                StatusRow("Erişilebilirlik servisi (tıklama için)", a11y) {
                    act.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
                if (!a11y) {
                    Text(
                        "Ayarlarda \"Göz Kontrol\" servisini aç. Anahtar gri / \"kısıtlı ayar\" diyorsa: " +
                            "Uygulama bilgisi → sağ üst ⋮ → \"Kısıtlanmış ayarlara izin ver\", sonra tekrar dene.",
                        fontSize = 12.sp, color = Color(0xFFAFC2DA),
                    )
                    TextButton(onClick = {
                        act.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${act.packageName}")))
                    }) { Text("Uygulama bilgisini aç") }
                }
                StatusRow("Yüz kaydı", face, actionLabel = "Kaydet") { onEnroll() }
                StatusRow("Göz + bakış kalibrasyonu", calib, actionLabel = "Kalibre et") { onCalibrate() }
            }
        }

        Button(
            onClick = { if (running) TrackingService.stop(act) else TrackingService.start(act) },
            enabled = ready || running,
            modifier = Modifier.fillMaxWidth().height(56.dp),
            colors = if (running) ButtonDefaults.buttonColors(containerColor = Color(0xFFE5534B)) else ButtonDefaults.buttonColors(),
        ) { Text(if (running) "Göz kontrolünü durdur" else "Göz kontrolünü başlat", fontSize = 17.sp) }
        if (running && status.isNotEmpty()) Text("Durum: $status", color = Color(0xFFAFC2DA))
        if (!ready && !running) Text("Başlatmak için yukarıdaki adımları tamamla.", fontSize = 13.sp, color = Color(0xFFAFC2DA))

        OutlinedButton(onClick = onEnroll, modifier = Modifier.fillMaxWidth()) {
            Text(if (face) "Kurulumu baştan yap (yüz + kalibrasyon)" else "Kuruluma başla")
        }

        HelpCard()
        SettingsCard(act)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun StatusRow(label: String, ok: Boolean, actionLabel: String = "Aç", onFix: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(if (ok) "✅" else "⚠️", fontSize = 18.sp)
        Spacer(Modifier.width(10.dp))
        Text(label, Modifier.weight(1f))
        if (!ok) TextButton(onClick = onFix) { Text(actionLabel) }
    }
}

@Composable
private fun HelpCard() {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Nasıl kullanılır", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            Text("👁  Ok, SAĞ gözünü (ve başını) takip eder.")
            Text("😉  SOL gözünü kısa kırp → okun olduğu yere tıklar.")
            Text("✊  SOL gözün kapalı kalsın → basılı tutar; sağ gözünle oku gezdirerek sürükle, sol gözünü açınca bırakır.")
            Text("😌  İKİ gözünü birlikte kapat → seçtiğin eylem (kısa ve uzun için ayrı ayrı).")
            Text("🤏  Başparmak + işaret parmağını birleştir, aşağı çek → ses kısılır; yukarı çek → ses açılır.")
            Text("🔒  Sadece kayıtlı yüzün ile çalışır.", color = Color(0xFFAFC2DA), fontSize = 13.sp)
        }
    }
}

@Composable
private fun SettingsCard(ctx: Context) {
    var s by remember { mutableStateOf(SettingsStore.load(ctx)) }
    fun upd(n: AppSettings) {
        val fixed = if (n.bothLongMs < n.bothMinMs + 400) n.copy(bothLongMs = n.bothMinMs + 400) else n
        s = fixed; SettingsStore.save(ctx, fixed)
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Gelişmiş kontroller", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            ActionPicker("İki göz KISA kapat", s.bothShortAction) { upd(s.copy(bothShortAction = it)) }
            ActionPicker("İki göz UZUN kapat", s.bothLongAction) { upd(s.copy(bothLongAction = it)) }

            LabeledSlider("İmleç hassasiyeti", s.gain, 0.6f..2.0f, "×%.1f".format(s.gain)) { upd(s.copy(gain = it)) }
            LabeledSlider("Yumuşatma (titreme ↔ gecikme)", s.smoothing, 0f..1f, "%d%%".format((s.smoothing * 100).roundToInt())) {
                upd(s.copy(smoothing = it))
            }
            LabeledSlider("Sürükleme için sol gözü kapalı tut", s.holdMs.toFloat(), 300f..1500f, "${s.holdMs} ms") {
                upd(s.copy(holdMs = it.roundToInt() / 50 * 50))
            }
            LabeledSlider("Tıklama sayılan en kısa kırpma", s.minWinkMs.toFloat(), 80f..400f, "${s.minWinkMs} ms") {
                upd(s.copy(minWinkMs = it.roundToInt() / 10 * 10))
            }
            LabeledSlider("İki göz KISA kapama (en az)", s.bothMinMs.toFloat(), 300f..1200f, "${s.bothMinMs} ms") {
                upd(s.copy(bothMinMs = it.roundToInt() / 50 * 50))
            }
            LabeledSlider("İki göz UZUN kapama", s.bothLongMs.toFloat(), 900f..3500f, "${s.bothLongMs} ms") {
                upd(s.copy(bothLongMs = it.roundToInt() / 100 * 100))
            }
            LabeledSlider("Yüz eşleşme eşiği (yüksek = daha sıkı)", s.faceThreshold, 0.35f..0.85f, "%.2f".format(s.faceThreshold)) {
                upd(s.copy(faceThreshold = it))
            }
            SwitchRow("Yüz kilidi (yalnız kayıtlı yüz)", s.faceLock) { upd(s.copy(faceLock = it)) }
            SwitchRow("Çimdik + çekme ile ses", s.volumeGesture) { upd(s.copy(volumeGesture = it)) }
            SwitchRow("Titreşimli geri bildirim", s.haptics) { upd(s.copy(haptics = it)) }
            TextButton(onClick = { upd(AppSettings()) }) { Text("Varsayılanlara dön") }
        }
    }
}

@Composable
private fun ActionPicker(label: String, value: BlinkAction, onPick: (BlinkAction) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Box {
            OutlinedButton(onClick = { open = true }) { Text(value.label, fontSize = 13.sp) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                BlinkAction.entries.forEach { a ->
                    DropdownMenuItem(text = { Text(a.label) }, onClick = { onPick(a); open = false })
                }
            }
        }
    }
}

@Composable
private fun LabeledSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, valueText: String, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Row {
            Text(label, Modifier.weight(1f), fontSize = 14.sp)
            Text(valueText, fontSize = 14.sp, color = MaterialTheme.colorScheme.secondary)
        }
        Slider(value = value.coerceIn(range), onValueChange = onChange, valueRange = range)
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
