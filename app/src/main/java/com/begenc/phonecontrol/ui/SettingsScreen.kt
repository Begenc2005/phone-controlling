package com.begenc.phonecontrol.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.begenc.phonecontrol.R
import com.begenc.phonecontrol.control.TrackingService
import com.begenc.phonecontrol.data.Action
import com.begenc.phonecontrol.data.AppLanguage
import com.begenc.phonecontrol.data.AppSettings
import com.begenc.phonecontrol.data.EyeMode
import com.begenc.phonecontrol.data.HandMode
import com.begenc.phonecontrol.data.PointerSource
import com.begenc.phonecontrol.data.ProfileStore
import com.begenc.phonecontrol.data.SettingsStore
import com.begenc.phonecontrol.data.ThemeMode
import com.begenc.phonecontrol.ui.theme.Ic
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(act: MainActivity, s: AppSettings, onBack: () -> Unit, onEnrollFace: () -> Unit) {
    fun upd(f: (AppSettings) -> AppSettings) = SettingsStore.update(act, f)
    var resetDialog by remember { mutableStateOf(false) }
    val pct: (Float) -> String = { "${(it * 100).roundToInt()}%" }
    val actions = Action.entries.toList()

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Ic.Back, stringResource(R.string.back)) }
            Text(stringResource(R.string.settings), style = MaterialTheme.typography.headlineSmall)
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Görünüm
            SectionLabel(stringResource(R.string.s_appearance))
            AppCard {
                Text(stringResource(R.string.s_theme), style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(10.dp))
                Segmented(
                    ThemeMode.entries.toList(), s.theme, label = { stringResource(it.label) },
                    icon = { when (it) { ThemeMode.SYSTEM -> Ic.Auto; ThemeMode.LIGHT -> Ic.Light; ThemeMode.DARK -> Ic.Dark } },
                ) { m -> upd { it.copy(theme = m) } }
                Spacer(Modifier.height(18.dp))
                Text(stringResource(R.string.s_language), style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                AppLanguage.entries.forEach { l ->
                    val sel = l == s.language
                    Row(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                            .background(if (sel) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f) else androidx.compose.ui.graphics.Color.Transparent)
                            .clickable { upd { it.copy(language = l) } }.padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Ic.Language, null, tint = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(14.dp))
                        Text(if (l == AppLanguage.SYSTEM) stringResource(R.string.lang_system) else l.nativeName, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        if (sel) Icon(Ic.Done, null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            // Göz modu
            SectionLabel(stringResource(R.string.mode_eye))
            AppCard(padding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)) {
                SettingChoice(stringResource(R.string.submode_title), s.eyeMode, EyeMode.entries.toList(), { stringResource(it.label) }, { v -> upd { it.copy(eyeMode = v) } }, Ic.Eye)
                Text(stringResource(s.eyeMode.desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (s.eyeMode == EyeMode.JOYSTICK) {
                    SettingSlider(stringResource(R.string.s_joy_speed), s.eyeJoySpeed, 5f..120f, "${s.eyeJoySpeed.roundToInt()} mm/s", { v -> upd { it.copy(eyeJoySpeed = v) } }, stringResource(R.string.s_joy_speed_desc))
                    SettingSlider(stringResource(R.string.s_joy_zone), s.eyeJoyZone, 0.25f..0.7f, pct(s.eyeJoyZone), { v -> upd { it.copy(eyeJoyZone = v) } }, stringResource(R.string.s_joy_zone_desc))
                }
                if (s.eyeMode == EyeMode.POINT) {
                Text(stringResource(R.string.s_pointer_source), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 10.dp))
                Spacer(Modifier.height(10.dp))
                Segmented(PointerSource.entries.toList(), s.pointerSource, label = { stringResource(it.label) }, icon = { if (it == PointerSource.GAZE) Ic.Eye else Ic.Face }) { v ->
                    upd { it.copy(pointerSource = v) }
                }
                Text(stringResource(s.pointerSource.hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                }
                if (s.eyeMode == EyeMode.POINT && s.pointerSource == PointerSource.GAZE) {
                    SettingSlider(stringResource(R.string.s_head_assist), s.headAssist, 0f..1f, pct(s.headAssist), { v -> upd { it.copy(headAssist = v) } }, stringResource(R.string.s_head_assist_desc))
                } else if (s.eyeMode == EyeMode.POINT) {
                    SettingSlider(stringResource(R.string.s_head_sens), s.headSensitivity, 0.5f..2f, "×%.1f".format(s.headSensitivity), { v -> upd { it.copy(headSensitivity = v) } })
                }
                if (s.eyeMode == EyeMode.POINT) SettingSlider(stringResource(R.string.s_smooth), s.eyeSmooth, 0f..1f, pct(s.eyeSmooth), { v -> upd { it.copy(eyeSmooth = v) } }, stringResource(R.string.s_smooth_desc))
                if (s.eyeMode == EyeMode.POINT) SettingSlider(stringResource(R.string.s_stability), s.eyeStability, 0f..1f, pct(s.eyeStability), { v -> upd { it.copy(eyeStability = v) } }, stringResource(R.string.s_stability_desc))
                SettingSwitch(stringResource(R.string.s_magnet), s.magnet, { v -> upd { it.copy(magnet = v) } }, stringResource(R.string.s_magnet_desc), Ic.Target)
                SettingChoice(stringResource(R.string.s_both_short), s.bothShort, actions, { stringResource(it.label) }, { v -> upd { it.copy(bothShort = v) } }, Ic.Smile)
                SettingChoice(stringResource(R.string.s_both_long), s.bothLong, actions, { stringResource(it.label) }, { v -> upd { it.copy(bothLong = v) } }, Ic.Smile)
                SettingSlider(stringResource(R.string.s_hold), s.holdMs.toFloat(), 350f..1400f, "${s.holdMs} ms", { v -> upd { it.copy(holdMs = (v / 50).roundToInt() * 50) } }, stringResource(R.string.s_hold_desc))
                SettingSlider(stringResource(R.string.s_min_wink), s.minWinkMs.toFloat(), 80f..350f, "${s.minWinkMs} ms", { v -> upd { it.copy(minWinkMs = (v / 10).roundToInt() * 10) } })
                SettingSlider(stringResource(R.string.s_both_min), s.bothMinMs.toFloat(), 300f..1200f, "${s.bothMinMs} ms", { v ->
                    upd { it.copy(bothMinMs = (v / 50).roundToInt() * 50, bothLongMs = maxOf(it.bothLongMs, (v / 50).roundToInt() * 50 + 400)) }
                })
                SettingSlider(stringResource(R.string.s_both_long_ms), s.bothLongMs.toFloat(), 900f..3500f, "${s.bothLongMs} ms", { v ->
                    upd { it.copy(bothLongMs = maxOf((v / 100).roundToInt() * 100, it.bothMinMs + 400)) }
                })
            }

            // El modu
            SectionLabel(stringResource(R.string.mode_hand))
            AppCard(padding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)) {
                SettingChoice(stringResource(R.string.submode_title), s.handMode, HandMode.entries.toList(), { stringResource(it.label) }, { v -> upd { it.copy(handMode = v) } }, Ic.FrontHand)
                Text(stringResource(s.handMode.desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val joyMode = s.handMode == HandMode.PALM_JOYSTICK || s.handMode == HandMode.FINGER_GRID
                if (joyMode) SettingSlider(stringResource(R.string.s_joy_speed), s.handJoySpeed, 5f..150f, "${s.handJoySpeed.roundToInt()} mm/s", { v -> upd { it.copy(handJoySpeed = v) } }, stringResource(R.string.s_joy_speed_desc))
                SettingSwitch(stringResource(R.string.s_mirror), s.handMirror, { v -> upd { it.copy(handMirror = v) } }, stringResource(R.string.s_mirror_desc), Ic.Swipe)
                SettingSwitch(stringResource(R.string.s_hud), s.showHud, { v -> upd { it.copy(showHud = v) } }, stringResource(R.string.s_hud_desc), Ic.Target)
                SettingChoice(
                    stringResource(R.string.s_click_finger), s.clickWithMiddle, listOf(true, false),
                    { stringResource(if (it) R.string.finger_middle else R.string.finger_index) }, { v -> upd { it.copy(clickWithMiddle = v) } }, Ic.Touch,
                )
                if (!joyMode) SettingSlider(stringResource(R.string.s_hand_sens), s.handSensitivity, 0.6f..2.2f, "×%.1f".format(s.handSensitivity), { v -> upd { it.copy(handSensitivity = v) } }, stringResource(R.string.s_hand_sens_desc))
                SettingSlider(stringResource(R.string.s_smooth), s.handSmooth, 0f..1f, pct(s.handSmooth), { v -> upd { it.copy(handSmooth = v) } })
                SettingSlider(stringResource(R.string.s_pinch_hold), s.pinchHoldMs.toFloat(), 250f..1000f, "${s.pinchHoldMs} ms", { v -> upd { it.copy(pinchHoldMs = (v / 50).roundToInt() * 50) } })
                SettingSwitch(stringResource(R.string.s_hand_volume), s.handVolume, { v -> upd { it.copy(handVolume = v) } }, stringResource(R.string.s_hand_volume_desc), Ic.Volume)
                SettingChoice(stringResource(R.string.s_fist), s.fistAction, actions, { stringResource(it.label) }, { v -> upd { it.copy(fistAction = v) } }, Ic.Hand)
                SettingChoice(stringResource(R.string.s_victory), s.victoryAction, actions, { stringResource(it.label) }, { v -> upd { it.copy(victoryAction = v) } }, Ic.FrontHand)
            }

            // Güvenlik ve geri bildirim
            SectionLabel(stringResource(R.string.s_security))
            AppCard(padding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)) {
                SettingSwitch(stringResource(R.string.s_face_lock), s.faceLock, { v -> upd { it.copy(faceLock = v) } }, stringResource(R.string.s_face_lock_desc), Ic.Lock)
                SettingSlider(stringResource(R.string.s_face_thr), s.faceThreshold, 0.35f..0.8f, "%.2f".format(s.faceThreshold), { v -> upd { it.copy(faceThreshold = v) } }, stringResource(R.string.s_face_thr_desc))
                TextButton(onClick = onEnrollFace) { Icon(Ic.Face, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.s_reenroll)) }
            }
            SectionLabel(stringResource(R.string.s_feedback))
            AppCard(padding = PaddingValues(horizontal = 18.dp, vertical = 6.dp)) {
                SettingSwitch(stringResource(R.string.s_haptics), s.haptics, { v -> upd { it.copy(haptics = v) } }, icon = Ic.Vibration)
                SettingSwitch(stringResource(R.string.s_sounds), s.sounds, { v -> upd { it.copy(sounds = v) } }, icon = Ic.Volume)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 4.dp)) {
                SecondaryButton(stringResource(R.string.s_defaults), {
                    upd { AppSettings(mode = it.mode, theme = it.theme, language = it.language) }
                }, Modifier.weight(1f), Ic.Refresh)
                SecondaryButton(stringResource(R.string.s_reset_all), { resetDialog = true }, Modifier.weight(1f), Ic.Close)
            }
            Text(
                stringResource(R.string.about_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 12.dp),
            )
        }
    }

    if (resetDialog) {
        AlertDialog(
            onDismissRequest = { resetDialog = false },
            title = { Text(stringResource(R.string.s_reset_all)) },
            text = { Text(stringResource(R.string.s_reset_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    resetDialog = false
                    TrackingService.stop(act)
                    ProfileStore.clearAll(act)
                    onBack()
                }) { Text(stringResource(R.string.s_reset_yes), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { resetDialog = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
