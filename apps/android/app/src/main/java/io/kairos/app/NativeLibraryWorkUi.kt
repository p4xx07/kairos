package io.ripiano.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** "Search tips" under the Library search box; tapping a field word adds it to the search text. */
@Composable
internal fun SearchTips(work: NativeLibraryWorkState, search: String, onSearch: (String) -> Unit) {
    TextButton({ work.tipsOpen = !work.tipsOpen }, Modifier.heightIn(min = 48.dp)) {
        Text(stringResource(if (work.tipsOpen) R.string.search_tips_hide else R.string.search_tips))
    }
    if (!work.tipsOpen) return
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = Tone.card)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.search_tips_examples, NATIVE_SEARCH_DATE_EXAMPLE), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.search_tips_more), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.search_tips_other_language), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                NATIVE_SEARCH_FIELDS.forEach { field ->
                    val label = stringResource(R.string.search_tips_add, field)
                    AssistChip(onClick = {
                        val base = search.trimEnd()
                        onSearch((if (base.isEmpty()) field else "$base $field").take(200))
                    }, label = { Text(field) }, modifier = Modifier.semantics { contentDescription = label })
                }
            }
        }
    }
}

/** Shared tags, senders, types, and saved searches as filters on Shared with me. */
@Composable
internal fun SharedChipsRow(work: NativeLibraryWorkState, enabled: Boolean, onChoose: (NativeSharedChip) -> Unit) {
    if (work.sharedChips.isEmpty()) return
    Text(stringResource(R.string.shared_filters), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        work.sharedChips.forEach { chip ->
            val kind = stringResource(when (chip.kind) {
                "saved_view" -> R.string.shared_kind_saved_view
                "tag" -> R.string.library_tag
                "correspondent" -> R.string.library_sender
                else -> R.string.library_type
            })
            val description = stringResource(R.string.shared_chip_description, kind, chip.label, chip.owner)
            FilterChip(selected = work.sharedChip?.key == chip.key, enabled = enabled, onClick = { onChoose(chip) },
                label = { Text("$kind · ${chip.label}") },
                modifier = Modifier.semantics { contentDescription = description })
        }
    }
}

/** Inbox: keep every original and move every exact copy to Trash, after a confirmation (as in the PWA). */
@Composable
internal fun ResolveCopiesBox(work: NativeLibraryWorkState, modifier: Modifier, onConfirm: () -> Unit) {
    Card(modifier = modifier, shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Tone.card)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (work.confirmResolve) {
                Text(stringResource(R.string.daily_resolve_question), style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onConfirm, Modifier.heightIn(min = 48.dp), enabled = !work.resolving) {
                        Text(stringResource(if (work.resolving) R.string.daily_resolving else R.string.daily_resolve_confirm))
                    }
                    TextButton({ work.confirmResolve = false }, Modifier.heightIn(min = 48.dp), enabled = !work.resolving) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            } else OutlinedButton({ work.confirmResolve = true }, Modifier.heightIn(min = 48.dp),
                enabled = !work.resolving && work.busyId.isEmpty()) { Text(stringResource(R.string.daily_resolve_all)) }
        }
    }
}

/** A row on Inbox, Needs action, or Shared with me, with the PWA's details and actions for that list. */
@Composable
internal fun WorkDocumentCard(
    document: NativeDocument, view: String, work: NativeLibraryWorkState, modifier: Modifier,
    onOpen: () -> Unit, onRun: (NativeWorkAction) -> Unit, onCalendar: () -> Unit,
) {
    val busy = work.busyId == document.id
    Card(onClick = onOpen, modifier = modifier, shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Tone.card)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(document.title, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
            val small = MaterialTheme.typography.bodySmall
            when (view) {
                "shared" -> Text(listOfNotNull(
                    stringResource(R.string.shared_by_person, document.sharedBy).takeIf { document.sharedBy.isNotBlank() },
                    stringResource(if (document.access == "edit") R.string.shared_can_edit else R.string.sharing_can_view),
                    document.date.takeIf { it.isNotBlank() }).joinToString(" · "), style = small, color = Tone.muted)
                "actions" -> {
                    Text(if (document.actionDueDate.isNotBlank()) stringResource(R.string.daily_due, document.actionDueDate)
                        else stringResource(R.string.daily_no_due), style = small, color = Tone.muted)
                    if (document.actionNote.isNotBlank()) Text(document.actionNote, style = MaterialTheme.typography.bodyMedium, maxLines = 3)
                }
                "exceptions" -> {
                    if (document.status == "failed") Text(stringResource(R.string.daily_ocr_failed,
                        document.error.ifBlank { stringResource(R.string.daily_unknown_error) }), style = small, color = Tone.danger)
                    else if (document.status == "pending" || document.status == "processing")
                        Text(stringResource(R.string.daily_processing), style = small, color = Tone.muted)
                    if (document.status != "failed" && document.openWarning)
                        Text(document.warning.ifBlank { stringResource(R.string.daily_partly_readable) }, style = small, color = Tone.danger)
                    if (document.openCopy) Text(stringResource(R.string.daily_exact_copy,
                        document.duplicateOfTitle.ifBlank { stringResource(R.string.bulk_merge_unnamed) }), style = small, color = Tone.muted)
                }
                else -> if (document.date.isNotBlank()) Text(document.date, style = small, color = Tone.muted)
            }
            if (document.snippet.isNotBlank() && view != "actions")
                Text(document.snippet, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
            val actions = nativeWorkActions(document, view)
            val calendar = view == "actions" && nativeAllDayStart(document.actionDueDate) != null
            if (actions.isNotEmpty() || calendar) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                actions.forEach { action ->
                    val label = stringResource(when (action) {
                        NativeWorkAction.RETRY_OCR -> R.string.daily_retry_ocr
                        NativeWorkAction.MARK_CHECKED -> R.string.daily_mark_checked
                        NativeWorkAction.KEEP_BOTH -> R.string.daily_keep_both
                        NativeWorkAction.TRASH_COPY -> R.string.daily_trash_copy
                        NativeWorkAction.MARK_DONE -> R.string.daily_mark_done
                    })
                    val description = stringResource(R.string.daily_action_for, label, document.title)
                    OutlinedButton({ onRun(action) }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = description },
                        enabled = !busy && work.busyId.isEmpty()) { Text(label) }
                }
                if (calendar) {
                    val description = stringResource(R.string.daily_calendar_for, document.title)
                    TextButton(onCalendar, Modifier.heightIn(min = 48.dp).semantics { contentDescription = description }) {
                        Text(stringResource(R.string.daily_calendar))
                    }
                }
            }
        }
    }
}

/** Custom detail filter on the Library Filters screen: field, then a value or a range by the field's type. */
@Composable
internal fun CustomFieldFilter(state: NativeState) {
    val draft = state.draftLibraryFilters
    val field = state.libraryChoices.customFields.firstOrNull { it.id == draft.customFieldId }
    Text(stringResource(R.string.library_custom_field), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    OutlinedButton({ state.libraryPickerSearch = ""; state.libraryPicker = "field" }, Modifier.fillMaxWidth(),
        enabled = state.libraryChoicesReady) {
        Text(stringResource(R.string.library_choice_value, stringResource(R.string.library_custom_field),
            field?.name ?: stringResource(R.string.library_copy_any)), Modifier.weight(1f))
    }
    if (field == null) {
        if (state.libraryChoicesReady && state.libraryChoices.customFields.isEmpty())
            Text(stringResource(R.string.library_custom_none), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
        return
    }
    fun change(next: NativeLibraryFilters) { state.draftLibraryFilters = next; state.filterError = "" }
    when (field.kind) {
        "boolean" -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("" to R.string.library_custom_any_value, "yes" to R.string.custom_field_yes, "no" to R.string.custom_field_no).forEach { (value, label) ->
                FilterChip(selected = draft.customValue == value, onClick = { change(draft.withCustomValue(value)) },
                    label = { Text(stringResource(label)) })
            }
        }
        "text" -> OutlinedTextField(draft.customValue, { change(draft.withCustomValue(it.take(500))) }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.library_custom_contains, field.name)) }, singleLine = true)
        else -> {
            val keyboard = if (field.kind == "number") KeyboardOptions(keyboardType = KeyboardType.Decimal) else KeyboardOptions.Default
            val hint = if (field.kind == "date") stringResource(R.string.iso_date_hint) else stringResource(R.string.library_custom_number_hint)
            OutlinedTextField(draft.customValue, { change(draft.withCustomValue(it.take(500))) }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.library_custom_exactly, field.name)) },
                supportingText = { Text(hint) }, singleLine = true, keyboardOptions = keyboard)
            Text(stringResource(R.string.library_custom_or_range), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
            OutlinedTextField(draft.customMin, { change(draft.withCustomRange(it.take(500), draft.customMax)) }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.library_custom_from, field.name)) }, singleLine = true, keyboardOptions = keyboard)
            OutlinedTextField(draft.customMax, { change(draft.withCustomRange(draft.customMin, it.take(500))) }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.library_custom_to, field.name)) }, singleLine = true, keyboardOptions = keyboard)
        }
    }
}

/** Message for a custom filter that cannot be sent. */
@Composable
internal fun customFilterMessage(problem: NativeCustomFilterProblem): String = stringResource(when (problem) {
    NativeCustomFilterProblem.FIELD_MISSING -> R.string.library_custom_missing
    NativeCustomFilterProblem.EXACT_AND_RANGE -> R.string.library_custom_exact_or_range
    NativeCustomFilterProblem.VALUE -> R.string.library_custom_bad_value
    NativeCustomFilterProblem.RANGE_KIND -> R.string.library_custom_range_kind
    NativeCustomFilterProblem.RANGE_ORDER -> R.string.library_custom_range_order
})

/** Rename, update with the current filters, or share a saved search. */
@Composable
internal fun SavedViewEditDialog(edit: NativeSavedViewEdit, state: NativeState, work: NativeLibraryWork) {
    val dismiss = { if (!edit.busy) work.closeEdit() }
    when (edit.mode) {
        "rename" -> AlertDialog(onDismissRequest = dismiss,
            title = { Text(stringResource(R.string.saved_view_rename_title, edit.view.name)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(edit.name, { if (it.length <= 100) edit.name = it }, Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.saved_view_name)) }, singleLine = true)
                    if (edit.error.isNotBlank()) Text(edit.error, color = Tone.danger)
                }
            },
            confirmButton = {
                TextButton(work::rename, enabled = !edit.busy && edit.name.trim().isNotEmpty() && edit.name.trim() != edit.view.name) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = { TextButton(dismiss, enabled = !edit.busy) { Text(stringResource(R.string.cancel)) } })
        "update" -> AlertDialog(onDismissRequest = dismiss,
            title = { Text(stringResource(R.string.saved_view_update_title, edit.view.name)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.saved_view_update_help))
                    Text(stringResource(R.string.saved_view_update_now, state.appliedSearch.ifBlank { "—" }),
                        style = MaterialTheme.typography.bodySmall, color = Tone.muted)
                    if (state.libraryFilters.sort.isNotEmpty()) Text(stringResource(R.string.saved_view_sort_not_saved),
                        style = MaterialTheme.typography.bodySmall, color = Tone.muted)
                    if (edit.error.isNotBlank()) Text(edit.error, color = Tone.danger)
                }
            },
            confirmButton = { TextButton(work::update, enabled = !edit.busy) { Text(stringResource(R.string.saved_view_update)) } },
            dismissButton = { TextButton(dismiss, enabled = !edit.busy) { Text(stringResource(R.string.cancel)) } })
        "share" -> AlertDialog(onDismissRequest = dismiss,
            title = { Text(stringResource(R.string.saved_view_share_title, edit.view.name)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SavedViewShareContent(edit, work)
            } },
            confirmButton = { TextButton(dismiss, enabled = !edit.busy) { Text(stringResource(R.string.done)) } })
    }
    edit.confirmRemove?.let { grant ->
        AlertDialog(onDismissRequest = { edit.confirmRemove = null },
            title = { Text(stringResource(R.string.sharing_remove_title, grant.name)) },
            text = { Text(stringResource(R.string.saved_view_unshare_help)) },
            confirmButton = { TextButton({ work.removeGrant(grant) }) { Text(stringResource(R.string.sharing_remove)) } },
            dismissButton = { TextButton({ edit.confirmRemove = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
private fun SavedViewShareContent(edit: NativeSavedViewEdit, work: NativeLibraryWork) {
    Text(stringResource(R.string.saved_view_share_help), style = MaterialTheme.typography.bodySmall)
    if (edit.loading) Text(stringResource(R.string.loading))
    if (edit.error.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
        Text(edit.error, Modifier.weight(1f), color = Tone.danger)
        if (!edit.loaded && !edit.loading && edit.error != stringResource(R.string.sharing_sign_in_directly))
            TextButton({ work.loadGrants(edit) }) { Text(stringResource(R.string.retry)) }
    }
    if (edit.notice.isNotBlank()) Text(edit.notice, color = Tone.accent)
    if (!edit.loaded) return
    if (edit.grants.isEmpty()) Text(stringResource(R.string.saved_view_only_you), color = Tone.muted)
    edit.grants.forEach { grant ->
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text(grant.name + if (grant.kind == "group") stringResource(R.string.sharing_group_suffix) else "",
                fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("view" to R.string.sharing_can_view, "edit" to R.string.saved_view_level_edit).forEach { (level, label) ->
                    FilterChip(selected = grant.level == level, enabled = !edit.busy, onClick = { work.setLevel(grant, level) },
                        label = { Text(stringResource(label)) })
                }
                val remove = stringResource(R.string.sharing_remove_for, grant.name)
                TextButton({ edit.confirmRemove = grant }, Modifier.semantics { contentDescription = remove }, enabled = !edit.busy) {
                    Text(stringResource(R.string.sharing_remove), color = Tone.danger)
                }
            }
        }
    }
    val available = edit.targets.filter { target -> edit.grants.none { it.kind == target.kind && it.targetId == target.id } }
    if (edit.targets.isEmpty()) { Text(stringResource(R.string.sharing_no_one), color = Tone.muted); return }
    if (available.isEmpty()) return
    Text(stringResource(R.string.sharing_person_or_group_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
    available.forEach { target ->
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .selectable(edit.target == target.key, enabled = !edit.busy, role = Role.RadioButton) { edit.target = target.key },
            verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = edit.target == target.key, onClick = null)
            Text(target.label + if (target.kind == "group") stringResource(R.string.sharing_group_suffix) else "",
                Modifier.padding(start = 12.dp))
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("view" to R.string.sharing_can_view, "edit" to R.string.saved_view_level_edit).forEach { (level, label) ->
            FilterChip(selected = edit.level == level, onClick = { edit.level = level }, label = { Text(stringResource(label)) })
        }
    }
    OutlinedButton(work::addGrant, Modifier.fillMaxWidth(), enabled = !edit.busy && available.any { it.key == edit.target }) {
        Text(stringResource(R.string.sharing_share))
    }
}

/** Library title with Overview, Refresh, and the ⋮ menu; with large text the actions go on their own line. */
@Composable
internal fun LibraryHeader(
    state: NativeState, largeText: Boolean, onOverview: () -> Unit, onRefresh: () -> Unit, menu: @Composable () -> Unit,
) {
    @Composable
    fun Actions() {
        IconButton(onOverview, Modifier.size(48.dp)) {
            Icon(painterResource(R.drawable.nav_dashboard), contentDescription = stringResource(R.string.overview))
        }
        TextButton(onRefresh, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.refresh)) }
        Box {
            IconButton({ state.menuOpen = true }, Modifier.size(48.dp)) {
                Icon(painterResource(R.drawable.nav_more_vert), contentDescription = stringResource(R.string.more_options))
            }
            menu()
        }
    }
    val title: @Composable (Modifier) -> Unit = { modifier ->
        Text(stringResource(R.string.archive), modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold)
    }
    if (largeText) Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
        title(Modifier)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) { Actions() }
    } else Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        title(Modifier.weight(1f))
        Actions()
    }
}

/** Scan, PDFs, Photos, and QR. Four in a row normally; two by two with large text so no label breaks mid-word. */
@Composable
internal fun LibraryIntakeRow(
    busy: Boolean, largeText: Boolean, onScan: () -> Unit, onFiles: () -> Unit, onPhotos: () -> Unit,
    qr: @Composable (Modifier) -> Unit,
) {
    // Narrow padding keeps four actions readable on a ~410dp-wide phone in both languages.
    val padding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
    val scan: @Composable (Modifier) -> Unit = { modifier ->
        Button(onScan, modifier.heightIn(min = 48.dp), enabled = !busy, contentPadding = padding) {
            Text(stringResource(R.string.scan_pages), textAlign = TextAlign.Center)
        }
    }
    val files: @Composable (Modifier) -> Unit = { modifier ->
        OutlinedButton(onFiles, modifier.heightIn(min = 48.dp), enabled = !busy, contentPadding = padding) {
            Text(stringResource(R.string.add_pdfs), textAlign = TextAlign.Center)
        }
    }
    val photos: @Composable (Modifier) -> Unit = { modifier ->
        OutlinedButton(onPhotos, modifier.heightIn(min = 48.dp), enabled = !busy, contentPadding = padding) {
            Text(stringResource(R.string.add_photos), textAlign = TextAlign.Center)
        }
    }
    if (largeText) Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            scan(Modifier.weight(1f)); files(Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            photos(Modifier.weight(1f)); qr(Modifier.weight(1f))
        }
    } else Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        scan(Modifier.weight(1f)); files(Modifier.weight(1f)); photos(Modifier.weight(1f)); qr(Modifier)
    }
}

/** Filters, Saved searches, and Select; wraps onto a second line instead of running off a narrow screen. */
@Composable
internal fun LibraryFilterRow(
    active: Boolean, selectionMode: Boolean, canSelect: Boolean, onFilters: () -> Unit, onSaved: () -> Unit, onSelect: () -> Unit,
) {
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = active, onClick = onFilters, enabled = !selectionMode,
            label = { Text(stringResource(R.string.library_filters)) }, modifier = Modifier.heightIn(min = 48.dp))
        if (!selectionMode) TextButton(onSaved, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.saved_views)) }
        if (!selectionMode && canSelect) TextButton(onSelect, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.bulk_select)) }
    }
}

/**
 * Library, Inbox, Needs action, Shared with me, Trash. The bar has a fixed height, so each label stays on one line:
 * it grows with the system font up to 1.3× and shrinks to fit when a word is longer than its slot ("Needs action",
 * "Da sistemare"); the screen reader always reads the full label.
 */
@Composable
internal fun LibraryNavigationBar(view: String, enabled: Boolean, onView: (String) -> Unit) {
    val scale = LocalDensity.current.fontScale
    val base = MaterialTheme.typography.labelMedium.fontSize
    // Sizes are in sp, which the system font scale multiplies again; divide it out to get the intended sizes.
    val largest = base * (minOf(scale, NATIVE_NAV_LABEL_SCALE) / scale)
    val smallest = base * (NATIVE_NAV_LABEL_MIN / scale)
    NavigationBar(containerColor = Tone.card) {
        listOf(Triple("documents", R.string.library, R.drawable.nav_folder),
            Triple("exceptions", R.string.inbox, R.drawable.nav_inbox),
            Triple("actions", R.string.needs_action, R.drawable.nav_task_alt),
            Triple("shared", R.string.shared, R.drawable.nav_group),
            Triple("trash", R.string.trash, R.drawable.nav_delete)).forEach { (item, label, icon) ->
            val name = stringResource(label)
            NavigationBarItem(selected = view == item, enabled = enabled, onClick = { onView(item) },
                icon = { Icon(painterResource(icon), contentDescription = null) },
                label = {
                    // Shrinks step by step until the word fits its slot, never below the smallest size.
                    var size by remember(name, largest) { mutableStateOf(largest) }
                    Text(name, style = LocalTextStyle.current.copy(fontSize = size, letterSpacing = 0.sp), maxLines = 1,
                        softWrap = false, overflow = TextOverflow.Ellipsis, onTextLayout = { layout ->
                            if (layout.hasVisualOverflow && size > smallest) size = maxOf(smallest.value, size.value * 0.92f).sp
                        })
                })
        }
    }
}

/** Largest font scale for the bottom bar labels (the bar's height does not grow). */
internal const val NATIVE_NAV_LABEL_SCALE = 1.3f

/** Smallest size a bottom bar label shrinks to, relative to the normal label size. */
internal const val NATIVE_NAV_LABEL_MIN = 0.85f

/** From this font scale the Library header actions go on their own line. */
internal const val NATIVE_LARGE_TEXT_SCALE = 1.5f

/** From this font scale Scan, PDFs, Photos, and QR sit two by two (Italian "Scansiona" breaks at 1.3 in one row). */
internal const val NATIVE_INTAKE_GRID_SCALE = 1.25f
