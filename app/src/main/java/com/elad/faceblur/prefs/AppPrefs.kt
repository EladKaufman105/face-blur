package com.elad.faceblur.prefs

import android.content.Context
import android.content.res.Resources
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.elad.faceblur.edit.SubLang
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.pipeline.ExportCodec
import com.elad.faceblur.edit.ExportAspect
import com.elad.faceblur.pipeline.Watermark
import com.elad.faceblur.pipeline.ExportOptions
import com.elad.faceblur.pipeline.ExportQuality
import com.elad.faceblur.subs.SubtitleStyle

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class Palette { ONIT, BLUE, PURPLE, GREEN, ORANGE, ROSE, DYNAMIC }

/** App-wide choices that persist between launches. */
class AppPrefs(context: Context) {
    companion object {
        private const val FILE = "faceblur"

        /**
         * What a run of the app leaves in its files (the models folder: every run since it exists; the rest: older ones). Only
         * the app's own names: libraries write there too, also before the first open.
         */
        private val LEFT_BY_A_RUN = setOf(
            "models", "projects", "fonts", "sfx", "backgrounds", "subs-jobs", "watermark.png", "last_crash.txt",
            "retinaface_mv2.onnx", "face_detection_yunet_2023mar.onnx", "human_segmentation_pphumanseg_2023mar.onnx",
        )

        /** For a service that runs with no screen (the process was restarted): the saved language, when there is one. Decides nothing. */
        fun applySavedLang(context: Context) {
            val saved = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString("lang", null)
            Lang.entries.firstOrNull { it.name == saved }?.let { I18n.lang = it }
        }
    }

    private val sp = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var lang by mutableStateOf(initialLang(context))
        private set
    var themeMode by mutableStateOf(enumOr(sp.getString("theme_mode", null), ThemeMode.DARK))
        private set
    /** The app has ONIT's own colors only: a palette an earlier version stored (dynamic too) is ignored. */
    val palette: Palette = Palette.ONIT
    /** The home screen's projects one a row instead of a grid. */
    var homeList by mutableStateOf(sp.getBoolean("home_list", false))
        private set
    var export by mutableStateOf(
        ExportOptions(
            shortSide = sp.getInt("export_short", 0),
            fps = sp.getInt("export_fps", 0),
            quality = enumOr(sp.getString("export_quality", null), ExportQuality.ORIGINAL),
            codec = enumOr(sp.getString("export_codec", null), ExportCodec.SAME),
            subs = enumOr(sp.getString("export_subs", null), SubLang.ORIGINAL),
            saveSrt = sp.getBoolean("export_srt", true),
            aspect = enumOr(sp.getString("export_aspect", null), ExportAspect.ORIGINAL),
            watermark = Watermark.fromJson(sp.getString("export_watermark", null)),
        ),
    )
        private set
    var subStyle by mutableStateOf(SubtitleStyle.fromJson(sp.getString("sub_style", null)))
        private set
    /** The editor's one-time hint was dismissed (or a group was opened). */
    var wasHintSeen = sp.getBoolean("hint_tools", false)
        private set

    fun hintSeen() {
        wasHintSeen = true
        sp.edit().putBoolean("hint_tools", true).apply()
    }

    /** Translate new subtitles (Hebrew <-> English) when they're created. */
    var subsTranslate by mutableStateOf(sp.getBoolean("subs_translate", false))
        private set

    /** The language last chosen to translate into (null: never chosen). */
    var translateTarget: String? by mutableStateOf(sp.getString("translate_target", null))
        private set

    fun updateTranslateTarget(v: String) {
        translateTarget = v
        sp.edit().putString("translate_target", v).apply()
    }

    /** Choices the person asked to remember in a dialog (key -> value; see [RememberedChoices]). */
    private val choiceStore = object : RememberedChoices.Store {
        override fun get(key: String): String? = sp.getString(key, null)
        override fun put(key: String, value: String?) {
            sp.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
            choicesVersion++
        }
    }
    val choices = RememberedChoices(choiceStore)

    /** Bumped when a remembered choice changes: read it in a composable so the list shows the change. */
    var choicesVersion by mutableStateOf(0)
        private set

    init {
        I18n.lang = lang
    }

    fun updateLang(v: Lang) {
        lang = v
        I18n.lang = v
        sp.edit().putString("lang", v.name).apply()
    }

    fun updateThemeMode(v: ThemeMode) {
        themeMode = v
        sp.edit().putString("theme_mode", v.name).apply()
    }

    fun updateHomeList(v: Boolean) {
        homeList = v
        sp.edit().putBoolean("home_list", v).apply()
    }

    fun updateExport(v: ExportOptions) {
        export = v
        sp.edit()
            .putInt("export_short", v.shortSide)
            .putInt("export_fps", v.fps)
            .putString("export_quality", v.quality.name)
            .putString("export_codec", v.codec.name)
            .putString("export_subs", v.subs.name)
            .putBoolean("export_srt", v.saveSrt)
            .putString("export_aspect", v.aspect.name)
            .putString("export_watermark", v.watermark.toJson())
            .apply()
    }

    fun updateSubsTranslate(v: Boolean) {
        subsTranslate = v
        sp.edit().putBoolean("subs_translate", v).apply()
    }

    fun updateSubStyle(v: SubtitleStyle) {
        subStyle = v
        sp.edit().putString("sub_style", v.toJson()).apply()
    }

    /** The safe zone's platform chosen last (a new project starts with it; a saved one keeps its own), as the web remembers it. */
    var safePlatform: String?
        get() = sp.getString("safe_platform", null)
        set(v) { sp.edit().putString("safe_platform", v).apply() }

    /** Learned time of the render pass relative to the analysis pass. */
    var renderRatio: Float
        get() = sp.getFloat("render_ratio", 0.8f)
        set(v) {
            val old = sp.getFloat("render_ratio", -1f)
            sp.edit().putFloat("render_ratio", if (old <= 0f) v else old * 0.5f + v * 0.5f).apply()
        }

    /** Learned time of the analysis pass per unit of the video's length (for a batch's time estimate). */
    var analysisRatio: Float
        get() = sp.getFloat("analysis_ratio", 1.0f)
        set(v) {
            if (v <= 0f || v > 50f) return
            val old = sp.getFloat("analysis_ratio", -1f)
            sp.edit().putFloat("analysis_ratio", if (old <= 0f) v else old * 0.5f + v * 0.5f).apply()
        }

    /**
     * The saved choice. With none (decided once, then saved): an app that was used before stays in Hebrew, which was the only
     * default; a new install takes the phone's language.
     */
    private fun initialLang(context: Context): Lang {
        sp.getString("lang", null)?.let { return enumOr(it, Lang.HE) }
        val chosen = if (usedBefore(context)) Lang.HE else I18n.forDevice(deviceLanguages())
        sp.edit().putString("lang", chosen.name).apply()
        return chosen
    }

    /**
     * A setting saved by an earlier run, or an update of an app that has run: an update or "clear data" before the first open
     * leaves no trace of a run, and then the phone's language counts.
     */
    private fun usedBefore(context: Context): Boolean = sp.all.isNotEmpty() || runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).let { it.lastUpdateTime > it.firstInstallTime } &&
            context.filesDir.list().orEmpty().any { it in LEFT_BY_A_RUN }
    }.getOrDefault(false)

    /** The phone's languages in the order set on it (not the app process's, which follows nothing of ours). */
    private fun deviceLanguages(): List<String> =
        Resources.getSystem().configuration.locales.let { l -> (0 until l.size()).map { l[it].toLanguageTag() } }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: default
}
