package io.ripiano.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
    /** Rebuild the searchable PDF of ready or failed documents. */
    data object RebuildPdf : NativeBulkAction()
    /** A null date clears the document date. */
    data class SetDate(val date: String?) : NativeBulkAction()
    /** The owner's local model fills empty sender/type and adds confident tags on the selected documents. */
    data object LearnedFiling : NativeBulkAction()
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
        NativeBulkAction.RebuildPdf -> NativeBulkRequest("/api/documents/bulk-reprocess", body.put("mode", "rebuild"))
        is NativeBulkAction.SetDate -> {
            require(action.date == null || nativeIsIsoDate(action.date)) { "Use a valid date (YYYY-MM-DD)" }
            NativeBulkRequest("/api/documents/bulk-date", body.put("document_date", action.date ?: JSONObject.NULL))
        }
        NativeBulkAction.LearnedFiling -> NativeBulkRequest("/api/documents/bulk-learned-filing", body)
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

/** A real calendar date written as YYYY-MM-DD, as the server's bulk-date route requires. */
internal fun nativeIsIsoDate(value: String): Boolean = Regex("\\d{4}-\\d{2}-\\d{2}").matches(value) &&
    runCatching { java.time.LocalDate.parse(value) }.isSuccess

/** The server exports 1–20 distinct owned documents per ZIP. */
internal const val NATIVE_EXPORT_LIMIT = 20

/** GET route for "Export selected": originals, searchable PDFs, OCR text, and metadata in one ZIP. */
internal fun nativeExportPath(ids: List<String>): String {
    require(ids.size in 1..NATIVE_EXPORT_LIMIT) { "Choose 1–20 documents" }
    require(ids.distinct().size == ids.size && ids.all(::isBulkUuid)) { "Invalid document selection" }
    return "/api/documents/export?" + ids.joinToString("&") { "document_ids=$it" }
}

private fun isBulkUuid(value: String) = try {
    UUID.fromString(value).toString().equals(value, ignoreCase = true)
} catch (_: IllegalArgumentException) {
    false
}

/** Server reply: documents changed (or OCR jobs started) and, for OCR retry, the documents that were not eligible. */
internal data class NativeBulkResult(
    val count: Int, val skipped: Int, val skippedIds: List<String>, val title: String = "",
    /** Learned filing only: how many filing details the model added in total. */
    val assignments: Int = 0,
) {
    /** OCR retry/rebuild and learned filing keep the documents that did not change selected, as the PWA does. */
    fun remainingSelection(selected: List<String>): List<String> = selected.filter { it in skippedIds }

    companion object {
        fun fromJson(action: NativeBulkAction, json: JSONObject): NativeBulkResult {
            if (action == NativeBulkAction.Merge) return NativeBulkResult(1, 0, emptyList(), json.text("title"))
            val array = json.optJSONArray("skipped_ids")
            val skippedIds = (0 until (array?.length() ?: 0)).mapNotNull { array?.optString(it)?.takeIf(String::isNotBlank) }
            return when (action) {
                NativeBulkAction.RetryOcr, NativeBulkAction.RebuildPdf ->
                    NativeBulkResult(json.optInt("scheduled"), json.optInt("skipped", skippedIds.size), skippedIds)
                NativeBulkAction.LearnedFiling -> NativeBulkResult(json.optInt("updated"),
                    json.optInt("skipped", skippedIds.size), skippedIds, assignments = json.optInt("assignments"))
                else -> NativeBulkResult(json.optInt("updated"), 0, emptyList())
            }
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
            // Wraps with large text instead of pushing Actions off the screen.
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
 * Bulk action dialogs. [step] is "menu", "tag-add", "tag-remove", "sender", "type", "date", "learned", "export", "merge",
 * or "trash" ("bundle" has its own dialog). [mergeTitles] are the selected titles in selection order, the order a merge
 * uses. Tag, sender, and type choices come from the account's Library choices.
 */
@Composable
internal fun BulkActionDialog(
    step: String, count: Int, choices: NativeLibraryChoices, choicesReady: Boolean, choicesError: String, mergeTitles: List<String>,
    onStep: (String) -> Unit, onRetryChoices: () -> Unit, onRun: (NativeBulkAction) -> Unit, onExport: () -> Unit,
    onDismiss: () -> Unit,
) {
    when (step) {
        "menu" -> AlertDialog(onDismissRequest = onDismiss,
            title = { Text(pluralStringResource(R.plurals.bulk_actions_title, count, count)) },
            text = {
                // Scrolls so every action stays reachable with large text.
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("tag-add" to R.string.bulk_add_tag, "tag-remove" to R.string.bulk_remove_tag,
                        "sender" to R.string.bulk_set_sender, "type" to R.string.bulk_set_type,
                        "date" to R.string.bulk_date, "learned" to R.string.bulk_learned).forEach { (next, label) ->
                        TextButton({ onStep(next) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text(stringResource(label), Modifier.fillMaxWidth())
                        }
                    }
                    TextButton({ onRun(NativeBulkAction.RetryOcr) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.bulk_retry_ocr), Modifier.fillMaxWidth())
                    }
                    TextButton({ onRun(NativeBulkAction.RebuildPdf) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.bulk_rebuild_pdf), Modifier.fillMaxWidth())
                    }
                    TextButton({ onStep("export") }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.bulk_export), Modifier.fillMaxWidth())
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
        "date" -> {
            var date by remember { mutableStateOf("") }
            val valid = nativeIsIsoDate(date.trim())
            AlertDialog(onDismissRequest = onDismiss,
                title = { Text(stringResource(R.string.bulk_date)) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(date, { if (it.length <= 10) date = it }, Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.document_date_label)) },
                            supportingText = { Text(stringResource(R.string.iso_date_hint)) }, singleLine = true,
                            isError = date.isNotBlank() && !valid)
                        TextButton({ onRun(NativeBulkAction.SetDate(null)) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text(pluralStringResource(R.plurals.bulk_date_clear, count, count), Modifier.fillMaxWidth())
                        }
                    }
                },
                confirmButton = {
                    TextButton({ onRun(NativeBulkAction.SetDate(date.trim())) }, enabled = valid) {
                        Text(stringResource(R.string.bulk_date_set))
                    }
                },
                dismissButton = { TextButton({ onStep("menu") }) { Text(stringResource(R.string.back)) } })
        }
        "learned" -> AlertDialog(onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.bulk_learned)) },
            text = { Text(stringResource(R.string.bulk_learned_help), Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton({ onRun(NativeBulkAction.LearnedFiling) }) {
                    Text(pluralStringResource(R.plurals.bulk_learned_button, count, count))
                }
            },
            dismissButton = { TextButton({ onStep("menu") }) { Text(stringResource(R.string.back)) } })
        "export" -> AlertDialog(onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.bulk_export)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.bulk_export_help))
                    if (count > NATIVE_EXPORT_LIMIT) Text(stringResource(R.string.bulk_export_too_many), color = Tone.danger)
                }
            },
            confirmButton = {
                TextButton(onExport, enabled = count in 1..NATIVE_EXPORT_LIMIT) {
                    Text(pluralStringResource(R.plurals.bulk_export_button, count, count))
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
