package io.kairos.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

private val muted: Color @Composable @ReadOnlyComposable get() = Tone.muted
private val danger: Color @Composable @ReadOnlyComposable get() = Tone.danger

@Composable
private fun SectionHeading(title: String, intro: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Text(intro, color = muted)
}

@Composable
private fun ErrorWithRetry(message: String, busy: Boolean, retry: () -> Unit) {
    if (message.isBlank()) return
    Text(message, color = danger)
    TextButton(retry, enabled = !busy) { Text(stringResource(R.string.retry)) }
}

@Composable
private fun ChoiceRow(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
        .padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Text(label, Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun kindLabel(kind: String): String = when (kind) {
    "text" -> stringResource(R.string.custom_field_kind_text)
    "number" -> stringResource(R.string.custom_field_kind_number)
    "date" -> stringResource(R.string.custom_field_kind_date)
    "boolean" -> stringResource(R.string.custom_field_kind_boolean)
    else -> kind
}

@Composable
private fun problemText(problem: NativeFieldProblem): String = stringResource(when (problem) {
    NativeFieldProblem.EMPTY, NativeFieldProblem.TEXT_LENGTH -> R.string.custom_field_text_invalid
    NativeFieldProblem.NUMBER -> R.string.custom_field_number_invalid
    NativeFieldProblem.NUMBER_RANGE -> R.string.custom_field_number_range
    NativeFieldProblem.DATE -> R.string.custom_field_date_invalid
    NativeFieldProblem.BOOLEAN -> R.string.custom_field_boolean_invalid
    NativeFieldProblem.UNSUPPORTED -> R.string.custom_field_unsupported
})

/** Custom details: set or clear values with the input each field type needs. Owner only. */
@Composable
internal fun CustomFieldsSection(extras: NativeExtrasState, actions: NativeDocumentExtras) {
    SectionHeading(stringResource(R.string.tab_custom_fields), stringResource(R.string.custom_fields_intro))
    if (extras.fieldsLoading && !extras.fieldsLoaded) CircularProgressIndicator()
    ErrorWithRetry(extras.fieldsError, extras.fieldsLoading || extras.fieldsBusy) {
        if (extras.fieldsLoaded) extras.fieldsError = "" else actions.loadFields()
    }
    if (!extras.fieldsLoaded) return
    val visible = extras.fields.filter { it.value != null || it.id in extras.shownFieldIds }
    if (visible.isEmpty()) Text(stringResource(R.string.custom_fields_empty))
    visible.forEach { field -> key(field.id) { CustomFieldRow(field, extras, actions) } }
    val unset = extras.fields.filter { it.value == null && it.id !in extras.shownFieldIds }
    if (unset.isNotEmpty()) OutlinedButton({ extras.fieldPickerOpen = true }, Modifier.fillMaxWidth(),
        enabled = !extras.fieldsBusy) { Text(stringResource(R.string.custom_field_add_existing)) }
    if (extras.fieldPickerOpen) AlertDialog(onDismissRequest = { extras.fieldPickerOpen = false },
        title = { Text(stringResource(R.string.custom_field_choose)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                items(unset, key = { it.id }) { field ->
                    TextButton({ actions.showField(field) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text("${field.name} · ${kindLabel(field.kind)}", Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = { TextButton({ extras.fieldPickerOpen = false }) { Text(stringResource(R.string.cancel)) } })
    Text(stringResource(R.string.custom_field_create_heading), style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold)
    Text(stringResource(R.string.custom_field_create_intro), color = muted)
    OutlinedTextField(extras.newFieldName, { if (it.length <= 100) { extras.newFieldName = it; extras.newFieldError = "" } },
        Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.custom_field_name)) },
        placeholder = { Text(stringResource(R.string.custom_field_name_hint)) }, singleLine = true)
    Text(stringResource(R.string.custom_field_type))
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NativeCustomField.KINDS.forEach { kind ->
            FilterChip(selected = extras.newFieldKind == kind, onClick = { extras.newFieldKind = kind },
                label = { Text(kindLabel(kind)) })
        }
    }
    if (extras.newFieldError.isNotBlank()) Text(extras.newFieldError, color = danger)
    Button(actions::createField, enabled = !extras.fieldsBusy && extras.newFieldName.isNotBlank()) {
        Text(stringResource(R.string.custom_field_add))
    }
    Text(stringResource(R.string.custom_field_manage_web), style = MaterialTheme.typography.bodySmall, color = muted)
}

@Composable
private fun CustomFieldRow(field: NativeCustomField, extras: NativeExtrasState, actions: NativeDocumentExtras) {
    val draft = extras.fieldDrafts[field.id].orEmpty()
    val problem = extras.fieldProblems[field.id]
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${field.name} · ${kindLabel(field.kind)}", fontWeight = FontWeight.SemiBold)
            when (field.kind) {
                "boolean" -> Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("" to R.string.custom_field_not_set, "true" to R.string.custom_field_yes,
                        "false" to R.string.custom_field_no).forEach { (value, label) ->
                        FilterChip(selected = draft == value, onClick = { actions.setDraft(field, value) },
                            enabled = !extras.fieldsBusy, label = { Text(stringResource(label)) })
                    }
                }
                "text", "number", "date" -> OutlinedTextField(draft,
                    { if (field.kind != "text" || it.length <= 500) actions.setDraft(field, it) },
                    Modifier.fillMaxWidth(), label = { Text(field.name) }, singleLine = field.kind != "text",
                    isError = problem != null, enabled = !extras.fieldsBusy,
                    keyboardOptions = KeyboardOptions(keyboardType = when (field.kind) {
                        "number" -> KeyboardType.Decimal
                        "date" -> KeyboardType.Number
                        else -> KeyboardType.Text
                    }),
                    supportingText = when {
                        problem != null -> { { Text(problemText(problem)) } }
                        field.kind == "date" -> { { Text(stringResource(R.string.iso_date_hint)) } }
                        else -> null
                    })
                else -> {
                    Text(field.value ?: stringResource(R.string.custom_field_not_set))
                    Text(stringResource(R.string.custom_field_unsupported), color = muted)
                }
            }
            if (field.kind == "boolean" && problem != null) Text(problemText(problem), color = danger)
            if (field.supported) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button({ actions.saveField(field, clear = false) }, enabled = !extras.fieldsBusy && draft.isNotBlank()) {
                    Text(stringResource(R.string.save))
                }
                if (field.value != null) TextButton({ actions.saveField(field, clear = true) }, enabled = !extras.fieldsBusy) {
                    Text(stringResource(R.string.custom_field_clear))
                }
            }
        }
    }
}

// ---- History ----

@Composable
private fun actorLabel(event: NativeHistoryEvent): String = when (event.actorKind) {
    "agent" -> stringResource(R.string.history_agent, event.actorName)
    "workflow" -> stringResource(R.string.history_workflow, event.actorName)
    "email_rule" -> if (event.actorName.isNotBlank()) stringResource(R.string.history_email_rule, event.actorName)
        else stringResource(R.string.history_email_import)
    "source" -> if (event.actorName.isNotBlank()) stringResource(R.string.history_source, event.actorName)
        else stringResource(R.string.history_source_import)
    "matching_rules" -> stringResource(R.string.history_matching_rules)
    "learned_filing" -> stringResource(R.string.history_learned_filing)
    "barcodes" -> stringResource(R.string.history_barcodes)
    "detection" -> stringResource(R.string.history_detection)
    else -> event.actorUser.ifBlank { stringResource(R.string.history_removed_person) }
}

@Composable
private fun actionLabel(action: String): String? = when (action) {
    "created" -> stringResource(R.string.history_created)
    "trashed" -> stringResource(R.string.history_trashed)
    "restored" -> stringResource(R.string.history_restored)
    "version_added" -> stringResource(R.string.history_version_added)
    else -> null
}

@Composable
private fun fieldLabel(change: NativeHistoryChange): String = when (change.field) {
    "title" -> stringResource(R.string.history_field_title)
    "document_date" -> stringResource(R.string.history_field_date)
    "action_due_date" -> stringResource(R.string.agent_history_due_date)
    "action_note" -> stringResource(R.string.agent_history_action_note)
    "note_added" -> stringResource(R.string.agent_history_note_added)
    "processing" -> stringResource(R.string.agent_history_processing)
    "correspondent" -> stringResource(R.string.history_field_sender)
    "document_type" -> stringResource(R.string.history_field_type)
    "storage_path" -> stringResource(R.string.history_field_storage_path)
    "asn" -> stringResource(R.string.history_field_asn)
    "tags" -> stringResource(R.string.history_field_tags)
    "version" -> stringResource(R.string.history_field_version)
    "source" -> stringResource(R.string.history_field_source)
    "access" -> if (change.kind == "group") stringResource(R.string.history_field_access_group, change.name)
        else stringResource(R.string.history_field_access, change.name)
    "dismissed_suggestion" -> stringResource(R.string.history_field_dismissed)
    "custom_field" -> change.name
    else -> change.field
}

@Composable
private fun sourceLabel(value: String): String = when (value) {
    "web" -> stringResource(R.string.history_source_web)
    "telegram" -> "Telegram"
    "android" -> stringResource(R.string.history_source_android)
    "folder" -> stringResource(R.string.history_source_folder)
    "email" -> stringResource(R.string.history_source_email)
    "s3" -> stringResource(R.string.history_source_s3)
    "webdav" -> "WebDAV"
    "gdrive" -> "Google Drive"
    "onedrive" -> "OneDrive"
    "agent" -> stringResource(R.string.agent_source)
    "dropbox" -> "Dropbox"
    else -> value
}

@Composable
private fun changeValue(change: NativeHistoryChange, values: List<String>?): String {
    if (values == null) return stringResource(R.string.history_no_value)
    if (change.list) return values.joinToString(", ")
    val raw = values.joinToString(", ")
    return when (change.field) {
        "source" -> sourceLabel(raw)
        "access" -> when (raw) {
            "edit" -> stringResource(R.string.history_access_edit)
            "view" -> stringResource(R.string.history_access_view)
            else -> raw
        }
        else -> raw
    }
}

@Composable
private fun describeChange(change: NativeHistoryChange): String = when (change.field) {
    "note_added" -> stringResource(R.string.agent_history_note_added_description)
    "action_note" -> stringResource(R.string.agent_history_action_note_description)
    "processing" -> stringResource(R.string.agent_history_processing_description)
    "tags" -> nativeTagChange(change.from, change.to)
    "source" -> changeValue(change, change.to)
    "dismissed_suggestion" -> stringResource(when (change.kind) {
        "tag" -> R.string.history_dismissed_tag
        "correspondent" -> R.string.history_dismissed_sender
        else -> R.string.history_dismissed_type
    }, change.name)
    else -> "${changeValue(change, change.from)} → ${changeValue(change, change.to)}"
}

/** Read-only change history, newest first. Shared viewers see what the server allows them to see. */
@Composable
internal fun HistorySection(extras: NativeExtrasState, actions: NativeDocumentExtras) {
    SectionHeading(stringResource(R.string.tab_history), stringResource(R.string.history_intro))
    ErrorWithRetry(extras.historyError, extras.historyLoading) {
        actions.loadHistory(if (extras.historyLoaded) extras.historyNextOffset ?: 0 else 0)
    }
    if (extras.historyLoading && extras.history.isEmpty()) CircularProgressIndicator()
    if (extras.historyLoaded && extras.history.isEmpty() && extras.historyError.isBlank())
        Text(stringResource(R.string.history_empty))
    extras.history.forEach { event ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${actorLabel(event)} · ${event.createdAt.take(16).replace('T', ' ')}",
                    style = MaterialTheme.typography.bodySmall, color = muted)
                actionLabel(event.action)?.let { Text(it, fontWeight = FontWeight.SemiBold) }
                event.changes.forEach { change ->
                    Text("${fieldLabel(change)}: ${describeChange(change)}")
                }
            }
        }
    }
    extras.historyNextOffset?.let { offset ->
        TextButton({ actions.loadHistory(offset) }, enabled = !extras.historyLoading) {
            Text(stringResource(R.string.history_show_older))
        }
    }
}

// ---- Notes ----

/** Delete button shown on a note card when the person may remove it. */
@Composable
internal fun NoteDeleteButton(note: NativeNote, extras: NativeExtrasState, actions: NativeDocumentExtras) {
    if (!actions.canDeleteNote(note)) return
    val description = stringResource(R.string.note_delete_label, note.author)
    TextButton({ extras.confirmDeleteNote = note }, Modifier.semantics { contentDescription = description },
        enabled = !extras.noteDeleting) {
        Text(stringResource(R.string.delete), color = danger)
    }
}

@Composable
internal fun NoteDeleteDialog(extras: NativeExtrasState, actions: NativeDocumentExtras) {
    val note = extras.confirmDeleteNote ?: return
    AlertDialog(onDismissRequest = { if (!extras.noteDeleting) extras.confirmDeleteNote = null },
        title = { Text(stringResource(R.string.note_delete_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(note.body.take(200) + if (note.body.length > 200) "…" else "", color = muted)
                Text(stringResource(R.string.note_delete_help))
            }
        },
        confirmButton = {
            TextButton({ actions.deleteNote(note) }, enabled = !extras.noteDeleting) {
                Text(stringResource(R.string.delete), color = danger)
            }
        },
        dismissButton = {
            TextButton({ extras.confirmDeleteNote = null }, enabled = !extras.noteDeleting) { Text(stringResource(R.string.cancel)) }
        })
}

// ---- Paper copies ----

/**
 * Paper copies: code, location and status; keep a new copy or reserve a code; move, mark missing or found, see a
 * copy's movements, print or replace its label. Owner only.
 */
@Composable
internal fun PaperSection(document: NativeDocument, availableTags: List<NativeFilingItem>, extras: NativeExtrasState,
                          actions: NativeDocumentExtras, copyActions: NativeCopyActions) {
    SectionHeading(stringResource(R.string.paper_heading), stringResource(R.string.paper_label_web))
    CopyActionDialogs(extras, copyActions)
    if (extras.paperLoading && !extras.paperLoaded) CircularProgressIndicator()
    if (!extras.paperLoaded) {
        ErrorWithRetry(extras.paperError, extras.paperLoading, actions::loadPaper)
        return
    }
    val reserved = extras.copies.firstOrNull { it.reserved }
    val paperCopies = extras.copies.filter { !it.reserved }
    if (paperCopies.isEmpty() && reserved == null) Text(stringResource(R.string.paper_digital_only))
    reserved?.let { copy ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(copy.stickerCode, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.paper_reserved))
                Text(stringResource(R.string.paper_reserved_hint), color = muted, style = MaterialTheme.typography.bodySmall)
                TextButton({ copyActions.startReplace(copy) }, Modifier.heightIn(min = 48.dp), enabled = !extras.paperBusy) {
                    Text(stringResource(R.string.paper_change_code))
                }
            }
        }
    }
    paperCopies.forEach { copy -> PaperCopyCard(copy, extras, actions, copyActions) }
    if (extras.paperError.isNotBlank()) Text(extras.paperError, color = danger)
    if (extras.paperBusy) CircularProgressIndicator()
    if (paperCopies.isNotEmpty() && !extras.paperFormOpen) {
        OutlinedButton({ extras.paperFormOpen = true }, Modifier.fillMaxWidth(), enabled = !extras.paperBusy) {
            Text(stringResource(R.string.paper_add_another))
        }
        return
    }
    KeepPaperForm(document, availableTags, extras, actions, reserved != null,
        onReserve = if (extras.copies.isEmpty()) copyActions::reserveCode else null)
}

@Composable
private fun PaperCopyCard(copy: NativePaperCopy, extras: NativeExtrasState, actions: NativeDocumentExtras,
                          copyActions: NativeCopyActions) {
    val location = copy.locationPath.joinToString(" / ").ifBlank { stringResource(R.string.paper_location_not_assigned) }
    val toggle = stringResource(if (copy.missing) R.string.paper_mark_found_for else R.string.paper_mark_missing_for, copy.stickerCode)
    Card(Modifier.fillMaxWidth(), colors = if (copy.missing) CardDefaults.cardColors(containerColor = Tone.dangerContainer)
        else CardDefaults.cardColors()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(copy.stickerCode, fontWeight = FontWeight.SemiBold)
            if (copy.categoryName.isNotBlank()) Text("${copy.categoryPrefix} · ${copy.categoryName}", color = muted)
            Text(if (copy.missing) stringResource(R.string.paper_last_known, location) else location)
            if (copy.missing) Text(stringResource(R.string.paper_missing), color = danger, fontWeight = FontWeight.SemiBold)
            OutlinedButton({ actions.setMissing(copy, !copy.missing) }, Modifier.semantics { contentDescription = toggle },
                enabled = !extras.paperBusy) {
                Text(stringResource(if (copy.missing) R.string.paper_mark_found else R.string.paper_mark_missing))
            }
            CopyActionButtons(copy, extras.paperBusy, copyActions)
        }
    }
}

@Composable
private fun KeepPaperForm(document: NativeDocument, availableTags: List<NativeFilingItem>, extras: NativeExtrasState,
                          actions: NativeDocumentExtras, hasReserved: Boolean, onReserve: ((String) -> Unit)?) {
    val suggestion = nativePaperSuggestion(document.tags, extras.copies, extras.categories, availableTags)
    val category = if (extras.paperCategoryTouched && extras.categories.any { it.prefix == extras.paperCategory })
        extras.paperCategory else suggestion.prefix
    Text(stringResource(R.string.paper_keep), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    if (extras.categories.isEmpty()) Text(stringResource(R.string.paper_no_categories), color = muted)
    if (!hasReserved && extras.categories.isNotEmpty()) {
        Text(stringResource(R.string.paper_category))
        Text(stringResource(R.string.paper_category_hint), style = MaterialTheme.typography.bodySmall, color = muted)
        Column {
            extras.categories.forEach { item ->
                ChoiceRow("${item.prefix} · ${item.name}", item.prefix == category, enabled = !extras.paperBusy) {
                    extras.paperCategory = item.prefix
                    extras.paperCategoryTouched = true
                }
            }
        }
        if (!extras.paperCategoryTouched && suggestion.tag.isNotEmpty())
            Text(stringResource(R.string.paper_category_suggested, suggestion.tag), style = MaterialTheme.typography.bodySmall, color = muted)
        if (!extras.paperCategoryTouched && suggestion.ambiguous)
            Text(stringResource(R.string.paper_category_ambiguous), style = MaterialTheme.typography.bodySmall, color = muted)
    }
    val chosen = extras.locations.firstOrNull { it.id == extras.paperLocationId }?.label
        ?: stringResource(R.string.paper_no_location_yet)
    OutlinedButton({ extras.paperLocationPicker = true }, Modifier.fillMaxWidth(),
        enabled = !extras.paperBusy && extras.paperLocationPath.isBlank()) {
        Text(stringResource(R.string.paper_location_value, chosen))
    }
    val pathInvalid = extras.paperLocationPath.isNotBlank() && !nativeLocationPathValid(extras.paperLocationPath)
    OutlinedTextField(extras.paperLocationPath, {
        if (it.length <= 1200) {
            extras.paperLocationPath = it
            if (it.isNotBlank()) extras.paperLocationId = ""
        }
    }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.paper_location_path)) },
        placeholder = { Text(stringResource(R.string.paper_location_path_placeholder)) }, singleLine = true,
        isError = pathInvalid, enabled = !extras.paperBusy,
        supportingText = { Text(stringResource(if (pathInvalid) R.string.paper_location_path_invalid else R.string.paper_location_path_hint)) })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ actions.keepPaperCopy(category) },
            enabled = !extras.paperBusy && extras.categories.isNotEmpty() && !pathInvalid) {
            Text(stringResource(if (hasReserved) R.string.paper_use_reserved else R.string.paper_create))
        }
        if (extras.copies.any { !it.reserved }) TextButton({ extras.paperFormOpen = false }, enabled = !extras.paperBusy) {
            Text(stringResource(R.string.cancel))
        }
    }
    if (onReserve != null && extras.categories.isNotEmpty()) {
        Text(stringResource(R.string.paper_reserve_heading), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.paper_reserve_hint), style = MaterialTheme.typography.bodySmall, color = muted)
        OutlinedButton({ onReserve(category) }, Modifier.heightIn(min = 48.dp), enabled = !extras.paperBusy) {
            Text(stringResource(R.string.paper_reserve))
        }
    }
    if (extras.paperLocationPicker) AlertDialog(onDismissRequest = { extras.paperLocationPicker = false },
        title = { Text(stringResource(R.string.paper_location)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                item(key = "none") {
                    ChoiceRow(stringResource(R.string.paper_no_location_yet), extras.paperLocationId.isEmpty()) {
                        extras.paperLocationId = ""
                        extras.paperLocationPicker = false
                    }
                }
                items(extras.locations, key = { it.id }) { location ->
                    ChoiceRow(location.label, location.id == extras.paperLocationId) {
                        extras.paperLocationId = location.id
                        extras.paperLocationPath = ""
                        extras.paperLocationPicker = false
                    }
                }
            }
        },
        confirmButton = { TextButton({ extras.paperLocationPicker = false }) { Text(stringResource(R.string.cancel)) } })
}
