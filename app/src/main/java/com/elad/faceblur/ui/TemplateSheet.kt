package com.elad.faceblur.ui

import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.elad.faceblur.i18n.t
import com.elad.faceblur.models.PackId
import com.elad.faceblur.template.Template
import com.elad.faceblur.template.TemplateCategory

/** One template of the sheet's list: its name and, in a line, what it turns on. */
internal class TemplateRow(val id: String, val name: String, val summary: String, val blurs: Boolean)

/** What a template turns on, in a line (as the web's `summaryOf`). */
internal fun sheetSummary(tpl: Template): String {
    val parts = ArrayList<String>()
    if (tpl.blur?.none == true) parts += t("בלי טשטוש פנים")
    for (c in tpl.categories) {
        if (c == TemplateCategory.BLUR && tpl.blur?.none == true) continue
        parts += categoryLabel(c)
    }
    return parts.joinToString(" · ").ifEmpty { t("בלי שינוי") }
}

internal fun templateRow(tpl: Template) = TemplateRow(tpl.id, templateName(tpl), sheetSummary(tpl), tpl.blursFaces)

/**
 * The templates of the open video (the top bar's menu): choose one, apply it, or save the video's settings as a template.
 * [missing]: the models the chosen one needs that aren't on the phone (their download cards; apply waits for them).
 */
@Composable
internal fun TemplateSheetContent(
    rows: List<TemplateRow>,
    selected: String?,
    onSelect: (String?) -> Unit,
    missing: List<PackId>,
    onApply: () -> Unit,
    onSave: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // The list scrolls; what the chosen one does, the model it lacks and its button are last and stay in view under it. When those would
    // take more than [FOOTER_SHARE] of the height (a large font), nothing under the title is pinned: it all scrolls, as the export sheet.
    BoxWithConstraints(modifier.fillMaxWidth().testTag(Tags.TEMPLATE_SHEET).padding(horizontal = Space.L).padding(bottom = Space.L)) {
        val room = constraints.maxHeight
        // Measured where it is: the same pinned and in the scroll (the same width), so this does not flip back and forth.
        var footerPx by remember { mutableIntStateOf(0) }
        val scrollsAll = room != Constraints.Infinity && footerPx > room * FOOTER_SHARE
        val list: @Composable () -> Unit = {
            Text(t("תבנית מפעילה כמה הגדרות בבת אחת. אפשר לשנות כל דבר אחר כך."), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OptionCard(Modifier.selectableGroup()) {
                TemplateChoiceRow(t("בלי תבנית"), t("בלי שינוי: ההגדרות נשארות כמו שהן"), selected == null, Tags.TEMPLATE_ROW_NONE) { onSelect(null) }
                for (r in rows) {
                    OptionDivider()
                    TemplateChoiceRow(r.name, r.summary, selected == r.id, Tags.templateRow(r.id)) { onSelect(r.id) }
                }
            }
            PanelActions {
                ActionItem(Icons.Filled.Add, t("שמור את ההגדרות כתבנית"), onSave, Modifier.testTag(Tags.TEMPLATE_SAVE), opens = true)
            }
        }
        val footer: @Composable () -> Unit = {
            Column(Modifier.fillMaxWidth().onSizeChanged { footerPx = it.height }, verticalArrangement = Arrangement.spacedBy(Space.S)) {
                // A model the chosen one needs is why the button is off: its card is here, above it.
                for (id in missing) ModelCard(id)
                if (rows.any { it.id == selected && it.blurs }) {
                    Text(t("התבנית כוללת טשטוש. כשמחילים אותה, מתחיל זיהוי פנים ברקע ואפשר להמשיך לערוך."), style = MaterialTheme.typography.bodyMedium)
                }
                PanelPrimary(
                    t("החל תבנית"), { if (selected == null) onClose() else onApply() }, Modifier.testTag(Tags.TEMPLATE_APPLY), enabled = missing.isEmpty(),
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t("תבנית"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, t("סגור")) }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.S)) {
                list()
                if (scrollsAll) footer()
            }
            if (!scrollsAll) footer()
        }
    }
}

@Composable
private fun TemplateChoiceRow(name: String, summary: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = MinTouch).selectable(selected = selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = Space.M, vertical = Space.S).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.M),
    ) {
        RadioButton(selected, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = MaterialTheme.colorScheme.onSurface))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleSmall)
            Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TemplateSheet(
    rows: List<TemplateRow>,
    missingFor: (String) -> List<PackId>,
    onApply: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        TemplateSheetContent(
            rows, selected, { selected = it },
            missing = selected?.let(missingFor).orEmpty(),
            onApply = { selected?.let(onApply); onDismiss() },
            onSave = { onDismiss(); onSave() },
            onClose = onDismiss,
            modifier = Modifier.navigationBarsPadding(),
        )
    }
}
