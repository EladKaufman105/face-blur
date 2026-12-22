package com.elad.faceblur.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.i18n.t

/**
 * Starts the grouping of faces into people a detection left to do ([EditorController.groupPending]) once it can: its model
 * arrived, the switch was turned on, a template finished, or the redo steps ended.
 */
@Composable
internal fun GroupingWatch(ctrl: EditorController, wanted: Boolean) {
    LaunchedEffect(
        ctrl, wanted, ctrl.version, ctrl.identityReady, ctrl.findFacesProgress == null, ctrl.templateRunning,
        ctrl.trackingProgress == null, ctrl.peopleProgress == null, ctrl.groupPending,
    ) {
        if (wanted) ctrl.groupByItself()
    }
}

/** Settings, Models: faces of one person are grouped as part of face detection (on unless turned off). */
@Composable
internal fun IdentitySwitch(on: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = on, role = Role.Switch, onValueChange = onChange)
            .testTag(Tags.IDENTITY_SWITCH),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.XS)) {
            Text(t("איחוד אוטומטי של פנים של אותו אדם"), style = MaterialTheme.typography.titleSmall)
            Text(
                t("חלק מזיהוי הפנים. מודל להורדה חד-פעמית. ההשוואה נעשית על המכשיר, והפנים מטושטשות גם בלי האיחוד."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(Space.M))
        Switch(checked = on, onCheckedChange = null)
    }
}

/** In the faces list: grouping is on and its model waits for Wi-Fi. */
@Composable
internal fun GroupingWaitsForWifi(modifier: Modifier = Modifier) {
    Text(
        t("האיחוד לאנשים יופעל כשיהיה Wi-Fi"),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.testTag(Tags.GROUPING_WIFI),
    )
}

/**
 * While the faces tool is open on a video whose faces were not searched, its detector is made ahead (see
 * [EditorController.prepareDetector]); it is let go when the tool closes with no search wanted.
 */
@Composable
internal fun DetectorWatch(ctrl: EditorController) {
    val st = ctrl.session.settings
    val open = ctrl.panel == com.elad.faceblur.edit.EditorPanel.BLUR
    LaunchedEffect(ctrl, open, st.detect, st.sensitivity, ctrl.findFacesProgress == null) {
        if (open) ctrl.prepareDetector()
        else if (ctrl.findFacesProgress == null && ctrl.awaitingPack == null) ctrl.dropPreparedDetector()
    }
}
