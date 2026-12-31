package com.elad.faceblur.ui

import android.content.Context
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.filled.Check
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.i18n.t
import com.elad.faceblur.prefs.AppPrefs
import com.elad.faceblur.prefs.ThemeMode
import com.elad.faceblur.ui.egg.LocalEggTap

/** What the settings page shows. */
internal data class SettingsState(
    val lang: Lang,
    val theme: ThemeMode,
    val remembered: String,
    val version: String,
)

/** What the settings page can ask for. */
internal class SettingsActions(
    val onLang: (Lang) -> Unit = {},
    val onTheme: (ThemeMode) -> Unit = {},
    val onModels: () -> Unit = {},
    val onRemembered: () -> Unit = {},
    val onTemplates: () -> Unit = {},
    val onPrivacy: () -> Unit = {},
    val onLicences: () -> Unit = {},
    val onVersionTap: () -> Unit = {},
    val onVersionHold: () -> Unit = {},
)

/** The settings over the app: the page, "Models" as its one sub-page, and the sheets its rows open. Back closes one level. */
@Composable
internal fun SettingsRoute(prefs: AppPrefs, onClose: () -> Unit, onTemplates: () -> Unit) {
    val context = LocalContext.current
    var models by rememberSaveable { mutableStateOf(false) }
    var remembered by rememberSaveable { mutableStateOf(false) }
    var licences by rememberSaveable { mutableStateOf(false) }
    var speedTest by remember { mutableStateOf(false) }
    val eggTap = LocalEggTap.current
    val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "" }
    val wide = isWide()
    BackHandler { if (models) models = false else onClose() }
    if (models) {
        SettingsFrame(t("מודלים"), wide, onBack = { models = false }) { ModelsSettingsContent() }
    } else {
        SettingsFrame(t("הגדרות"), wide, onBack = onClose) {
            SettingsBody(
                SettingsState(prefs.lang, prefs.themeMode, rememberedChoicesSummary(prefs), version),
                SettingsActions(
                    onLang = prefs::updateLang,
                    onTheme = prefs::updateThemeMode,
                    onModels = { models = true },
                    onRemembered = { remembered = true },
                    onTemplates = onTemplates,
                    onPrivacy = { openPrivacyPolicy(context, prefs.lang) },
                    onLicences = { licences = true },
                    // Five taps open the hidden game; the developers' speed test is a long press.
                    onVersionTap = eggTap,
                    onVersionHold = { speedTest = true },
                ),
            )
        }
    }
    if (remembered) RememberedChoicesSheet(prefs, onDismiss = { remembered = false })
    if (licences) OpenSourceLicencesSheet { licences = false }
    if (speedTest) SpeedTestSheet { speedTest = false }
}

/**
 * The privacy policy's public page (web/public/privacy). The beta (app id ending in .labs) opens the beta site's: the release site
 * gets the page only with the next release. English jumps to the page's English part.
 */
internal fun privacyUrl(packageName: String, lang: Lang): String {
    val site = "https://eladkaufman.com/face-blur/" + if (packageName.endsWith(".labs")) "beta/" else ""
    return site + "privacy/" + lang.privacyAnchor
}

/** Opens the privacy policy in the browser; with no browser to open it, says the address instead. */
internal fun openPrivacyPolicy(context: Context, lang: Lang) {
    val url = privacyUrl(context.packageName, lang)
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        .onFailure { Toast.makeText(context, t("לא נמצא דפדפן. הכתובת: %s").format(url), Toast.LENGTH_LONG).show() }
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
                        verticalArrangement = Arrangement.spacedBy(Space.S),
                        content = content,
                    )
                }
            }
        }
    }
}

/** General, Data and privacy, Templates, About ONIT: each a card. */
@Composable
internal fun SettingsBody(state: SettingsState, actions: SettingsActions) {
    CardSection(t("כללי")) {
        Block(t("שפה")) { Segments(Lang.entries.map { it to it.ownName }, state.lang) { actions.onLang(it) } }
        OptionDivider()
        Block(t("מצב תצוגה")) {
            Segments(
                listOf(ThemeMode.DARK to t("כהה"), ThemeMode.LIGHT to t("בהיר"), ThemeMode.SYSTEM to t("לפי המכשיר")),
                state.theme,
            ) { actions.onTheme(it) }
        }
    }
    CardSection(t("נתונים ופרטיות")) {
        SettingsRow(AppIcons.CloudDownload, t("מודלים"), t("מה במכשיר, הורדה ומחיקה, והורדות בסלולרי"), Tags.MODELS_SETTINGS, actions.onModels)
        OptionDivider()
        SettingsRow(Icons.Filled.Check, t("בחירות שנשמרו"), state.remembered, Tags.REMEMBERED_ROW, actions.onRemembered)
        OptionDivider()
        SettingsRow(AppIcons.ShieldLine, t("מדיניות פרטיות"), t("מה נשמר במכשיר ומה נשלח ברשת. נפתח בדפדפן"), Tags.PRIVACY_ROW, actions.onPrivacy)
    }
    CardSection(null) {
        SettingsRow(AppIcons.Template, t("תבניות"), t("עיצוב, יעד ועיבוד לסרטונים: שינוי שם, שכפול, עריכה ומחיקה"), Tags.SETTINGS_TEMPLATES, actions.onTemplates)
    }
    CardSection(t("אודות ONIT")) {
        SettingsRow(AppIcons.Article, t("רישיונות קוד פתוח"), t("המודלים, הספריות והגופנים ש-ONIT בנוי מהם"), Tags.LICENCES_SETTINGS, actions.onLicences)
        OptionDivider()
        VersionRow(state.version, actions)
    }
    PrivacyNote()
}

/** The version: one row. Five taps open the hidden game, a long press the developers' speed test. */
@Composable
private fun VersionRow(version: String, actions: SettingsActions) {
    val colors = MaterialTheme.colorScheme
    // Gestures only, no click action: a screen reader reads it as the version, not as a button.
    val latest by rememberUpdatedState(actions)
    val gestures = Modifier.pointerInput(Unit) { detectTapGestures(onTap = { latest.onVersionTap() }, onLongPress = { latest.onVersionHold() }) }
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.surfaceContainerHigh)
            .then(gestures)
            .semantics(mergeDescendants = true) {}
            .testTag(Tags.VERSION_ROW)
            .heightIn(min = 52.dp)
            .padding(horizontal = Space.M, vertical = Space.S),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            Icon(AppIcons.Info, null, tint = colors.onSurfaceVariant, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(Space.M))
        Text(t("גרסה"), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Text(ltr(version), style = MaterialTheme.typography.labelLarge.tnum())
    }
}

/** A control's name over it, inside a card. */
@Composable
private fun Block(name: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.M, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(Space.S)) {
        Text(name, style = MaterialTheme.typography.titleSmall)
        content()
    }
}

/** A row that opens something: a grey icon, its name, a line about it, and a chevron. */
@Composable
private fun SettingsRow(icon: ImageVector, title: String, note: String, tag: String, onClick: () -> Unit) {
    ActionItem(icon, title, onClick, Modifier.testTag(tag), note = note, opens = true, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}
