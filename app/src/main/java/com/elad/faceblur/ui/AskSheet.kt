package com.elad.faceblur.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.elad.faceblur.i18n.t

/*
 * The app's questions and messages (the web's ui/AskSheet.tsx), and the head of its sheets: a sheet from the bottom with a
 * title, text and real buttons (centred on a tablet). Every sheet has a way out that can be seen.
 */

/** One answer of an [AskSheet]. */
internal class Answer(val text: String, val tag: String? = null, val enabled: Boolean = true, val onClick: () -> Unit)

/**
 * A question: the title at the start, [text] and [content], then [leave] (quiet: changes nothing) beside [go]. [danger]: [go] takes
 * something away and is filled red. [discard]: a third answer that throws changes away. With no [go] it is a message and [leave]
 * closes it. Back, a tap outside and a swipe down are [onDismiss]; it has to close the sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AskSheet(
    title: String?,
    onDismiss: () -> Unit,
    leave: Answer,
    go: Answer? = null,
    danger: Boolean = false,
    discard: Answer? = null,
    text: String? = null,
    modifier: Modifier = Modifier,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val body: @Composable ColumnScope.() -> Unit = { AskBody(title, onDismiss, leave, go, danger, discard, text, modifier, content) }
    if (isWide()) {
        Dialog(onDismissRequest = onDismiss) {
            Surface(Modifier.widthIn(max = 480.dp), shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.padding(top = Space.XL)) { body() }
            }
        }
    } else {
        ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.navigationBarsPadding().imePadding()) { body() }
        }
    }
}

/** What is in an [AskSheet]. The text scrolls when it is long; the answers stay in view. */
@Composable
internal fun ColumnScope.AskBody(
    title: String?,
    onDismiss: () -> Unit,
    leave: Answer,
    go: Answer? = null,
    danger: Boolean = false,
    discard: Answer? = null,
    text: String? = null,
    modifier: Modifier = Modifier,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    // One answer to one tap: a second one before the sheet is gone does nothing. (Answerable again after two frames, for a
    // question that is asked again in the same place.)
    var answered by remember { mutableStateOf(false) }
    LaunchedEffect(answered) {
        if (answered) {
            withFrameNanos {}
            withFrameNanos {}
            answered = false
        }
    }
    fun once(a: Answer): () -> Unit = {
        if (!answered) {
            answered = true
            a.onClick()
        }
    }
    Column(
        modifier.fillMaxWidth().testTag(Tags.ASK_SHEET).semantics { if (title != null) paneTitle = title }
            .padding(start = Space.L, end = Space.L, bottom = Space.L),
        verticalArrangement = Arrangement.spacedBy(Space.L),
    ) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.S)) {
            if (title != null) Text(title, style = dirStyle(AppType.Title), modifier = Modifier.semantics { heading() })
            if (text != null) Text(text, style = dirStyle(MaterialTheme.typography.bodyMedium), color = MaterialTheme.colorScheme.onSurfaceVariant)
            content?.invoke(this)
        }
        Answers {
            AnswerButton(leave, once(leave))
            if (discard != null) AnswerButton(discard, once(discard), words = true)
            if (go != null) AnswerButton(go, once(go), filled = true, red = danger)
        }
    }
}

/** [filled]: the answer that goes on ([red]: it takes something away). Otherwise quiet; [words]: red words. */
@Composable
private fun AnswerButton(a: Answer, onClick: () -> Unit, filled: Boolean = false, red: Boolean = false, words: Boolean = false) {
    val tag = if (a.tag != null) Modifier.testTag(a.tag) else Modifier
    if (!filled) {
        PanelButton(a.text, onClick, tag, enabled = a.enabled, danger = words, onCard = true)
        return
    }
    val colors = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        enabled = a.enabled,
        shape = PanelCorners,
        colors = if (red) ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError) else ButtonDefaults.buttonColors(),
        modifier = tag.heightIn(min = MinTouch),
    ) { Text(a.text, style = dirStyle(MaterialTheme.typography.titleSmall), textAlign = TextAlign.Center) }
}

/**
 * The answers side by side, the leaving one at the start. Where a name does not fit its share they are stacked, the leaving one
 * at the bottom, where a thumb lands first.
 */
@Composable
private fun Answers(content: @Composable () -> Unit) {
    Layout(content, Modifier.fillMaxWidth()) { measurables, constraints ->
        val gap = Space.S.roundToPx()
        val n = measurables.size
        val width = constraints.maxWidth
        val share = (width - gap * (n - 1)) / n
        if (measurables.all { it.maxIntrinsicWidth(Constraints.Infinity) <= share }) {
            val height = measurables.maxOf { it.maxIntrinsicHeight(share) }
            val placed = measurables.map { it.measure(Constraints.fixed(share, height)) }
            layout(width, height) { placed.forEachIndexed { i, p -> p.placeRelative(i * (share + gap), 0) } }
        } else {
            val placed = measurables.asReversed().map { it.measure(Constraints(minWidth = width, maxWidth = width)) }
            layout(width, placed.sumOf { it.height } + gap * (n - 1)) {
                var y = 0
                for (p in placed) {
                    p.placeRelative(0, y)
                    y += p.height + gap
                }
            }
        }
    }
}

/** A sheet's title at the start and its way out (an X) at the end; [onBack]: an arrow before the title. */
@Composable
internal fun SheetHeader(title: String, onClose: () -> Unit, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().heightIn(min = MinTouch), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, t("חזרה")) }
        Text(title, style = dirStyle(AppType.Title), modifier = Modifier.weight(1f).semantics { heading() })
        IconButton(onClick = onClose, modifier = Modifier.testTag(Tags.SHEET_CLOSE)) { Icon(Icons.Filled.Close, t("סגור")) }
    }
}

/** A full sheet of a menu: [SheetHeader], then cards scrolling under it, 16 dp at the sides. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MenuSheet(title: String, onClose: () -> Unit, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = Space.L, end = Space.L, bottom = Space.XL)
                .navigationBarsPadding()
                .then(modifier),
            verticalArrangement = Arrangement.spacedBy(Space.S),
        ) {
            SheetHeader(title, onClose, onBack = onBack)
            content()
        }
    }
}

/** A section of a page or sheet: its grey name (or none) over a card. */
@Composable
internal fun CardSection(title: String?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.S)) {
        if (title != null) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.sp, lineHeight = 18.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Space.XS).padding(top = Space.S).semantics { heading() },
            )
        }
        OptionCard { content() }
    }
}
