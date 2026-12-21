package com.elad.faceblur.ui

import com.elad.faceblur.edit.EditorPanel

/**
 * Names the tests find the main controls by (Modifier.testTag), so they keep working in either
 * language and when a label is reworded.
 */
object Tags {
    const val SETTINGS = "home.settings"
    const val PICK_VIDEO = "home.pick"
    const val BATCH = "home.batch"
    const val TEMPLATE_PICKER = "ready.template"
    const val BLUR_FACES = "ready.blur"
    const val BLUR_AND_SAVE = "ready.blurAndSave"
    const val NO_BLUR_WARNING = "noBlurWarning"
    const val SRT_IMPORT = "subs.srtImport"
    const val SRT_IMPORT_YES = "subs.srtImportYes"
    const val SRT_SAVE = "subs.srtSave"
    const val SRT_SAVE_DONE = "done.srtSave"
    const val SRT_SAVE_YES = "subs.srtSaveYes"
    const val SRT_SAVE_RESULT = "subs.srtSaveResult"
    const val FIND_FACES = "faces.find"
    const val FACE_ALL = "faces.all"
    const val FACE_NONE = "faces.none"
    const val FACE_TILE = "faces.tile"
    const val RERUN = "faces.rerun"
    const val RERUN_RUN = "faces.rerunRun"
    const val RERUN_ADD = "faces.rerunAdd"
    const val RERUN_REPLACE = "faces.rerunReplace"
    const val RERUN_REMEMBER = "faces.rerunRemember"
    const val RERUN_ASK_GO = "faces.rerunAskGo"
    const val RERUN_UNDO = "faces.rerunUndo"
    const val REMEMBERED_ROW = "settings.remembered"
    const val REMEMBERED_CLEAR = "settings.rememberedClear"
    const val REMEMBERED_CLEAR_ALL = "settings.rememberedClearAll"
    const val BLUR_SETTINGS = "ready.blurSettings"
    const val DETECT_MODE = "ready.detectMode"
    const val SENSITIVITY = "ready.sensitivity"
    const val FAST_WARNING = "fastWarning"
    const val FAST_NOTICE = "editor.fastNotice"
    const val SELFIE_WARNING = "selfieWarning"
    const val SELFIE_NOTICE = "editor.selfieNotice"
    const val DETECTION_NOTICES = "editor.detectionNotices"
    const val TIMELINE = "editor.timeline"
    const val EDITOR_MESSAGES = "editor.messages"
    const val BACK = "editor.back"
    const val PROPERTIES = "editor.properties"
    const val EXPORT = "editor.export"
    const val EXPORT_GO = "export.go"
    const val MASK_WARN_OK = "export.maskWarnOk"
    const val MASK_WARN_NOTE = "export.maskWarnNote"
    const val MASK_WARN_ALERT = "editor.maskWarn"
    const val SRT_LEFT_OUT_NOTE = "export.srtLeftOut"
    const val MODELS_SHEET = "models.sheet"
    const val MODELS_DOWNLOAD_ALL = "models.downloadAll"
    const val MODELS_CHOOSE = "models.choose"
    const val MODELS_LATER = "models.later"
    const val MODELS_SETTINGS = "settings.models"
    const val MODELS_SCREEN = "models.screen"
    const val SUBS_RESUME = "subs.resume"
    const val SUBS_LONG_WARN = "subs.longwarn"
    const val SUBS_LONG_WARN_CONTINUE = "subs.longwarn.continue"
    const val SUBS_LONG_WARN_CANCEL = "subs.longwarn.cancel"
    const val SUBS_RESUME_CONTINUE = "subs.resume.continue"
    const val SUBS_RESUME_RESTART = "subs.resume.restart"
    const val HEBREW_OFFER = "subs.hebrewOffer"
    const val HEBREW_OFFER_USE = "subs.hebrewOffer.use"
    const val HEBREW_OFFER_LATER = "subs.hebrewOffer.later"
    const val FASTER_OFFER = "subs.fasterOffer"
    const val FASTER_OFFER_USE = "subs.fasterOffer.use"
    const val FASTER_OFFER_LATER = "subs.fasterOffer.later"
    const val LICENCE_CONSENT = "licence.consent"
    const val LICENCE_ACCEPT = "licence.accept"
    const val LICENCE_CANCEL = "licence.cancel"
    const val LICENCE_VIEWER = "licence.viewer"
    const val LICENCES_SCREEN = "licences.screen"
    const val LICENCES_SETTINGS = "settings.licences"

    /** A feature's "download to use" card for a model pack, and its download button. */
    fun modelCard(id: com.elad.faceblur.models.PackId) = "models.card." + id.key
    fun modelDownload(id: com.elad.faceblur.models.PackId) = "models.download." + id.key
    fun modelLicence(id: com.elad.faceblur.models.PackId) = "models.licence." + id.key
    const val PLAY = "editor.play"
    const val UNDO = "editor.undo"
    const val SAFE_ZONE = "editor.safeZone"
    const val NO_TEMPLATE = "template.none"
    const val TEMPLATE_EDITOR_CLOSE = "templateEditor.close"
    const val TEMPLATE_EDITOR_SAVE = "templateEditor.save"
    const val TEMPLATE_EDITOR_NAME = "templateEditor.name"
    const val TEMPLATE_NEW = "templates.new"
    const val ADD_BLUR = "tool.addBlur"
    const val PANEL_CLOSE = "panel.close"
    const val PANEL_DONE = "panel.done"
    const val SUB_FINE = "subs.fine"
    const val FACE_LOOK = "faces.look"
    const val BLEEP_FOLD = "subs.bleep"
    const val TOP_MORE = "editor.more"
    const val TOP_GUIDES = "editor.more.guides"
    const val TOP_VIEW = "editor.more.view"
    const val TOP_TEMPLATE = "editor.more.template"
    const val TOP_SETTINGS = "editor.more.settings"
    const val SAFE_PILL = "editor.safeZone.pill"

    /** The alert strip (between the timeline and the tool sheet), one alert in it and its opened text. */
    const val ALERT_STRIP = "alert.strip"
    const val SHEET_SWITCH = "settings.sheetEditor"
    fun alert(id: String) = "alert.$id"
    fun alertBody(id: String) = "alert.$id.body"

    const val REDO = "editor.redo"
    const val ZOOM_IN = "timeline.zoomIn"
    const val ZOOM_OUT = "timeline.zoomOut"
    const val DESELECT = "context.done"
    const val SCRUBBER = "panel.scrubber"

    /** The progress screen's percentage (a tap opens the stats panel), the panel and its copy button. */
    const val PROGRESS_PERCENT = "progress.percent"
    const val STATS_PANEL = "progress.stats"
    const val STATS_COPY = "progress.statsCopy"
    const val EXPORT_STATS_PANEL = "progress.exportStats"

    /** The displayed video's rect (the player and every overlay on it live inside it). */
    const val VIDEO_FRAME = "video.frame"

    /** The full-screen preview: its button on the transport, the screen, its controls and their parts. */
    const val FULL_OPEN = "full.open"
    const val FULL_SCREEN = "full.screen"
    const val FULL_CONTROLS = "full.controls"
    const val FULL_EXIT = "full.exit"
    const val FULL_PLAY = "full.play"
    const val FULL_SEEK = "full.seek"
    const val FULL_TIME = "full.time"
    const val FULL_NOTICE = "full.notice"
    const val FULL_UNSUPPORTED = "full.unsupported"

    /** A group of tools in the editor's bar. */
    fun group(name: String) = "group." + name.lowercase()

    /** A category's include switch in the template editor. */
    fun templateCategory(c: com.elad.faceblur.template.TemplateCategory) = "templateEditor." + c.name.lowercase()

    /** A panel's tab in its group's panel. */
    fun tab(panel: EditorPanel) = "tab." + panel.name.lowercase()

    // Subtitles > Text: the lines, the open line and its words.
    const val LINE_LIST = "subs.list"
    fun line(id: Int) = "subs.line.$id"
    const val LINE_OPEN = "subs.line.open"
    const val LINE_CLOSE = "subs.line.close"
    const val LINE_TEXT = "subs.line.text"
    const val LINE_TRANSLATION = "subs.line.translation"
    const val LINE_CUT = "subs.line.cut"
    const val LINE_SPLIT = "subs.line.split"
    const val LINE_MERGE = "subs.line.merge"
    const val LINE_DELETE = "subs.line.delete"
    const val LINE_WARN = "subs.line.warn"
    const val LINE_ADD = "subs.line.add"
    fun word(k: Int) = "subs.word.$k"
    const val QUICK_BLEEP = "subs.quickBleep"
    const val ACT_CUT = "subs.word.cut"
    const val ACT_BEEP = "subs.word.beep"
    const val SRT_EDIT = "subs.srtEdit"
    const val BLEEP_MASK = "subs.bleep.mask"
    const val BLEEP_CLEAR = "subs.bleep.clear"
    fun orphan(k: Int) = "subs.bleep.orphan.$k"
    const val ORPHANS_CLEAR = "subs.bleep.orphans.clear"
    const val CUT_OPEN_LIST = "cut.openList"
    const val EXPORT_BLEEPS = "export.bleeps"
    fun speechModel(name: String) = "speech.model.$name"
    fun speechTier(name: String) = "speech.tier.$name"
    fun speakerCount(n: Int?) = "speakers.count.${n ?: "auto"}"
}
