package io.ripiano.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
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
    "details" -> R.string.document_details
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
 * section's name, so the row stays short at phone width and still says where you are.
 */
@Composable
internal fun DocumentTabs(document: NativeDocument, selected: String, onSelect: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NATIVE_MAIN_TABS.forEach { tab ->
            FilterChip(selected = selected == tab, onClick = { onSelect(tab) }, label = { Text(stringResource(tabLabel(tab))) },
                modifier = Modifier.heightIn(min = 48.dp))
        }
        if (document.access == "owner") Box {
            val inMore = selected in NATIVE_MORE_TABS
            FilterChip(selected = inMore, onClick = { menu = true }, modifier = Modifier.heightIn(min = 48.dp),
                label = { Text(if (inMore) stringResource(R.string.tab_more_open, stringResource(tabLabel(selected)))
                    else stringResource(R.string.tab_more)) })
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                NATIVE_MORE_TABS.forEach { tab ->
                    DropdownMenuItem(text = { Text(stringResource(tabLabel(tab))) }, onClick = { menu = false; onSelect(tab) })
                }
            }
        }
    }
}
