package com.begenc.phonecontrol.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.begenc.phonecontrol.R
import com.begenc.phonecontrol.control.Readiness
import com.begenc.phonecontrol.control.Status
import com.begenc.phonecontrol.control.TrackingService
import com.begenc.phonecontrol.data.AppSettings
import com.begenc.phonecontrol.data.ControlMode
import com.begenc.phonecontrol.data.PointerSource
import com.begenc.phonecontrol.data.ProfileStore
import com.begenc.phonecontrol.data.SettingsStore
import com.begenc.phonecontrol.ui.theme.Ic
import com.begenc.phonecontrol.ui.theme.LocalExtra

@Composable
fun statusLabel(s: Status, mode: ControlMode): String = stringResource(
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

@Composable
fun HomeScreen(
    act: MainActivity, settings: AppSettings,
    onSettings: () -> Unit, onSetup: (ControlMode, Boolean) -> Unit, onQuickFix: () -> Unit, onTest: () -> Unit, onEnrollFace: () -> Unit,
) {
    val tick = act.resumeTick
    var permTick by remember { mutableIntStateOf(0) }
    val profTick by remember { ProfileStore.flow(act) }.collectAsState(0)
    val ready = remember(tick, permTick, profTick) { Readiness.check(act) }
    val running by TrackingService.running.collectAsState()
    val status by TrackingService.status.collectAsState()
    val mode = settings.mode
    val modeReady = ready.ready(mode, settings)
    var a11yDialog by remember { mutableStateOf(false) }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permTick++ }
    fun askPerms() {
        val p = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33) p += Manifest.permission.POST_NOTIFICATIONS
        permLauncher.launch(p.toTypedArray())
    }

    fun primaryAction() {
        when {
            running -> TrackingService.stop(act)
            !ready.camera -> askPerms()
            !ready.accessibility -> a11yDialog = true
            !modeReady -> onSetup(mode, false)
            else -> TrackingService.start(act)
        }
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Başlık
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(R.string.tagline), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onSettings, modifier = Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Icon(Ic.Settings, stringResource(R.string.settings), tint = MaterialTheme.colorScheme.onSurface)
            }
        }

        // Mod seçici
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ModeCard(
                Modifier.weight(1f), Ic.EyeFill, stringResource(R.string.mode_eye), stringResource(R.string.mode_eye_desc),
                selected = mode == ControlMode.EYE, configured = ready.eyeReady(settings),
            ) { SettingsStore.update(act) { it.copy(mode = ControlMode.EYE) } }
            ModeCard(
                Modifier.weight(1f), Ic.HandFill, stringResource(R.string.mode_hand), stringResource(R.string.mode_hand_desc),
                selected = mode == ControlMode.HAND, configured = true,
            ) { SettingsStore.update(act) { it.copy(mode = ControlMode.HAND) } }
        }

        SubModePicker(act, settings)

        HeroCard(running, status, mode, modeReady, ready, onClick = { primaryAction() })

        // Hazırlık listesi
        SectionLabel(stringResource(R.string.setup))
        AppCard(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
            CheckRow(Ic.Camera, stringResource(R.string.req_camera), stringResource(R.string.req_camera_desc), ready.camera, stringResource(R.string.allow)) { askPerms() }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            CheckRow(Ic.Accessibility, stringResource(R.string.req_a11y), stringResource(R.string.req_a11y_desc), ready.accessibility, stringResource(R.string.enable)) { a11yDialog = true }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            CheckRow(Ic.Face, stringResource(R.string.req_face), stringResource(R.string.req_face_desc), ready.face, stringResource(R.string.register)) { onEnrollFace() }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            if (mode == ControlMode.EYE) {
                CheckRow(Ic.Target, stringResource(R.string.req_eye_cal), stringResource(R.string.req_eye_cal_desc), ready.eyeReady(settings), stringResource(R.string.calibrate)) { onSetup(ControlMode.EYE, false) }
            } else {
                CheckRow(
                    Ic.Pinch, stringResource(R.string.req_hand_cal),
                    stringResource(if (ready.hand) R.string.req_hand_cal_desc else R.string.req_hand_cal_optional),
                    ready.hand, stringResource(R.string.calibrate), optional = true,
                ) { onSetup(ControlMode.HAND, false) }
            }
        }

        // Araçlar
        if (modeReady) {
            SectionLabel(stringResource(R.string.tools))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (mode == ControlMode.EYE && ready.gaze) ToolTile(Modifier.weight(1f), Ic.QuickFix, stringResource(R.string.quick_fix), onQuickFix)
                ToolTile(Modifier.weight(1f), Ic.Click, stringResource(R.string.test), onTest)
                ToolTile(Modifier.weight(1f), Ic.Refresh, stringResource(R.string.recalibrate)) { onSetup(mode, false) }
            }
        }

        // Jest rehberi
        SectionLabel(stringResource(if (mode == ControlMode.EYE) R.string.guide_eye else R.string.guide_hand))
        AppCard(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            if (mode == ControlMode.EYE) EyeGuide(settings) else HandGuide(settings)
        }

        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Icon(Ic.Lock, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.privacy_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(12.dp))
    }

    if (a11yDialog) {
        AlertDialog(
            onDismissRequest = { a11yDialog = false },
            icon = { Icon(Ic.Accessibility, null) },
            title = { Text(stringResource(R.string.a11y_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.a11y_body))
                    Text(stringResource(R.string.a11y_restricted), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = {
                        act.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${act.packageName}")))
                    }) { Text(stringResource(R.string.open_app_info)) }
                }
            },
            confirmButton = {
                TextButton(onClick = { a11yDialog = false; act.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text(stringResource(R.string.open_settings)) }
            },
            dismissButton = { TextButton(onClick = { a11yDialog = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** Seçili modun alt modları: göz için 2, el için 4. */
@Composable
private fun SubModePicker(act: MainActivity, s: AppSettings) {
    val cs = MaterialTheme.colorScheme
    AppCard(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
        Text(
            stringResource(R.string.submode_title).uppercase(), style = com.begenc.phonecontrol.ui.theme.Overline, color = cs.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp, top = 6.dp, bottom = 4.dp),
        )
        val items: List<Triple<Int, Int, Boolean>> = if (s.mode == ControlMode.EYE) {
            com.begenc.phonecontrol.data.EyeMode.entries.map { Triple(it.label, it.desc, it == s.eyeMode) }
        } else {
            com.begenc.phonecontrol.data.HandMode.entries.map { Triple(it.label, it.desc, it == s.handMode) }
        }
        items.forEachIndexed { i, (label, desc, sel) ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(if (sel) cs.primaryContainer.copy(alpha = 0.55f) else Color.Transparent)
                    .clickable {
                        SettingsStore.update(act) {
                            if (it.mode == ControlMode.EYE) it.copy(eyeMode = com.begenc.phonecontrol.data.EyeMode.entries[i])
                            else it.copy(handMode = com.begenc.phonecontrol.data.HandMode.entries[i])
                        }
                    }
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(22.dp).clip(CircleShape).border(2.dp, if (sel) cs.primary else cs.outline, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { if (sel) Box(Modifier.size(11.dp).clip(CircleShape).background(cs.primary)) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(label), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(desc), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun ModeCard(modifier: Modifier, icon: ImageVector, title: String, desc: String, selected: Boolean, configured: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val border by animateColorAsState(if (selected) cs.primary else cs.outlineVariant, label = "mb")
    val bg by animateColorAsState(if (selected) cs.primaryContainer.copy(alpha = if (LocalExtra.current.isDark) 0.55f else 0.7f) else cs.surfaceContainer, label = "mbg")
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier.clip(shape).background(bg).border(if (selected) 2.dp else 1.dp, border, shape).clickable(onClick = onClick).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(icon, if (selected) cs.onPrimary else cs.primary, if (selected) cs.primary else cs.primaryContainer, 44.dp)
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(22.dp).clip(CircleShape).border(2.dp, if (selected) cs.primary else cs.outline, CircleShape),
                contentAlignment = Alignment.Center,
            ) { if (selected) Box(Modifier.size(11.dp).clip(CircleShape).background(cs.primary)) }
        }
        Spacer(Modifier.height(14.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(2.dp))
        Text(desc, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, minLines = 2, maxLines = 3)
        Spacer(Modifier.height(10.dp))
        val ex = LocalExtra.current
        Text(
            stringResource(if (configured) R.string.ready else R.string.not_set_up),
            style = MaterialTheme.typography.labelMedium,
            color = if (configured) ex.success else cs.tertiary,
        )
    }
}

@Composable
private fun HeroCard(running: Boolean, status: Status, mode: ControlMode, modeReady: Boolean, ready: Readiness.State, onClick: () -> Unit) {
    val ex = LocalExtra.current
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(28.dp)
    val pulse = rememberInfiniteTransition(label = "pulse")
    val s by pulse.animateFloat(1f, if (running) 1.06f else 1f, infiniteRepeatable(tween(1100), RepeatMode.Reverse), label = "s")
    Box(
        Modifier.fillMaxWidth().clip(shape)
            .background(Brush.linearGradient(listOf(ex.heroStart, ex.heroEnd)))
            .padding(22.dp),
    ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            val (txt, dot) = when {
                running && (status == Status.ACTIVE) -> statusLabel(status, mode) to Color(0xFF6DF0A8)
                running -> statusLabel(status, mode) to Color(0xFFFFD08A)
                modeReady -> stringResource(R.string.ready_to_start) to Color(0xFFDDE1FF)
                else -> stringResource(R.string.setup_needed) to Color(0xFFFFD08A)
            }
            StatusPill(txt, dot, Color.White.copy(alpha = 0.14f))
            Spacer(Modifier.height(22.dp))
            Box(
                Modifier.size(112.dp).scale(s).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable(onClick = onClick),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(86.dp).clip(CircleShape).background(if (running) Color.White else Color.White.copy(alpha = 0.95f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (running) Ic.Power else if (modeReady) Ic.Play else if (mode == ControlMode.EYE) Ic.Eye else Ic.Hand,
                        null, tint = if (running) cs.error else ex.heroStart, modifier = Modifier.size(40.dp),
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            Text(
                stringResource(
                    when {
                        running -> R.string.hero_stop
                        !ready.camera -> R.string.hero_allow_camera
                        !ready.accessibility -> R.string.hero_enable_a11y
                        !modeReady -> R.string.hero_setup
                        mode == ControlMode.EYE -> R.string.hero_start_eye
                        else -> R.string.hero_start_hand
                    },
                ),
                style = MaterialTheme.typography.titleLarge, color = Color.White, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(if (running) R.string.hero_running_hint else R.string.hero_hint),
                style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.75f), textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun CheckRow(icon: ImageVector, title: String, desc: String, ok: Boolean, action: String, optional: Boolean = false, onFix: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val ex = LocalExtra.current
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBadge(
            icon, if (ok) ex.success else if (optional) cs.primary else cs.tertiary,
            if (ok) ex.successContainer else if (optional) cs.primaryContainer else cs.tertiaryContainer, 40.dp,
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        if (ok) Icon(Ic.Check, null, tint = ex.success, modifier = Modifier.size(24.dp))
        else TextButton(onClick = onFix) { Text(action) }
    }
}

@Composable
private fun ToolTile(modifier: Modifier, icon: ImageVector, label: String, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier.clip(RoundedCornerShape(20.dp)).background(cs.surfaceContainer).border(1.dp, cs.outlineVariant, RoundedCornerShape(20.dp))
            .clickable(onClick = onClick).padding(vertical = 16.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = cs.primary, modifier = Modifier.size(26.dp))
        Spacer(Modifier.height(8.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center, maxLines = 2)
    }
}

@Composable
fun EyeGuide(s: AppSettings) {
    val cs = MaterialTheme.colorScheme
    InfoRow(
        Ic.Eye, stringResource(R.string.g_eye_move),
        stringResource(
            when {
                s.eyeMode == com.begenc.phonecontrol.data.EyeMode.JOYSTICK -> R.string.g_eye_joy_desc
                s.pointerSource == PointerSource.GAZE -> R.string.g_eye_move_desc
                else -> R.string.g_head_move_desc
            },
        ),
    )
    InfoRow(Ic.Touch, stringResource(R.string.g_eye_tap), stringResource(R.string.g_eye_tap_desc), cs.secondary, cs.secondaryContainer)
    InfoRow(Ic.Swipe, stringResource(R.string.g_eye_drag), stringResource(R.string.g_eye_drag_desc), cs.secondary, cs.secondaryContainer)
    InfoRow(Ic.Smile, stringResource(R.string.g_eye_both), stringResource(R.string.g_eye_both_desc, stringResource(s.bothShort.label), stringResource(s.bothLong.label)), cs.tertiary, cs.tertiaryContainer)
}

@Composable
fun HandGuide(s: AppSettings) {
    val cs = MaterialTheme.colorScheme
    val clickF = stringResource(if (s.clickWithMiddle) R.string.finger_middle else R.string.finger_index)
    val volF = stringResource(if (s.clickWithMiddle) R.string.finger_index else R.string.finger_middle)
    InfoRow(Ic.FrontHand, stringResource(R.string.g_hand_move), stringResource(s.handMode.desc))
    InfoRow(Ic.Touch, stringResource(R.string.g_hand_tap), stringResource(R.string.g_hand_tap_desc, clickF), cs.secondary, cs.secondaryContainer)
    InfoRow(Ic.Swipe, stringResource(R.string.g_hand_drag), stringResource(R.string.g_hand_drag_desc, clickF), cs.secondary, cs.secondaryContainer)
    if (s.handVolume) InfoRow(Ic.Volume, stringResource(R.string.g_hand_volume), stringResource(R.string.g_hand_volume_desc, volF), cs.tertiary, cs.tertiaryContainer)
    InfoRow(Ic.Hand, stringResource(R.string.g_hand_poses), stringResource(R.string.g_hand_poses_desc, stringResource(s.fistAction.label), stringResource(s.victoryAction.label)), cs.tertiary, cs.tertiaryContainer)
}
