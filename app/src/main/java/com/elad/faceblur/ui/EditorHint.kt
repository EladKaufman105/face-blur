package com.elad.faceblur.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.elad.faceblur.i18n.t

/** Where the tools are, said once on a phone (a newly picked video): gone with its button or with the first group opened. */
@Composable
internal fun EditorHint(onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = RoundedCornerShape(Radius.Card),
        modifier = modifier.fillMaxWidth().padding(horizontal = Space.S, vertical = Space.XS).testTag(Tags.EDITOR_HINT),
    ) {
        Row(Modifier.padding(start = Space.M, end = Space.XS), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.S)) {
            Text(
                t("כל הכלים כאן למטה: פנים, עריכה, תמונה, כתוביות, סאונד"),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f).padding(vertical = Space.S),
            )
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = MinTouch).testTag(Tags.EDITOR_HINT_OK)) { StripAction(t("הבנתי")) }
        }
    }
}
