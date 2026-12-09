package com.begenc.phonecontrol.data

import android.content.Context
import android.content.SharedPreferences
import com.begenc.phonecontrol.core.EyeProfile
import com.begenc.phonecontrol.core.GazeModel

enum class BlinkAction(val label: String) {
    NONE("Hiçbir şey"),
    BACK("Geri"),
    HOME("Ana ekran"),
    RECENTS("Son uygulamalar"),
    NOTIFICATIONS("Bildirim panelini aç"),
    QUICK_SETTINGS("Hızlı ayarlar"),
    SCROLL_DOWN("Sayfayı aşağı kaydır"),
    SCROLL_UP("Sayfayı yukarı kaydır"),
    SCREENSHOT("Ekran görüntüsü al"),
    LOCK_SCREEN("Ekranı kilitle"),
    TOGGLE_PAUSE("Kontrolü duraklat / devam"),
}

data class AppSettings(
    val bothShortAction: BlinkAction = BlinkAction.BACK,
    val bothLongAction: BlinkAction = BlinkAction.TOGGLE_PAUSE,
    /** İmleç hassasiyeti (merkezden büyütme) */
    val gain: Float = 1.0f,
    /** 0 çevik .. 1 çok yumuşak */
    val smoothing: Float = 0.55f,
    val holdMs: Int = 600,
    val minWinkMs: Int = 180,
    val bothMinMs: Int = 450,
    val bothLongMs: Int = 1500,
    val faceThreshold: Float = 0.50f,
    val faceLock: Boolean = true,
    val volumeGesture: Boolean = true,
    val haptics: Boolean = true,
)

object SettingsStore {
    const val PREFS = "settings"

    fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(ctx: Context): AppSettings {
        val p = prefs(ctx); val d = AppSettings()
        fun action(key: String, def: BlinkAction) =
            runCatching { BlinkAction.valueOf(p.getString(key, def.name)!!) }.getOrDefault(def)
        return AppSettings(
            bothShortAction = action("bothShort", d.bothShortAction),
            bothLongAction = action("bothLong", d.bothLongAction),
            gain = p.getFloat("gain", d.gain),
            smoothing = p.getFloat("smoothing", d.smoothing),
            holdMs = p.getInt("holdMs", d.holdMs),
            minWinkMs = p.getInt("minWinkMs", d.minWinkMs),
            bothMinMs = p.getInt("bothMinMs", d.bothMinMs),
            bothLongMs = p.getInt("bothLongMs", d.bothLongMs),
            faceThreshold = p.getFloat("faceThreshold", d.faceThreshold),
            faceLock = p.getBoolean("faceLock", d.faceLock),
            volumeGesture = p.getBoolean("volumeGesture", d.volumeGesture),
            haptics = p.getBoolean("haptics", d.haptics),
        )
    }

    fun save(ctx: Context, s: AppSettings) {
        prefs(ctx).edit()
            .putString("bothShort", s.bothShortAction.name)
            .putString("bothLong", s.bothLongAction.name)
            .putFloat("gain", s.gain)
            .putFloat("smoothing", s.smoothing)
            .putInt("holdMs", s.holdMs)
            .putInt("minWinkMs", s.minWinkMs)
            .putInt("bothMinMs", s.bothMinMs)
            .putInt("bothLongMs", s.bothLongMs)
            .putFloat("faceThreshold", s.faceThreshold)
            .putBoolean("faceLock", s.faceLock)
            .putBoolean("volumeGesture", s.volumeGesture)
            .putBoolean("haptics", s.haptics)
            .apply()
    }
}

/** Kayıtlı yüz, göz profili ve bakış kalibrasyonu (yalnızca cihazda saklanır). */
object ProfileStore {
    private const val PREFS = "profile"
    private fun p(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun saveFace(ctx: Context, embeddings: List<FloatArray>) {
        p(ctx).edit().putString("face", embeddings.joinToString(";") { e -> e.joinToString(",") }).apply()
    }

    fun loadFace(ctx: Context): List<FloatArray>? = try {
        p(ctx).getString("face", null)?.takeIf { it.isNotEmpty() }?.split(";")?.map { row ->
            row.split(",").map { it.toFloat() }.toFloatArray()
        }
    } catch (_: Exception) { null }

    fun saveEye(ctx: Context, e: EyeProfile) { p(ctx).edit().putString("eye", e.serialize()).apply() }
    fun loadEye(ctx: Context): EyeProfile? = EyeProfile.deserialize(p(ctx).getString("eye", null))

    fun saveGaze(ctx: Context, m: GazeModel) { p(ctx).edit().putString("gaze", m.serialize()).apply() }
    fun loadGaze(ctx: Context): GazeModel? = GazeModel.deserialize(p(ctx).getString("gaze", null))

    fun clear(ctx: Context) { p(ctx).edit().clear().apply() }
}
