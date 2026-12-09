package io.ripiano.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** The server accepts 1–100 documents per bulk request. */
internal const val NATIVE_BULK_LIMIT = 100

/** Toggles one Library document; only the owner's documents can be selected, and never more than the server limit. */
internal fun nativeToggleSelection(selected: List<String>, document: NativeDocument): List<String> = when {
    document.id in selected -> selected - document.id
    document.access != "owner" || document.trashedAt.isNotBlank() || selected.size >= NATIVE_BULK_LIMIT -> selected
    else -> selected + document.id
}

/** "Select loaded": the owner's loaded documents in list order, at most the server limit. */
internal fun nativeSelectLoaded(documents: List<NativeDocument>): List<String> =
    documents.filter { it.access == "owner" && it.trashedAt.isBlank() }.map { it.id }.distinct().take(NATIVE_BULK_LIMIT)

internal sealed class NativeBulkAction {
    data class AddTag(val tag: NativeFilingItem) : NativeBulkAction()
    data class RemoveTag(val tag: NativeFilingItem) : NativeBulkAction()
    /** A null sender or type clears it. */
    data class SetSender(val sender: NativeFilingItem?) : NativeBulkAction()
    data class SetType(val type: NativeFilingItem?) : NativeBulkAction()
    data object RetryOcr : NativeBulkAction()
    data object Trash : NativeBulkAction()
    /** One new PDF from the selected documents, in selection order (2–50); the sources stay unchanged. */
    data object Merge : NativeBulkAction()
}

internal const val NATIVE_MERGE_LIMIT = 50

internal data class NativeBulkRequest(val path: String, val body: JSONObject)

/** Builds the same request the PWA sends for a bulk action; refuses an empty, oversized, duplicate, or malformed selection. */
internal fun nativeBulkRequest(action: NativeBulkAction, ids: List<String>): NativeBulkRequest {
    require(ids.size in 1..NATIVE_BULK_LIMIT) { "Choose 1–100 documents" }
    require(ids.distinct().size == ids.size && ids.all(::isBulkUuid)) { "Invalid document selection" }
    val body = JSONObject().put("document_ids", JSONArray(ids))
    return when (action) {
        is NativeBulkAction.AddTag, is NativeBulkAction.RemoveTag -> {
            val tag = if (action is NativeBulkAction.AddTag) action.tag else (action as NativeBulkAction.RemoveTag).tag
            require(isBulkUuid(tag.id)) { "Invalid tag" }
            NativeBulkRequest("/api/documents/bulk-tags", body
                .put("action", if (action is NativeBulkAction.AddTag) "add" else "remove").put("tag_id", tag.id))
        }
        is NativeBulkAction.SetSender -> filingRequest(body, "correspondent", action.sender)
        is NativeBulkAction.SetType -> filingRequest(body, "document_type", action.type)
        NativeBulkAction.RetryOcr -> NativeBulkRequest("/api/documents/bulk-reprocess", body.put("mode", "retry"))
        NativeBulkAction.Trash -> NativeBulkRequest("/api/documents/bulk-trash", body.put("action", "trash"))
        NativeBulkAction.Merge -> {
            require(ids.size in 2..NATIVE_MERGE_LIMIT) { "Choose 2–50 documents to merge" }
            NativeBulkRequest("/api/documents/merge", body)
        }
    }
}

private fun filingRequest(body: JSONObject, field: String, item: NativeFilingItem?): NativeBulkRequest {
    require(item == null || isBulkUuid(item.id)) { "Invalid filing choice" }
    return NativeBulkRequest("/api/documents/bulk-filing",
        body.put("field", field).put("value_id", item?.id ?: JSONObject.NULL))
}

private fun isBulkUuid(value: String) = try {
    UUID.fromString(value).toString().equals(value, ignoreCase = true)
} catch (_: IllegalArgumentException) {
    false
}

/** Server reply: documents changed (or OCR jobs started) and, for OCR retry, the documents that were not eligible. */
internal data class NativeBulkResult(val count: Int, val skipped: Int, val skippedIds: List<String>, val title: String = "") {
    /** OCR retry keeps not-eligible documents selected, as the PWA does; every other action clears the selection. */
    fun remainingSelection(selected: List<String>): List<String> = selected.filter { it in skippedIds }

    companion object {
        fun fromJson(action: NativeBulkAction, json: JSONObject): NativeBulkResult {
            if (action == NativeBulkAction.Merge) return NativeBulkResult(1, 0, emptyList(), json.text("title"))
            if (action != NativeBulkAction.RetryOcr) return NativeBulkResult(json.optInt("updated"), 0, emptyList())
            val array = json.optJSONArray("skipped_ids")
            val skippedIds = (0 until (array?.length() ?: 0)).mapNotNull { array?.optString(it)?.takeIf(String::isNotBlank) }
            return NativeBulkResult(json.optInt("scheduled"), json.optInt("skipped", skippedIds.size), skippedIds)
        }
    }
}

/** Top bar shown while the Library is in selection mode. */
@Composable
internal fun LibrarySelectionBar(
    count: Int, loadedCount: Int, busy: Boolean,
    onSelectLoaded: () -> Unit, onActions: () -> Unit, onCancel: () -> Unit,
) {
    Surface(color = Tone.selected, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(pluralStringResource(R.plurals.bulk_selected_count, count, count),
                    Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                TextButton(onCancel, enabled = !busy) { Text(stringResource(R.string.cancel)) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onSelectLoaded, enabled = !busy && loadedCount > 0) {
                    Text(stringResource(if (loadedCount > NATIVE_BULK_LIMIT) R.string.bulk_select_first_loaded
                        else R.string.bulk_select_loaded))
                }
                OutlinedButton(onActions, enabled = !busy && count > 0) { Text(stringResource(R.string.bulk_actions)) }
                if (busy) CircularProgressIndicator(Modifier.padding(start = 4.dp))
            }
            Text(stringResource(when {
                count == 0 -> R.string.bulk_selection_hint
                count >= NATIVE_BULK_LIMIT -> R.string.bulk_limit_reached
                else -> R.string.bulk_selection_more
            }), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
        }
    }
}

/**
 * Bulk action dialogs. [step] is "menu", "tag-add", "tag-remove", "sender", "type", "merge", or "trash" ("bundle" has its
 * own dialog). [mergeTitles] are the selected titles in selection order, the order a merge uses.
 * Tag, sender, and type choices come from the account's Library choices.
 */
@Composable
internal fun BulkActionDialog(
    step: String, count: Int, choices: NativeLibraryChoices, choicesReady: Boolean, choicesError: String, mergeTitles: List<String>,
    onStep: (String) -> Unit, onRetryChoices: () -> Unit, onRun: (NativeBulkAction) -> Unit, onDismiss: () -> Unit,
) {
    when (step) {
        "menu" -> AlertDialog(onDismissRequest = onDismiss,
            title = { Text(pluralStringResource(R.plurals.bulk_actions_title, count, count)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("tag-add" to R.string.bulk_add_tag, "tag-remove" to R.string.bulk_remove_tag,
                        "sender" to R.string.bulk_set_sender, "type" to R.string.bulk_set_type).forEach { (next, label) ->
                        TextButton({ onStep(next) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text(stringResource(label), Modifier.fillMaxWidth())
                        }
                    }
                    TextButton({ onRun(NativeBulkAction.RetryOcr) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.bulk_retry_ocr), Modifier.fillMaxWidth())
                    }
                    TextButton({ onStep("merge") }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = count in 2..NATIVE_MERGE_LIMIT) {
                        Text(stringResource(R.string.bulk_merge), Modifier.fillMaxWidth())
                    }
                    TextButton({ onStep("bundle") }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.bundle_title), Modifier.fillMaxWidth())
                    }
                    TextButton({ onStep("trash") }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.move_to_trash), Modifier.fillMaxWidth(), color = Tone.danger)
                    }
                }
            },
            confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } })
        "merge" -> AlertDialog(onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.bulk_merge)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.bulk_merge_help))
                    mergeTitles.forEachIndexed { index, title ->
                        Text("${index + 1}. ${title.ifBlank { stringResource(R.string.bulk_merge_unnamed) }}",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (count > NATIVE_MERGE_LIMIT) Text(stringResource(R.string.bulk_merge_too_many), color = Tone.danger)
                }
            },
            confirmButton = {
                TextButton({ onRun(NativeBulkAction.Merge) }, enabled = count in 2..NATIVE_MERGE_LIMIT) {
                    Text(pluralStringResource(R.plurals.bulk_merge_button, count, count))
                }
            },
            dismissButton = { TextButton({ onStep("menu") }) { Text(stringResource(R.string.back)) } })
        "trash" -> AlertDialog(onDismissRequest = onDismiss,
            title = { Text(pluralStringResource(R.plurals.bulk_trash_title, count, count)) },
            text = { Text(stringResource(R.string.bulk_trash_help)) },
            confirmButton = { TextButton({ onRun(NativeBulkAction.Trash) }) { Text(stringResource(R.string.move_to_trash)) } },
            dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } })
        "tag-add", "tag-remove", "sender", "type" -> {
            var search by remember(step) { mutableStateOf("") }
            val list = when (step) {
                "sender" -> choices.correspondents
                "type" -> choices.documentTypes
                else -> choices.tags
            }
            val title = stringResource(when (step) {
                "tag-add" -> R.string.bulk_add_tag
                "tag-remove" -> R.string.bulk_remove_tag
                "sender" -> R.string.bulk_set_sender
                else -> R.string.bulk_set_type
            })
            fun choose(item: NativeFilingItem?) {
                onRun(when (step) {
                    "tag-add" -> NativeBulkAction.AddTag(item ?: return)
                    "tag-remove" -> NativeBulkAction.RemoveTag(item ?: return)
                    "sender" -> NativeBulkAction.SetSender(item)
                    else -> NativeBulkAction.SetType(item)
                })
            }
            val filtered = list.filter { it.name.contains(search.trim(), ignoreCase = true) }
            AlertDialog(onDismissRequest = onDismiss,
                title = { Text(title) },
                text = {
                    Column {
                        if (!choicesReady && choicesError.isBlank()) CircularProgressIndicator()
                        if (choicesError.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(choicesError, Modifier.weight(1f), color = Tone.danger)
                            TextButton(onRetryChoices) { Text(stringResource(R.string.retry)) }
                        }
                        if (choicesReady && list.size > 6) OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.search)) }, singleLine = true)
                        if (choicesReady) LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                            if (step == "sender" || step == "type") item(key = "clear") {
                                TextButton({ choose(null) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                                    Text(stringResource(if (step == "sender") R.string.bulk_clear_sender
                                        else R.string.bulk_clear_type), Modifier.fillMaxWidth())
                                }
                            }
                            items(filtered, key = { it.id }) { item ->
                                TextButton({ choose(item) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                                    Text(item.name, Modifier.fillMaxWidth())
                                }
                            }
                            if (list.isEmpty()) item(key = "empty") {
                                Text(stringResource(R.string.library_choices_empty), Modifier.padding(12.dp),
                                    color = Tone.muted)
                            }
                        }
                    }
                },
                confirmButton = { TextButton({ onStep("menu") }) { Text(stringResource(R.string.back)) } },
                dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } })
        }
    }
}
