package com.begenc.phonecontrol.data

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.LocaleList
import androidx.annotation.StringRes
import com.begenc.phonecontrol.R
import com.begenc.phonecontrol.core.EyeProfile
import com.begenc.phonecontrol.core.GazeCalibration
import com.begenc.phonecontrol.core.HandProfile
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.util.Locale

enum class ControlMode { EYE, HAND }
enum class ThemeMode(@StringRes val label: Int) { SYSTEM(R.string.theme_system), LIGHT(R.string.theme_light), DARK(R.string.theme_dark) }

enum class AppLanguage(val tag: String, val nativeName: String) {
    SYSTEM("", ""), TR("tr", "Türkçe"), EN("en", "English"), RU("ru", "Русский"), TK("tk", "Türkmençe"),
}

enum class PointerSource(@StringRes val label: Int, @StringRes val hint: Int) {
    GAZE(R.string.source_gaze, R.string.source_gaze_hint),
    HEAD(R.string.source_head, R.string.source_head_hint),
}

/** Göz modunun alt modları. */
enum class EyeMode(@StringRes val label: Int, @StringRes val desc: Int) {
    POINT(R.string.em_point, R.string.em_point_desc),
    JOYSTICK(R.string.em_joy, R.string.em_joy_desc),
}

/** El modunun alt modları (çekirdekteki HandPointerMode ile aynı sırada). */
enum class HandMode(@StringRes val label: Int, @StringRes val desc: Int, val pointer: com.begenc.phonecontrol.core.HandPointerMode) {
    PALM(R.string.hm_palm, R.string.hm_palm_desc, com.begenc.phonecontrol.core.HandPointerMode.PALM),
    PALM_JOYSTICK(R.string.hm_palm_joy, R.string.hm_palm_joy_desc, com.begenc.phonecontrol.core.HandPointerMode.PALM_JOYSTICK),
    FINGER(R.string.hm_finger, R.string.hm_finger_desc, com.begenc.phonecontrol.core.HandPointerMode.FINGER),
    FINGER_GRID(R.string.hm_grid, R.string.hm_grid_desc, com.begenc.phonecontrol.core.HandPointerMode.FINGER_GRID),
}

enum class Action(@StringRes val label: Int) {
    NONE(R.string.act_none),
    BACK(R.string.act_back),
    HOME(R.string.act_home),
    RECENTS(R.string.act_recents),
    NOTIFICATIONS(R.string.act_notifications),
    QUICK_SETTINGS(R.string.act_quick_settings),
    SCROLL_DOWN(R.string.act_scroll_down),
    SCROLL_UP(R.string.act_scroll_up),
    VOLUME_UP(R.string.act_volume_up),
    VOLUME_DOWN(R.string.act_volume_down),
    SCREENSHOT(R.string.act_screenshot),
    LOCK_SCREEN(R.string.act_lock),
    TOGGLE_PAUSE(R.string.act_pause),
}

data class AppSettings(
    val mode: ControlMode = ControlMode.EYE,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val language: AppLanguage = AppLanguage.SYSTEM,
    // Göz modu
    val eyeMode: EyeMode = EyeMode.POINT,
    val pointerSource: PointerSource = PointerSource.GAZE,
    /** Bakış modunda başla ince ayar gücü 0..1 (baş hareketini iki kez saymasın diye varsayılan kapalı) */
    val headAssist: Float = 0f,
    /** Bakış joystick hızı (mm/sn) */
    val eyeJoySpeed: Float = 30f,
    /** Bakış joystick'inde durma bölgesinin ekrana oranı */
    val eyeJoyZone: Float = 0.45f,
    /** 0 çevik .. 1 çok yumuşak */
    val eyeSmooth: Float = 0.5f,
    /** 0 hızlı tepki .. 1 çok kararlı */
    val eyeStability: Float = 0.5f,
    val headSensitivity: Float = 1f,
    val magnet: Boolean = true,
    val holdMs: Int = 650,
    val minWinkMs: Int = 160,
    val bothMinMs: Int = 450,
    val bothLongMs: Int = 1500,
    val bothShort: Action = Action.BACK,
    val bothLong: Action = Action.TOGGLE_PAUSE,
    // El modu
    val handMode: HandMode = HandMode.FINGER,
    /** El joystick / ızgara hızı (mm/sn) */
    val handJoySpeed: Float = 40f,
    /** Kamera görüntüsünü ayna gibi çevir (elini sağa götürünce imleç sağa gitsin) */
    val handMirror: Boolean = true,
    /** Ekran köşesinde izlenen noktayı ve bölgeleri gösteren küçük gösterge */
    val showHud: Boolean = true,
    val clickWithMiddle: Boolean = true,
    val handSensitivity: Float = 1f,
    /** Mutlak el modlarında, elin kadrajda kalacağı güvenli bölgenin ne kadarı kullanılsın (0.5..1) */
    val handArea: Float = 0.85f,
    val handSmooth: Float = 0.5f,
    val pinchHoldMs: Int = 450,
    val fistAction: Action = Action.BACK,
    val victoryAction: Action = Action.HOME,
    val handVolume: Boolean = true,
    // Ortak
    val faceLock: Boolean = true,
    val faceThreshold: Float = 0.5f,
    val haptics: Boolean = true,
    val sounds: Boolean = true,
)

object SettingsStore {
    private const val PREFS = "settings"

    fun prefs(ctx: Context): SharedPreferences = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private inline fun <reified E : Enum<E>> SharedPreferences.enum(key: String, def: E): E =
        runCatching { enumValueOf<E>(getString(key, def.name)!!) }.getOrDefault(def)

    fun load(ctx: Context): AppSettings {
        val p = prefs(ctx); val d = AppSettings()
        return AppSettings(
            mode = p.enum("mode", d.mode),
            theme = p.enum("theme", d.theme),
            language = p.enum("language", d.language),
            eyeMode = p.enum("eyeMode", d.eyeMode),
            pointerSource = p.enum("pointerSource", d.pointerSource),
            headAssist = p.getFloat("headAssist2", d.headAssist),
            eyeJoySpeed = p.getFloat("eyeJoySpeed", d.eyeJoySpeed),
            eyeJoyZone = p.getFloat("eyeJoyZone", d.eyeJoyZone),
            eyeSmooth = p.getFloat("eyeSmooth", d.eyeSmooth),
            eyeStability = p.getFloat("eyeStability", d.eyeStability),
            headSensitivity = p.getFloat("headSensitivity", d.headSensitivity),
            magnet = p.getBoolean("magnet", d.magnet),
            holdMs = p.getInt("holdMs", d.holdMs),
            minWinkMs = p.getInt("minWinkMs", d.minWinkMs),
            bothMinMs = p.getInt("bothMinMs", d.bothMinMs),
            bothLongMs = p.getInt("bothLongMs", d.bothLongMs),
            bothShort = p.enum("bothShort", d.bothShort),
            bothLong = p.enum("bothLong", d.bothLong),
            handMode = p.enum("handMode", d.handMode),
            handJoySpeed = p.getFloat("handJoySpeed", d.handJoySpeed),
            handMirror = p.getBoolean("handMirror", d.handMirror),
            showHud = p.getBoolean("showHud", d.showHud),
            clickWithMiddle = p.getBoolean("clickWithMiddle", d.clickWithMiddle),
            handSensitivity = p.getFloat("handSensitivity", d.handSensitivity),
            handArea = p.getFloat("handArea2", d.handArea),
            handSmooth = p.getFloat("handSmooth", d.handSmooth),
            pinchHoldMs = p.getInt("pinchHoldMs", d.pinchHoldMs),
            fistAction = p.enum("fistAction", d.fistAction),
            victoryAction = p.enum("victoryAction", d.victoryAction),
            handVolume = p.getBoolean("handVolume", d.handVolume),
            faceLock = p.getBoolean("faceLock", d.faceLock),
            faceThreshold = p.getFloat("faceThreshold", d.faceThreshold),
            haptics = p.getBoolean("haptics", d.haptics),
            sounds = p.getBoolean("sounds", d.sounds),
        )
    }

    fun save(ctx: Context, s: AppSettings) {
        prefs(ctx).edit()
            .putString("mode", s.mode.name)
            .putString("theme", s.theme.name)
            .putString("language", s.language.name)
            .putString("eyeMode", s.eyeMode.name)
            .putString("pointerSource", s.pointerSource.name)
            .putFloat("headAssist2", s.headAssist)
            .putFloat("eyeJoySpeed", s.eyeJoySpeed)
            .putFloat("eyeJoyZone", s.eyeJoyZone)
            .putFloat("eyeSmooth", s.eyeSmooth)
            .putFloat("eyeStability", s.eyeStability)
            .putFloat("headSensitivity", s.headSensitivity)
            .putBoolean("magnet", s.magnet)
            .putInt("holdMs", s.holdMs)
            .putInt("minWinkMs", s.minWinkMs)
            .putInt("bothMinMs", s.bothMinMs)
            .putInt("bothLongMs", s.bothLongMs)
            .putString("bothShort", s.bothShort.name)
            .putString("bothLong", s.bothLong.name)
            .putString("handMode", s.handMode.name)
            .putFloat("handJoySpeed", s.handJoySpeed)
            .putBoolean("handMirror", s.handMirror)
            .putBoolean("showHud", s.showHud)
            .putBoolean("clickWithMiddle", s.clickWithMiddle)
            .putFloat("handSensitivity", s.handSensitivity)
            .putFloat("handArea2", s.handArea)
            .putFloat("handSmooth", s.handSmooth)
            .putInt("pinchHoldMs", s.pinchHoldMs)
            .putString("fistAction", s.fistAction.name)
            .putString("victoryAction", s.victoryAction.name)
            .putBoolean("handVolume", s.handVolume)
            .putBoolean("faceLock", s.faceLock)
            .putFloat("faceThreshold", s.faceThreshold)
            .putBoolean("haptics", s.haptics)
            .putBoolean("sounds", s.sounds)
            .apply()
    }

    fun update(ctx: Context, f: (AppSettings) -> AppSettings) = save(ctx, f(load(ctx)))

    fun flow(ctx: Context): Flow<AppSettings> = callbackFlow {
        val p = prefs(ctx)
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(load(ctx)) }
        p.registerOnSharedPreferenceChangeListener(l)
        trySend(load(ctx))
        awaitClose { p.unregisterOnSharedPreferenceChangeListener(l) }
    }
}

/** Kayıtlı yüz, göz profili, kalibrasyonlar (yalnızca cihazda saklanır). */
object ProfileStore {
    private const val PREFS = "profile"
    fun prefs(ctx: Context): SharedPreferences = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun saveFace(ctx: Context, embeddings: List<FloatArray>) =
        prefs(ctx).edit().putString("face", embeddings.joinToString(";") { e -> e.joinToString(",") }).apply()

    fun loadFace(ctx: Context): List<FloatArray>? = try {
        prefs(ctx).getString("face", null)?.takeIf { it.isNotEmpty() }?.split(";")?.map { row -> row.split(",").map { it.toFloat() }.toFloatArray() }
    } catch (_: Exception) { null }

    fun saveEye(ctx: Context, e: EyeProfile) = prefs(ctx).edit().putString("eye2", e.encode()).apply()
    fun loadEye(ctx: Context): EyeProfile? = EyeProfile.decode(prefs(ctx).getString("eye2", null))

    fun saveGaze(ctx: Context, g: GazeCalibration) = prefs(ctx).edit().putString("gaze2", g.encode()).apply()
    fun loadGaze(ctx: Context): GazeCalibration? = GazeCalibration.decode(prefs(ctx).getString("gaze2", null))

    fun saveHand(ctx: Context, h: HandProfile) = prefs(ctx).edit().putString("hand", h.encode()).apply()
    fun loadHand(ctx: Context): HandProfile? = HandProfile.decode(prefs(ctx).getString("hand", null))

    fun clearAll(ctx: Context) = prefs(ctx).edit().clear().apply()

    fun flow(ctx: Context): Flow<Int> = callbackFlow {
        var v = 0
        val p = prefs(ctx)
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(++v) }
        p.registerOnSharedPreferenceChangeListener(l)
        trySend(v)
        awaitClose { p.unregisterOnSharedPreferenceChangeListener(l) }
    }
}

/** Uygulama içi dil seçimi: Activity ve servislerin bağlamını seçilen dile sarar. */
object LocaleHelper {
    fun wrap(base: Context): Context {
        val lang = runCatching {
            AppLanguage.valueOf(base.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("language", "SYSTEM")!!)
        }.getOrDefault(AppLanguage.SYSTEM)
        if (lang == AppLanguage.SYSTEM) return base
        val locale = Locale.forLanguageTag(lang.tag)
        Locale.setDefault(locale)
        val cfg = Configuration(base.resources.configuration)
        cfg.setLocales(LocaleList(locale))
        return ContextWrapper(base.createConfigurationContext(cfg))
    }
}
