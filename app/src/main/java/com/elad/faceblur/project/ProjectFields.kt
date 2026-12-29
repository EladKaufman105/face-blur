package com.elad.faceblur.project

import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.edit.SubLang
import com.elad.faceblur.edit.SubTiming
import com.elad.faceblur.pipeline.ExportOptions
import com.elad.faceblur.subs.SubtitleStyle
import org.json.JSONObject

/**
 * What the editor changes, for project.json: the subtitle look [style], how subtitles are cut,
 * the sound, frame, background, steadying, the safe zone's view aid and the blur's settings. [export] is kept too when
 * the project was made from a template (so reopening it exports the same way).
 */
fun EditorController.projectFields(style: SubtitleStyle, export: ExportOptions? = null): JSONObject = JSONObject()
    .put("style", style.toJson())
    .put("split", JSONObject().put("words", split.words).put("chars", split.chars))
    .put("timing", JSONObject().put("shiftMs", subTiming.shiftMs).put("noGaps", subTiming.noGaps))
    .put("audio", audio.toJson())
    .put("frame", frame)
    // The blurs grouping into people already looked at (never grouped by itself again).
    .also { o -> if (model.compared.isNotEmpty()) o.put("grouped", org.json.JSONArray(model.compared.sorted())) }
    // Face detection asked for and not finished: every save says so until one finishes (see [detectMarked]).
    .put("faceBlurPending", session.faceBlurPending)
    // The notices to check the faces that were closed (always written: a new detection takes them back).
    .put("checkDone", session.checkDone)
    .put("okDone", session.okDone)
    .put("seenHoles", org.json.JSONArray(session.seenHoles.map { org.json.JSONArray(it) }))
    .put("lighterNoteClosed", session.lighterNoteClosed)
    // Faces never looked for (or the first detection was undone): the project never reads as searched.
    .put("subtitlesOnly", session.subtitlesOnly)
    .put("background", background.toJson())
    .put("stabilize", stabilizeLevel)
    .put("settings", session.settings.let { st -> JSONObject().put("mode", st.mode.name).put("strength", st.strength.toDouble()).put("padding", st.padding.toDouble()).put("sensitive", st.sensitive).put("fast", st.fast).put("sensitivity", st.sensitivity.toDouble()).also { j -> if (st.selfie) j.put("selfie", true) } })
    .also { o -> if (export != null) o.put("export", export.toJson()) }
    // The safe zone's view aid stays as it was left, per project: on or off, and the platform (never in the export).
    .put("safeZone", JSONObject().put("on", safeZoneOn).put("platform", safePlatform.name).put("mirrored", safeMirrored))
    // What the subtitles are translated into (kept so "complete translation" after reopening keeps the language).
    // (Saving keeps the fields it isn't given: a choice that was taken back is written as "".)
    .put("translateTo", translateTo.orEmpty())
    // Which subtitles this video shows, when it has a choice of its own, and whether the person picked it.
    .put("subsShow", subsShow?.name.orEmpty())
    .put("subsPicked", subsPicked)
    // The decoded sound's name (a file in the cache with the original voice): kept so deleting the project deletes it, whether or not the video can still be opened.
    .also { o -> soundKey?.let { o.put("soundKey", it) } }

/** The subtitles' shift and "no gaps", as [projectFields] wrote them (older projects have neither). */
fun subTimingOf(j: JSONObject): SubTiming = j.optJSONObject("timing").let { o ->
    SubTiming(SubTiming.snapShift((o?.optInt("shiftMs") ?: 0).toFloat()), o?.optBoolean("noGaps") == true)
}

/** The video's own subtitle choice, as [projectFields] wrote it (null: none). */
fun subsShowOf(j: JSONObject): SubLang? = SubLang.entries.firstOrNull { it.name == j.optString("subsShow") }

/** The holes seen, as [projectFields] wrote them. */
fun seenHolesOf(j: JSONObject): List<List<Int>> = j.optJSONArray("seenHoles")?.let { a ->
    (0 until a.length()).mapNotNull { i -> a.optJSONArray(i)?.let { g -> List(g.length()) { g.getInt(it) } } }
}.orEmpty()
