package com.elad.faceblur.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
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
    SwitchRow(
        t("מיזוג אוטומטי"),
        on,
        t("חלק מזיהוי הפנים. ההשוואה נעשית על המכשיר, והפנים מטושטשות גם בלי המיזוג."),
        icon = AppIcons.Person,
        iconTint = Feature.FACES.tint,
        modifier = modifier.testTag(Tags.IDENTITY_SWITCH),
        onChange = onChange,
    )
}

/** In the faces list: grouping is on and its model waits for Wi-Fi. */
@Composable
internal fun GroupingWaitsForWifi(modifier: Modifier = Modifier) {
    Text(
        t("המיזוג לאנשים יופעל כשיהיה Wi-Fi"),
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
