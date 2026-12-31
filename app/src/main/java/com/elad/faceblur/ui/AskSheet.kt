package com.elad.faceblur.ui

import android.view.MotionEvent
import android.view.View
import android.view.Window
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
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.elad.faceblur.i18n.t

/*
 * The app's questions and messages (the web's ui/AskSheet.tsx), and the head of its sheets: a sheet from the bottom with a
 * title, text and real buttons (centred on a tablet). Every sheet has a way out that can be seen.
 */

/** One answer of an [AskSheet]. */
internal class Answer(val text: String, val tag: String? = null, val enabled: Boolean = true, val onClick: () -> Unit)

/**
 * For this long after a question opens a press answers nothing: nobody has read it yet, and the second tap of a double tap that
 * opened it is not an answer. By when the finger went down, however long it then stays.
 */
private const val FRESH_NANOS = 500_000_000L

/**
 * What a question's answers, its scrim and a swipe ask before they act: [open] is false for the question's first moments
 * ([FRESH_NANOS]), and for the whole of a press that started in them. Nothing looks different meanwhile.
 */
internal class Guard {
    var armed by mutableStateOf(false)

    /** The finger that is down, or was last, went down too early. */
    var early by mutableStateOf(false)
    val open get() = armed && !early
}

/** A new [Guard] for each question, armed by frames (a test's clock waits for them as it waits for any frame). */
@Composable
private fun rememberGuard(question: String?): Guard {
    val guard = remember(question) { Guard() }
    LaunchedEffect(guard) {
        val start = withFrameNanos { it }
        while (withFrameNanos { it } - start < FRESH_NANOS) Unit
        guard.armed = true
    }
    return guard
}

/**
 * Tells [guard] when each finger goes down in the window this is in: everything of a question's own window, its scrim and its drag
 * handle too. A press that started before the window was there is never delivered to it.
 */
@Composable
private fun WatchPresses(guard: Guard) {
    val view = LocalView.current
    DisposableEffect(view, guard) {
        val window = generateSequence<Any>(view) { (it as? View)?.parent }.filterIsInstance<DialogWindowProvider>().firstOrNull()?.window
        val under = window?.callback
        if (window != null && under != null) {
            window.callback = object : Window.Callback by under {
                override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) guard.early = !guard.armed
                    return under.dispatchTouchEvent(event)
                }
            }
        }
        onDispose { if (window != null && under != null) window.callback = under }
    }
}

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
    /** A card in the middle on a phone too: it has no way out that takes an animation, so Back and a tap outside act at once. */
    atOnce: Boolean = false,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val guard = rememberGuard(title)
    val body: @Composable ColumnScope.() -> Unit = { AskBody(title, onDismiss, leave, go, danger, discard, text, modifier, guard, content) }
    if (atOnce || isWide()) {
        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(dismissOnClickOutside = guard.open)) {
            Surface(Modifier.widthIn(max = 480.dp), shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.padding(top = Space.XL)) { body() }
            }
        }
    } else {
        // In the first moments a tap on the scrim and a swipe down leave the sheet where it is. (One function for the sheet's whole
        // life: a new one would be a new sheet state.)
        val now = rememberUpdatedState(guard)
        val mayHide = remember { { value: SheetValue -> value != SheetValue.Hidden || now.value.open } }
        val state = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = mayHide)
        ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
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
    guard: Guard = rememberGuard(title),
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
        if (guard.open && !answered) {
            answered = true
            a.onClick()
        }
        // One refusal per early press: a click with no finger (a screen reader's) is not held by it.
        guard.early = false
    }
    WatchPresses(guard)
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
        // Buttons of this question's own: a finger still down when another takes its place presses nothing.
        key(title) {
            Answers {
                AnswerButton(leave, once(leave))
                if (discard != null) AnswerButton(discard, once(discard), words = true)
                if (go != null) AnswerButton(go, once(go), filled = true, red = danger)
            }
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
