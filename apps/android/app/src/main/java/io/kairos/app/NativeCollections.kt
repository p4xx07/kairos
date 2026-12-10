package io.ripiano.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/**
 * Body for "Add collection" on the Overview, as the PWA's DashboardCollections sends it: a saved search with a name,
 * optional search words and tag, pinned to the dashboard. Null when the name, words, or tag are not valid.
 */
internal fun nativeCollectionPayload(name: String, query: String, tagId: String): JSONObject? {
    val cleanName = name.trim()
    val words = query.trim()
    val tag = tagId.trim()
    if (cleanName.length !in 1..100 || words.length > 200) return null
    if (tag.isNotEmpty() && !nativeIsUuid(tag)) return null
    return JSONObject().put("name", cleanName).put("query", words)
        .put("tag_id", if (tag.isEmpty()) JSONObject.NULL else tag).put("dashboard_pinned", true)
}

/** Whether another collection fits on the Overview. */
internal fun nativeCanAddCollection(views: List<NativeSavedView>): Boolean =
    views.count { it.owned && it.dashboardPinned } < NATIVE_DASHBOARD_LIMIT

/** Own saved searches not on the Overview yet, offered by "Or add a saved search". */
internal fun nativePinnableViews(views: List<NativeSavedView>): List<NativeSavedView> =
    views.filter { it.owned && !it.dashboardPinned }

/** What is typed in the Overview's "Add collection" form. */
internal class NativeCollectionDraft {
    var open by mutableStateOf(false)
    var name by mutableStateOf("")
    var query by mutableStateOf("")
    var tagId by mutableStateOf("")
    var busy by mutableStateOf(false)
    var error by mutableStateOf("")
}

/** Add a collection on the Overview: a new pinned saved search, or one of the person's saved searches. */
@Composable
internal fun AddCollectionCard(
    state: NativeState, onCreate: () -> Unit, onPin: (NativeSavedView) -> Unit,
) {
    val draft = state.collectionDraft
    if (state.savedViewsLoading || state.savedViewsError.isNotBlank() || !nativeCanAddCollection(state.savedViews)) return
    if (!draft.open) {
        OutlinedButton({ draft.open = true; draft.error = "" }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.collection_add))
        }
        return
    }
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Tone.card)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.collection_add), Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.collection_intro), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
            OutlinedTextField(draft.name, { draft.name = it.take(100); draft.error = "" }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.collection_name)) },
                placeholder = { Text(stringResource(R.string.collection_name_example)) }, singleLine = true, enabled = !draft.busy)
            OutlinedTextField(draft.query, { draft.query = it.take(200); draft.error = "" }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.collection_search)) },
                placeholder = { Text(stringResource(R.string.collection_search_example)) }, singleLine = true, enabled = !draft.busy)
            var tagMenu by remember { mutableStateOf(false) }
            val tags = state.libraryChoices.tags
            val tagName = tags.firstOrNull { it.id == draft.tagId }?.name ?: stringResource(R.string.collection_any_tag)
            Box {
                OutlinedButton({ tagMenu = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    enabled = !draft.busy && state.libraryChoicesReady) {
                    Text(stringResource(R.string.library_choice_value, stringResource(R.string.collection_tag), tagName),
                        Modifier.weight(1f))
                }
                DropdownMenu(tagMenu, onDismissRequest = { tagMenu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.collection_any_tag)) },
                        onClick = { draft.tagId = ""; tagMenu = false })
                    tags.forEach { tag ->
                        DropdownMenuItem(text = { Text(tag.name) }, onClick = { draft.tagId = tag.id; tagMenu = false })
                    }
                }
            }
            if (state.libraryChoicesError.isNotBlank()) Text(state.libraryChoicesError, color = Tone.danger,
                style = MaterialTheme.typography.bodySmall)
            if (draft.error.isNotBlank()) Text(draft.error, color = Tone.danger)
            Button(onCreate, Modifier.heightIn(min = 48.dp), enabled = !draft.busy && draft.name.isNotBlank()) {
                Text(stringResource(if (draft.busy) R.string.collection_saving else R.string.collection_add_button))
            }
            val pinnable = nativePinnableViews(state.savedViews)
            if (pinnable.isNotEmpty()) {
                Text(stringResource(R.string.collection_pin_existing), style = MaterialTheme.typography.titleSmall)
                var viewMenu by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton({ viewMenu = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        enabled = !draft.busy && !state.savedViewBusy) {
                        Text(stringResource(R.string.collection_choose_saved), Modifier.weight(1f))
                    }
                    DropdownMenu(viewMenu, onDismissRequest = { viewMenu = false }) {
                        pinnable.forEach { view ->
                            DropdownMenuItem(text = { Text(view.name) }, onClick = { viewMenu = false; onPin(view) })
                        }
                    }
                }
            }
            TextButton({ draft.open = false; draft.error = "" }, Modifier.heightIn(min = 48.dp), enabled = !draft.busy) {
                Text(stringResource(R.string.cancel))
            }
        }
    }
}
