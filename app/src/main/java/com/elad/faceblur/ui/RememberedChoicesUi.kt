package com.elad.faceblur.ui

import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.i18n.t
import com.elad.faceblur.prefs.AppPrefs

/** Settings > Remembered choices: how many are kept, as the row's second line. */
internal fun rememberedChoicesSummary(prefs: AppPrefs): String {
    @Suppress("UNUSED_VARIABLE") val v = prefs.choicesVersion
    val n = prefs.choices.remembered().size
    return if (n > 0) t("%d בחירות שמורות").format(n) else t("שואלים בכל פעם")
}

/**
 * Every key that has a remembered value, with the value, "Clear" (back to asking each time) and "Clear all". An empty state when
 * nothing is remembered. Labels come from the registry (shared/prefs/choices.json), in the app's language.
 */
@Composable
internal fun RememberedChoicesSheet(prefs: AppPrefs, onDismiss: () -> Unit) {
    @Suppress("UNUSED_VARIABLE") val v = prefs.choicesVersion
    val lang = prefs.lang
    val list = prefs.choices.remembered()
    MenuSheet(t("בחירות שנשמרו"), onDismiss) {
        if (list.isEmpty()) {
            Column(Modifier.padding(horizontal = Space.XS), verticalArrangement = Arrangement.spacedBy(Space.XS)) {
                Text(t("אין בחירות שמורות"), style = MaterialTheme.typography.titleSmall)
                Text(
                    t("כשתסמן \"זכור את הבחירה שלי\" בחלון, הבחירה תופיע כאן, ואפשר יהיה לבחור \"שאל שוב\"."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Text(
                t("בחירות שנשמרו כדי שלא נשאל שוב. \"שאל שוב\" מחזיר את השאלה."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Space.XS),
            )
            OptionCard {
                list.forEachIndexed { i, e ->
                    if (i > 0) OptionDivider()
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = Space.M, vertical = Space.S), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(label(lang, e.key.he, e.key.en), style = MaterialTheme.typography.titleSmall)
                            Text(label(lang, e.value.he, e.value.en), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.width(Space.S))
                        SmallButton(t("שאל שוב"), { prefs.choices.clear(e.key.id) }, Modifier.testTag(Tags.REMEMBERED_CLEAR))
                    }
                }
            }
            PanelButton(t("שאל שוב על הכל"), { prefs.choices.clearAll() }, Modifier.fillMaxWidth().testTag(Tags.REMEMBERED_CLEAR_ALL), onCard = true)
        }
    }
}

/** A label of the registry, which has Hebrew and English: the other languages have it in their table, by the Hebrew. */
private fun label(lang: Lang, he: String, en: String): String = when (lang) {
    Lang.HE -> he
    Lang.EN -> en
    else -> lang.text(he).takeUnless { it == he } ?: en
}
