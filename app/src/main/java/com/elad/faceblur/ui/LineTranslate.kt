package com.elad.faceblur.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.elad.faceblur.edit.Cue
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.edit.EditorController.LineTranslate
import com.elad.faceblur.edit.TranslationNotes
import com.elad.faceblur.i18n.t

/** Why a subtitle's translation is hidden in the video, and whether the person may approve it. */
internal enum class HiddenKind {
    /** It can be checked and shown. */
    ASK,

    /** It says a bleeped word: it can't. */
    SAYS,
    ASK_PERSIAN,
    SAYS_PERSIAN,

    /** Nothing can be approved: a bleep covers a word that isn't known. */
    UNKNOWN,
    UNKNOWN_PERSIAN,

    /** A new translation, or the check of this one, is on its way. */
    TRANSLATING,
}

internal val HiddenKind.canApprove get() = this == HiddenKind.ASK || this == HiddenKind.ASK_PERSIAN

/** For [c] as it is now (null: its translation is not hidden). */
internal fun hiddenKind(ctrl: EditorController, c: Cue): HiddenKind? {
    if (!ctrl.translationHidden(c)) return null
    return hiddenKindOf(
        ctrl.model.translationSaysBleeped(c),
        ctrl.isPersian(c),
        c.group in ctrl.autoTranslate.coming,
        ctrl.model.approvalStamp(c).isEmpty(),
    )
}

internal fun hiddenKindOf(says: Boolean, persian: Boolean, coming: Boolean = false, unknown: Boolean = false): HiddenKind = when {
    coming -> HiddenKind.TRANSLATING
    persian -> if (says) HiddenKind.SAYS_PERSIAN else if (unknown) HiddenKind.UNKNOWN_PERSIAN else HiddenKind.ASK_PERSIAN
    else -> if (says) HiddenKind.SAYS else if (unknown) HiddenKind.UNKNOWN else HiddenKind.ASK
}

internal fun hiddenText(kind: HiddenKind): String = when (kind) {
    HiddenKind.ASK -> t("התרגום לא מוצג בסרטון: אולי יש בו מילה מצופצפת, או התרגום שלה.")
    HiddenKind.SAYS -> t("התרגום לא מוצג בסרטון: מופיעה בו המילה המצופצפת. תקן אותו, או תרגם שוב.")
    HiddenKind.ASK_PERSIAN -> t("התרגום לא מוצג בסרטון: אולי יש בו מילה מצופצפת, או התרגום שלה. אין תרגום מפרסית.")
    HiddenKind.SAYS_PERSIAN -> TranslationNotes.persianHidden()
    HiddenKind.UNKNOWN -> t("התרגום לא מוצג בסרטון, ואי אפשר לאשר אותו: יש צפצוף שלא ידוע איזו מילה הוא מכסה. תרגם שוב, או בטל את הצפצוף הזה.")
    HiddenKind.UNKNOWN_PERSIAN -> t("התרגום לא מוצג בסרטון, ואי אפשר לאשר אותו: יש צפצוף שלא ידוע איזו מילה הוא מכסה. אין תרגום מפרסית, אז בטל את הצפצוף הזה.")
    HiddenKind.TRANSLATING -> t("מתרגם…")
}

/**
 * The translation field's label, with "Translate" at its end. The button's room is always kept (drawn unseen when there is nothing
 * to translate), so nothing moves under the finger while typing.
 */
@Composable
internal fun TranslationLabelRow(state: LineTranslate, onTranslate: () -> Unit, modifier: Modifier = Modifier) {
    val shown = state != LineTranslate.HIDDEN
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        Text(t("תרגום"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        val running = state == LineTranslate.RUNNING
        // (A low button, so the label row does not push the fields apart; a touch still has its 48 dp around it.)
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides ButtonHeight) { FilledTonalButton(
            onClick = onTranslate,
            enabled = state == LineTranslate.READY,
            shape = PanelCorners,
            contentPadding = PaddingValues(horizontal = Space.M, vertical = Space.XS),
            colors = ButtonDefaults.filledTonalButtonColors(containerColor = Feature.SUBTITLES.tint, contentColor = Feature.SUBTITLES.onTint),
            modifier = (if (shown) Modifier.testTag(Tags.LINE_TRANSLATE) else Modifier.alpha(0f).clearAndSetSemantics {}).heightIn(min = ButtonHeight),
        ) {
            Icon(AppIcons.Translate, null, Modifier.size(18.dp))
            Spacer(Modifier.size(Space.XS))
            Text(if (running) t("מתרגם…") else t("תרגם"))
        } }
    }
}

private val ButtonHeight = 40.dp

/**
 * The open line's "Translate", an icon beside the translation, showing that it runs. Its room is always kept (nothing there when
 * there is nothing to translate), so the text doesn't move under the finger while typing.
 */
@Composable
internal fun TranslateIconButton(state: LineTranslate, onTranslate: () -> Unit, modifier: Modifier = Modifier) {
    if (state == LineTranslate.HIDDEN) {
        Spacer(modifier.size(MinTouch))
        return
    }
    val running = state == LineTranslate.RUNNING
    val name = if (running) t("מתרגם…") else t("תרגם")
    OutlinedIconButton(
        onClick = onTranslate,
        enabled = state == LineTranslate.READY,
        shape = PanelCorners,
        modifier = modifier.testTag(Tags.LINE_TRANSLATE).size(MinTouch).padding(4.dp).semantics { contentDescription = name },
    ) {
        if (running) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Feature.SUBTITLES.tint)
        else Icon(AppIcons.Translate, null, Modifier.size(20.dp), tint = if (state == LineTranslate.READY) Feature.SUBTITLES.tint else LocalContentColor.current)
    }
}

/** Under a hidden translation: why, and where it may be, "I checked, show it". */
@Composable
internal fun HiddenTranslation(kind: HiddenKind, onApprove: () -> Unit, modifier: Modifier = Modifier, boxed: Boolean = false) {
    if (boxed) {
        // With large text, a narrow screen or a long label (Russian) the button goes under the words.
        val approve = t("בדקתי, להציג")
        val roomy = approve.length <= 18 && LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale >= 340f
        WarnBox(
            hiddenText(kind), modifier, beside = roomy,
            action = if (!kind.canApprove) null else {
                { SmallButton(approve, onApprove, Modifier.testTag(Tags.LINE_APPROVE)) }
            },
        )
        return
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.XS)) {
        Text(
            hiddenText(kind),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Space.XS),
        )
        if (kind.canApprove) {
            // (Outlined: where it stands the card has the button's own tone.)
            PanelButton(t("בדקתי, להציג"), onApprove, Modifier.testTag(Tags.LINE_APPROVE), on = true, tint = Feature.SUBTITLES.tint, onCard = true)
        }
    }
}
