package com.elad.faceblur.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.i18n.t
import com.elad.faceblur.prefs.AppPrefs
import com.elad.faceblur.prefs.ThemeMode

/** What the settings page shows. */
internal data class SettingsState(
    val lang: Lang,
    val theme: ThemeMode,
    /** The new phone editor's switch; null: no switch (a tablet never has that editor). */
    val sheetEditor: Boolean?,
    val remembered: String,
    val version: String,
)

/** What the settings page can ask for. */
internal class SettingsActions(
    val onLang: (Lang) -> Unit = {},
    val onTheme: (ThemeMode) -> Unit = {},
    val onSheetEditor: (Boolean) -> Unit = {},
    val onModels: () -> Unit = {},
    val onRemembered: () -> Unit = {},
    val onTemplates: () -> Unit = {},
    val onLicences: () -> Unit = {},
    val onVersionTap: () -> Unit = {},
)

/** The settings over the app: the page, "Models" as its one sub-page, and the sheets its rows open. Back closes one level. */
@Composable
internal fun SettingsRoute(prefs: AppPrefs, onClose: () -> Unit, onTemplates: () -> Unit) {
    val context = LocalContext.current
    var models by rememberSaveable { mutableStateOf(false) }
    var remembered by rememberSaveable { mutableStateOf(false) }
    var licences by rememberSaveable { mutableStateOf(false) }
    var speedTest by remember { mutableStateOf(false) }
    var taps by remember { mutableIntStateOf(0) }
    var sheetOn by remember { mutableStateOf(SheetFlag.enabled(context)) }
    val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "" }
    val wide = isWide()
    BackHandler { if (models) models = false else onClose() }
    if (models) {
        SettingsFrame(t("מודלים"), wide, onBack = { models = false }) { ModelsSettingsContent() }
    } else {
        SettingsFrame(t("הגדרות"), wide, onBack = onClose) {
            SettingsBody(
                SettingsState(prefs.lang, prefs.themeMode, if (wide) null else sheetOn, rememberedChoicesSummary(prefs), version),
                SettingsActions(
                    onLang = prefs::updateLang,
                    onTheme = prefs::updateThemeMode,
                    onSheetEditor = { sheetOn = it; SheetFlag.set(context, it) },
                    onModels = { models = true },
                    onRemembered = { remembered = true },
                    onTemplates = onTemplates,
                    onLicences = { licences = true },
                    // The speed test is for developers: seven taps on the version.
                    onVersionTap = { if (++taps >= 7) { taps = 0; speedTest = true } },
                ),
            )
        }
    }
    if (remembered) RememberedChoicesSheet(prefs, onDismiss = { remembered = false })
    if (licences) OpenSourceLicencesSheet { licences = false }
    if (speedTest) SpeedTestSheet { speedTest = false }
}

/** A full page on a phone, a panel in the middle of a tablet: a bar with back and the title, then [content] scrolling. */
@Composable
internal fun SettingsFrame(title: String, wide: Boolean, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    // A Surface takes every tap: nothing under the page is reached through it.
    Surface(Modifier.fillMaxSize().semantics { paneTitle = title }, color = MaterialTheme.colorScheme.background) {
        Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(if (wide) Space.XL else 0.dp), Alignment.TopCenter) {
            val panel = if (wide) {
                Modifier
                    .widthIn(max = 640.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.shapes.extraLarge)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.extraLarge)
            } else {
                Modifier.fillMaxSize()
            }
            Column(panel.testTag(Tags.SETTINGS_PAGE)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = Space.S), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack, modifier = Modifier.size(MinTouch).testTag(Tags.SETTINGS_BACK)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, t("חזרה"))
                    }
                    Spacer(Modifier.width(Space.S))
                    Text(title, style = AppType.Title, modifier = Modifier.semantics { heading() })
                }
                // Each page scrolls from its own top.
                androidx.compose.runtime.key(title) {
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = Space.L, end = Space.L, top = Space.S, bottom = Space.XL),
                        verticalArrangement = Arrangement.spacedBy(Space.XL),
                        content = content,
                    )
                }
            }
        }
    }
}

/** General, Editor, Data and privacy, Templates, About ONIT. */
@Composable
internal fun SettingsBody(state: SettingsState, actions: SettingsActions) {
    Section(t("כללי")) {
        Caption(t("שפה"))
        Segments(listOf(Lang.HE to "עברית", Lang.EN to "English"), state.lang) { actions.onLang(it) }
        Caption(t("מצב תצוגה"))
        Segments(
            listOf(ThemeMode.DARK to t("כהה"), ThemeMode.LIGHT to t("בהיר"), ThemeMode.SYSTEM to t("לפי המכשיר")),
            state.theme,
        ) { actions.onTheme(it) }
    }
    if (state.sheetEditor != null) {
        Section(t("עורך")) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .toggleable(state.sheetEditor, role = Role.Switch, onValueChange = actions.onSheetEditor)
                    .testTag(Tags.SHEET_SWITCH),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.M),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(t("עורך חדש בטלפון"), style = MaterialTheme.typography.bodyLarge)
                    Note(t("לוח כלים שמשנה את גודלו, ועל המסך תמיד הסרטון וציר הזמן. כבו כדי לחזור לעורך הקודם. נכנס לתוקף כשפותחים סרטון."))
                }
                Switch(checked = state.sheetEditor, onCheckedChange = null)
            }
        }
    }
    Section(t("נתונים ופרטיות")) {
        Column {
            SettingsRow(t("מודלים"), t("מה במכשיר, הורדה ומחיקה, והורדות בסלולרי"), Tags.MODELS_SETTINGS, actions.onModels)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SettingsRow(t("בחירות שנשמרו"), state.remembered, Tags.REMEMBERED_ROW, actions.onRemembered)
        }
    }
    Section(t("תבניות")) {
        SettingsRow(null, t("מראה, יעד ועיבוד לסרטונים: שינוי שם, שכפול, עריכה ומחיקה"), Tags.SETTINGS_TEMPLATES, actions.onTemplates)
    }
    Section(t("אודות ONIT")) {
        Note(t("אפשר גם לשתף סרטון מהגלריה ישירות לאפליקציה"))
        Column {
            SettingsRow(t("רישיונות קוד פתוח"), t("המודלים, הספריות והגופנים ש-ONIT בנוי מהם"), Tags.LICENCES_SETTINGS, actions.onLicences)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(Modifier.fillMaxWidth().heightIn(min = MinTouch).clickable(onClick = actions.onVersionTap), Alignment.CenterStart) {
                Note(ltr("ONIT " + state.version))
            }
        }
    }
    PrivacyNote()
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
        Text(title, style = AppType.Heading, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
        content()
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = AppType.Body, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A row that opens something: its title (or none), a line about it, and a chevron. */
@Composable
private fun SettingsRow(title: String?, note: String, tag: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClick = onClick).padding(vertical = Space.S).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.M),
    ) {
        Column(Modifier.weight(1f)) {
            if (title != null) Text(title, style = MaterialTheme.typography.bodyLarge)
            Note(note)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
