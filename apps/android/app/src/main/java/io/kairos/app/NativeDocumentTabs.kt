package io.kairos.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** Document tabs only the owner sees; a share opening one of them lands on Details instead. */
internal val NATIVE_OWNER_TABS = setOf("fields", "paper", "sharing", "pages", "related")

/** The tabs on the phone row: everyone gets these four, the owner reaches the rest from "More". */
internal val NATIVE_MAIN_TABS = listOf("preview", "details", "notes", "history")

/** The owner's "More" tabs, in menu order. */
internal val NATIVE_MORE_TABS = listOf("fields", "sharing", "pages", "related", "paper")

/** Tabs a document's viewer can open: shares never see the owner-only ones. */
internal fun nativeDocumentTabs(access: String): List<String> =
    if (access == "owner") NATIVE_MAIN_TABS + NATIVE_MORE_TABS else NATIVE_MAIN_TABS

private fun tabLabel(tab: String): Int = when (tab) {
    "preview" -> R.string.preview
    "details" -> R.string.tab_details
    "notes" -> R.string.notes
    "history" -> R.string.tab_history
    "fields" -> R.string.tab_custom_fields
    "sharing" -> R.string.tab_sharing
    "pages" -> R.string.tab_pages
    "related" -> R.string.tab_related
    else -> R.string.tab_paper
}

/**
 * Four main tabs plus, for the owner, a "More" chip that opens the remaining sections. The chip shows the open
 * section's name so it still says where you are. The chips wrap onto further lines instead of scrolling sideways,
 * so every tab, More included, stays visible at any width and text size.
 */
@Composable
internal fun DocumentTabs(document: NativeDocument, selected: String, onSelect: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        NATIVE_MAIN_TABS.forEach { tab ->
            DocumentTabChip(stringResource(tabLabel(tab)), selected == tab, Role.Tab) { onSelect(tab) }
        }
        if (document.access == "owner") Box {
            val inMore = selected in NATIVE_MORE_TABS
            DocumentTabChip(if (inMore) stringResource(R.string.tab_more_open, stringResource(tabLabel(selected)))
                else stringResource(R.string.tab_more), inMore, Role.DropdownList) { menu = true }
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                NATIVE_MORE_TABS.forEach { tab ->
                    DropdownMenuItem(text = { Text(stringResource(tabLabel(tab))) }, onClick = { menu = false; onSelect(tab) })
                }
            }
        }
    }
}

/**
 * One 48dp chip, a single accessibility node with its selected state. Main tabs are announced as tabs; More is a
 * drop-down list, so it says it opens a menu and stays tappable for TalkBack even while one of its sections is open.
 */
@Composable
private fun DocumentTabChip(label: String, selected: Boolean, role: Role, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(8.dp)
    Surface(Modifier.heightIn(min = 48.dp).clip(shape).selectable(selected, role = role, onClick = onClick),
        shape = shape, color = if (selected) colors.secondaryContainer else Color.Transparent,
        contentColor = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant,
        border = if (selected) null else BorderStroke(1.dp, colors.outlineVariant)) {
        Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}
