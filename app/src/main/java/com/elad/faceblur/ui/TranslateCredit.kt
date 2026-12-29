package com.elad.faceblur.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.elad.faceblur.i18n.t

/**
 * Google's disclaimer, word for word (the attribution rules of Cloud Translation, which ML Kit's translation terms require:
 * https://docs.cloud.google.com/translate/attribution). A legal text: English whatever the app's language.
 */
internal const val GOOGLE_TRANSLATE_DISCLAIMER =
    "THIS SERVICE MAY CONTAIN TRANSLATIONS POWERED BY GOOGLE. GOOGLE DISCLAIMS ALL WARRANTIES RELATED TO THE TRANSLATIONS, " +
        "EXPRESS OR IMPLIED, INCLUDING ANY WARRANTIES OF ACCURACY, RELIABILITY, AND ANY IMPLIED WARRANTIES OF MERCHANTABILITY, " +
        "FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT."

/**
 * The credit Google asks for beside machine translations: once per panel or dialog that shows them, not per line. A tap says more.
 * On screen only: it is never drawn into the video or written into a subtitle file.
 */
@Composable
internal fun TranslateCredit(modifier: Modifier = Modifier) {
    var about by remember { mutableStateOf(false) }
    Row(
        modifier.testTag(Tags.TRANSLATE_CREDIT)
            .clickable(role = Role.Button, onClickLabel = t("על התרגום")) { about = true }
            .heightIn(min = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.XS),
    ) {
        Text(
            t("תרגום אוטומטי של Google Translate"),
            style = AppType.Caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f, fill = false),
        )
        Icon(Icons.Filled.Info, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (about) {
        AlertDialog(
            onDismissRequest = { about = false },
            title = { Text(t("על התרגום")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.M)) {
                    Text(t("התרגום אוטומטי, של Google Translate, ונעשה במכשיר. הוא עלול לטעות, ו-Google לא אחראית לדיוק שלו."))
                    Text(t("הנוסח המשפטי של Google, באנגלית:"), style = MaterialTheme.typography.bodySmall)
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Text(GOOGLE_TRANSLATE_DISCLAIMER, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { about = false }) { Text(t("סגור")) } },
        )
    }
}
