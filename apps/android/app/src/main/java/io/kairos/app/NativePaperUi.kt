package io.ripiano.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp

// ---- Shared pieces ----

@Composable
private fun Choice(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
        .padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Text(label, Modifier.padding(start = 12.dp))
    }
}

/** Choose a location from the tree; [noneLabel] is the first choice (no location / top level / anywhere). */
@Composable
internal fun LocationPickerDialog(title: String, locations: List<NativeLocation>, selectedId: String, noneLabel: String,
                                  onPick: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
                item(key = "none") { Choice(noneLabel, selectedId.isEmpty()) { onPick("") } }
                items(locations, key = { it.id }) { location ->
                    Choice(location.label, location.id == selectedId) { onPick(location.id) }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } })
}

@Composable
private fun problemText(problem: NativePaperProblem): String = stringResource(when (problem) {
    NativePaperProblem.NAME -> R.string.locations_name_invalid
    NativePaperProblem.PATH -> R.string.paper_location_path_invalid
    NativePaperProblem.DUPLICATE -> R.string.locations_duplicate
    NativePaperProblem.PARENT -> R.string.locations_parent_invalid
    NativePaperProblem.PREFIX -> R.string.paper_category_prefix_invalid
    NativePaperProblem.PREFIX_TAKEN -> R.string.paper_category_prefix_taken
    NativePaperProblem.CATEGORY_NAME -> R.string.paper_category_name_invalid
    NativePaperProblem.UNCHANGED -> R.string.locations_unchanged
    NativePaperProblem.MISSING -> R.string.paper_mark_found_first
    NativePaperProblem.RESERVED -> R.string.paper_reserved_no_location
})

/** Print, save or share a label drawn on the phone. */
@Composable
internal fun LabelDialog(label: NativeLabel, actions: NativeLabelActions, onDismiss: () -> Unit) {
    val preview = remember(label) { nativeLabelBitmap(label, dpi = 160).asImageBitmap() }
    val description = stringResource(R.string.label_preview, label.code)
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.label_title, label.code)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Image(preview, contentDescription = description, modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.label_intro), color = Tone.muted, style = MaterialTheme.typography.bodySmall)
                Button({ actions.print(label, NativeLabelSize.STICKER) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.label_print_sticker))
                }
                OutlinedButton({ actions.print(label, NativeLabelSize.A4) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.label_print_a4))
                }
                OutlinedButton({ onDismiss(); actions.save(label, png = false) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.label_save_pdf))
                }
                OutlinedButton({ onDismiss(); actions.save(label, png = true) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.label_save_png))
                }
                OutlinedButton({ actions.shareCode(label) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.label_share_code))
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.close)) } })
}

@Composable
private fun EntryCard(entry: NativePaperEntry, enabled: Boolean, onOpen: () -> Unit, onLabel: () -> Unit) {
    val copy = entry.copy
    val location = copy.locationPath.joinToString(" / ").ifBlank { stringResource(R.string.paper_location_not_assigned) }
    Card(Modifier.fillMaxWidth(), colors = if (copy.missing) CardDefaults.cardColors(containerColor = Tone.dangerContainer)
        else CardDefaults.cardColors()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(listOf(copy.stickerCode, copy.categoryName).filter { it.isNotBlank() }.joinToString(" · "), fontWeight = FontWeight.SemiBold)
            Text(entry.title.ifBlank { stringResource(R.string.paper_untitled) })
            Text(if (copy.missing) stringResource(R.string.paper_last_known, location) else location, color = Tone.muted)
            if (copy.missing) Text(stringResource(R.string.paper_missing), color = Tone.danger, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val openFor = stringResource(R.string.paper_open_document_for, copy.stickerCode)
                val labelFor = stringResource(R.string.label_for, copy.stickerCode)
                OutlinedButton(onOpen, Modifier.heightIn(min = 48.dp).semantics { contentDescription = openFor }, enabled = enabled) {
                    Text(stringResource(R.string.paper_open_document))
                }
                OutlinedButton(onLabel, Modifier.heightIn(min = 48.dp).semantics { contentDescription = labelFor }, enabled = enabled) {
                    Text(stringResource(R.string.label_button))
                }
            }
        }
    }
}

@Composable
private fun ContentsList(contents: NativeLocationContents, filter: NativePaperFilter, loading: Boolean,
                         onOpen: (NativePaperEntry) -> Unit, onLabel: (NativePaperEntry) -> Unit, onMore: (Boolean) -> Unit) {
    val present = if (filter.missingOnly) emptyList() else contents.present.filter { filter.matches(it.copy) }
    val missing = contents.missing.filter { filter.matches(it.copy) }
    if (!filter.missingOnly) Text(pluralStringResource(R.plurals.paper_present_count, contents.total, contents.total), fontWeight = FontWeight.SemiBold)
    if (contents.missingCount > 0) Text(pluralStringResource(R.plurals.paper_missing_count, contents.missingCount, contents.missingCount),
        color = Tone.danger)
    present.forEach { entry -> key(entry.copy.id) { EntryCard(entry, true, { onOpen(entry) }, { onLabel(entry) }) } }
    if (!filter.missingOnly && contents.nextCursor.isNotEmpty())
        OutlinedButton({ onMore(false) }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !loading) {
            Text(stringResource(R.string.paper_show_more))
        }
    if (missing.isNotEmpty()) Text(stringResource(R.string.paper_missing_heading), style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold)
    missing.forEach { entry -> key(entry.copy.id) { EntryCard(entry, true, { onOpen(entry) }, { onLabel(entry) }) } }
    if (contents.missingNextCursor.isNotEmpty())
        OutlinedButton({ onMore(true) }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !loading) {
            Text(stringResource(R.string.paper_show_more_missing))
        }
    if (present.isEmpty() && missing.isEmpty()) Text(stringResource(R.string.paper_archive_empty), color = Tone.muted)
}

// ---- Screen ----

/** Paper archive: every paper copy, physical locations, and paper categories. Opened from the Library menu. */
@Composable
internal fun PaperScreen(state: NativeState, actions: NativePaperManager) {
    val paper = state.paper
    BackHandler {
        when {
            paper.detail != null -> actions.closeDetail()
            else -> actions.close()
        }
    }
    PaperDialogs(paper, actions)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ if (paper.detail != null) actions.closeDetail() else actions.close() }) { Text(stringResource(R.string.back)) }
            Row(Modifier.weight(1f)) {}
            TextButton(actions::refresh, enabled = !paper.loading) { Text(stringResource(R.string.refresh)) }
        }
        val detail = paper.detail
        if (detail != null) {
            LocationDetail(detail, paper, actions)
            return@Column
        }
        Text(stringResource(R.string.paper_archive_title), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.paper_archive_intro), color = Tone.muted)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("archive" to R.string.paper_tab_archive, "locations" to R.string.paper_tab_locations,
                "categories" to R.string.paper_tab_categories).forEach { (value, label) ->
                FilterChip(selected = paper.tab == value, onClick = { actions.tab(value) }, enabled = !paper.busy,
                    label = { Text(stringResource(label)) }, modifier = Modifier.heightIn(min = 48.dp))
            }
        }
        if (paper.error.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(paper.error, Modifier.weight(1f), color = Tone.danger)
            if (!paper.loaded) TextButton(actions::load, enabled = !paper.loading) { Text(stringResource(R.string.retry)) }
        }
        if (paper.loading && !paper.loaded) Text(stringResource(R.string.loading))
        when (paper.tab) {
            "locations" -> if (paper.loaded) LocationsSection(paper, actions)
            "categories" -> if (paper.loaded) CategoriesSection(paper, actions)
            else -> ArchiveSection(paper, actions)
        }
    }
}

@Composable
private fun ArchiveSection(paper: NativePaperState, actions: NativePaperManager) {
    val filter = paper.filter
    val category = paper.categories.firstOrNull { it.prefix == filter.category }
    val location = paper.locations.firstOrNull { it.id == filter.locationId }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = category != null, onClick = { paper.filterPicker = "category" }, modifier = Modifier.heightIn(min = 48.dp),
            label = { Text(stringResource(R.string.paper_filter_category, category?.let { "${it.prefix} · ${it.name}" }
                ?: stringResource(R.string.paper_filter_all))) })
        FilterChip(selected = location != null, onClick = { paper.filterPicker = "location" }, modifier = Modifier.heightIn(min = 48.dp),
            label = { Text(stringResource(R.string.paper_filter_location, location?.label ?: stringResource(R.string.paper_filter_anywhere))) })
        FilterChip(selected = filter.missingOnly, onClick = { actions.setFilter(filter.copy(missingOnly = !filter.missingOnly)) },
            modifier = Modifier.heightIn(min = 48.dp), label = { Text(stringResource(R.string.paper_filter_missing)) })
    }
    if (location != null) Text(stringResource(R.string.paper_filter_location_hint), color = Tone.muted, style = MaterialTheme.typography.bodySmall)
    if (paper.archiveError.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
        Text(paper.archiveError, Modifier.weight(1f), color = Tone.danger)
        TextButton({ actions.loadArchive() }, enabled = !paper.archiveLoading) { Text(stringResource(R.string.retry)) }
    }
    if (paper.archiveLoading && !paper.archiveLoaded) Text(stringResource(R.string.loading))
    if (!paper.archiveLoaded) return
    val contents = paper.archiveContents
    if (location != null && contents != null) {
        ContentsList(contents, filter, paper.archiveLoading, actions::openDocument, actions::showCopyLabel) { missing ->
            actions.loadArchive(more = true, missingPage = missing)
        }
        return
    }
    if (paper.archive.isEmpty()) Text(stringResource(R.string.paper_archive_empty), color = Tone.muted)
    paper.archive.forEach { entry ->
        key(entry.copy.id) { EntryCard(entry, true, { actions.openDocument(entry) }, { actions.showCopyLabel(entry) }) }
    }
    if (paper.archiveCursor.isNotEmpty()) OutlinedButton({ actions.loadArchive(more = true) },
        Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !paper.archiveLoading) { Text(stringResource(R.string.paper_show_more)) }
}

@Composable
private fun LocationsSection(paper: NativePaperState, actions: NativePaperManager) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.locations_add_heading), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.locations_add_intro), color = Tone.muted)
            OutlinedTextField(paper.newName, { if (it.length <= 1200) { paper.newName = it; paper.newProblem = null } }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.locations_name)) }, placeholder = { Text(stringResource(R.string.locations_name_placeholder)) },
                singleLine = true, enabled = !paper.busy, isError = paper.newProblem != null,
                supportingText = { Text(paper.newProblem?.let { problemText(it) } ?: stringResource(R.string.locations_path_hint)) })
            val parent = paper.locations.firstOrNull { it.id == paper.newParentId }
            OutlinedButton({ paper.parentPicker = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !paper.busy) {
                Text(stringResource(R.string.locations_inside_value, parent?.label ?: stringResource(R.string.locations_top_level)))
            }
            Button(actions::createLocation, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !paper.busy && paper.newName.isNotBlank()) {
                Text(if (parent != null) stringResource(R.string.locations_add_inside, parent.label) else stringResource(R.string.locations_add_top))
            }
        }
    }
    Text(stringResource(R.string.locations_heading), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Text(stringResource(R.string.locations_intro), color = Tone.muted)
    if (paper.locations.isEmpty()) {
        Text(stringResource(R.string.locations_empty_title), fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.locations_empty_text), color = Tone.muted)
    }
    paper.locations.forEach { location ->
        key(location.id) {
            Card(Modifier.fillMaxWidth().padding(start = (minOf(location.depth, 6) * 16).dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(location.name, fontWeight = FontWeight.SemiBold)
                    if (location.depth > 0) Text(location.label, color = Tone.muted, style = MaterialTheme.typography.bodySmall)
                    if (location.stickerCode.isNotBlank()) Text(location.stickerCode, color = Tone.muted, style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val contentsFor = stringResource(R.string.locations_contents_of, location.label)
                        val labelFor = stringResource(R.string.label_for, location.label)
                        val editFor = stringResource(R.string.locations_edit_for, location.label)
                        OutlinedButton({ actions.openDetail(location) }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = contentsFor },
                            enabled = !paper.busy && location.stickerCode.isNotBlank()) { Text(stringResource(R.string.locations_contents)) }
                        OutlinedButton({ actions.showLocationLabel(location) }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = labelFor },
                            enabled = location.stickerCode.isNotBlank()) { Text(stringResource(R.string.label_button)) }
                        OutlinedButton({ actions.edit(location) }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = editFor },
                            enabled = !paper.busy) { Text(stringResource(R.string.locations_edit)) }
                    }
                }
            }
        }
    }
    Text(stringResource(R.string.locations_tip), color = Tone.muted, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun LocationDetail(location: NativeLocation, paper: NativePaperState, actions: NativePaperManager) {
    Text(location.name, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
    Text(location.label, color = Tone.muted)
    if (location.stickerCode.isNotBlank()) Text(location.stickerCode, fontWeight = FontWeight.SemiBold)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ actions.showLocationLabel(location) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.label_button)) }
        OutlinedButton({ actions.edit(location) }, Modifier.heightIn(min = 48.dp), enabled = !paper.busy) { Text(stringResource(R.string.locations_edit)) }
    }
    if (paper.error.isNotBlank()) Text(paper.error, color = Tone.danger)
    if (paper.detailError.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
        Text(paper.detailError, Modifier.weight(1f), color = Tone.danger)
        TextButton({ actions.loadContents(location) }, enabled = !paper.detailLoading) { Text(stringResource(R.string.retry)) }
    }
    val contents = paper.detailContents
    if (contents == null) {
        if (paper.detailLoading) Text(stringResource(R.string.loading))
        return
    }
    ContentsList(contents, NativePaperFilter(), paper.detailLoading, actions::openDocument, actions::showCopyLabel) { missing ->
        actions.loadContents(location, more = true, missingPage = missing)
    }
}

@Composable
private fun CategoriesSection(paper: NativePaperState, actions: NativePaperManager) {
    Text(stringResource(R.string.paper_categories_intro), color = Tone.muted)
    paper.categories.forEach { category ->
        key(category.id) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(category.prefix, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(end = 12.dp))
                Text(category.name, Modifier.weight(1f))
                val renameFor = stringResource(R.string.paper_category_rename_for, category.prefix)
                TextButton({ actions.startRename(category) }, Modifier.semantics { contentDescription = renameFor }, enabled = !paper.busy) {
                    Text(stringResource(R.string.paper_category_rename))
                }
            }
        }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.paper_category_add_heading), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            val prefixProblem = paper.categoryProblem?.takeIf { it == NativePaperProblem.PREFIX || it == NativePaperProblem.PREFIX_TAKEN }
            val nameProblem = paper.categoryProblem?.takeIf { it == NativePaperProblem.CATEGORY_NAME }
            OutlinedTextField(paper.newPrefix, { paper.newPrefix = nativeCategoryPrefixInput(it); paper.categoryProblem = null },
                Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.paper_category_prefix)) },
                placeholder = { Text(stringResource(R.string.paper_category_prefix_placeholder)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                isError = prefixProblem != null, enabled = !paper.busy,
                supportingText = prefixProblem?.let { problem -> { Text(problemText(problem)) } })
            OutlinedTextField(paper.newCategoryName, { if (it.length <= 100) { paper.newCategoryName = it; paper.categoryProblem = null } },
                Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.paper_category_name)) },
                placeholder = { Text(stringResource(R.string.paper_category_name_placeholder)) }, singleLine = true,
                isError = nameProblem != null, enabled = !paper.busy,
                supportingText = nameProblem?.let { problem -> { Text(problemText(problem)) } })
            Button(actions::createCategory, Modifier.fillMaxWidth().heightIn(min = 48.dp),
                enabled = !paper.busy && paper.newPrefix.isNotBlank() && paper.newCategoryName.isNotBlank()) {
                Text(stringResource(R.string.paper_category_add))
            }
        }
    }
}

@Composable
private fun PaperDialogs(paper: NativePaperState, actions: NativePaperManager) {
    paper.label?.let { label -> LabelDialog(label, actions.labels) { paper.label = null } }
    when (paper.filterPicker) {
        "category" -> AlertDialog(onDismissRequest = { paper.filterPicker = "" },
            title = { Text(stringResource(R.string.paper_category)) },
            text = {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
                    item(key = "all") { Choice(stringResource(R.string.paper_filter_all), paper.filter.category.isEmpty()) {
                        actions.setFilter(paper.filter.copy(category = ""))
                    } }
                    items(paper.categories, key = { it.id }) { category ->
                        Choice("${category.prefix} · ${category.name}", category.prefix == paper.filter.category) {
                            actions.setFilter(paper.filter.copy(category = category.prefix))
                        }
                    }
                }
            },
            confirmButton = { TextButton({ paper.filterPicker = "" }) { Text(stringResource(R.string.cancel)) } })
        "location" -> LocationPickerDialog(stringResource(R.string.paper_filter_location_title), paper.locations, paper.filter.locationId,
            stringResource(R.string.paper_filter_anywhere), onPick = { actions.setFilter(paper.filter.copy(locationId = it)) },
            onDismiss = { paper.filterPicker = "" })
    }
    if (paper.parentPicker) LocationPickerDialog(stringResource(R.string.locations_inside), paper.locations, paper.newParentId,
        stringResource(R.string.locations_top_level), onPick = { paper.newParentId = it; paper.parentPicker = false; paper.newProblem = null },
        onDismiss = { paper.parentPicker = false })
    val editing = paper.editing
    if (editing != null && paper.editParentPicker) {
        LocationPickerDialog(stringResource(R.string.locations_inside), nativeLocationMoveTargets(paper.locations, editing.id),
            paper.editParentId, stringResource(R.string.locations_top_level),
            onPick = { paper.editParentId = it; paper.editParentPicker = false; paper.editProblem = null },
            onDismiss = { paper.editParentPicker = false })
    } else if (editing != null) AlertDialog(onDismissRequest = { if (!paper.busy) paper.editing = null },
        title = { Text(stringResource(R.string.locations_edit_for, editing.label)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(paper.editName, { if (it.length <= 100) { paper.editName = it; paper.editProblem = null } }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.locations_name)) }, singleLine = true, enabled = !paper.busy,
                    isError = paper.editProblem != null, supportingText = paper.editProblem?.let { problem -> { Text(problemText(problem)) } })
                val parent = paper.locations.firstOrNull { it.id == paper.editParentId }
                OutlinedButton({ paper.editParentPicker = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !paper.busy) {
                    Text(stringResource(R.string.locations_inside_value, parent?.label ?: stringResource(R.string.locations_top_level)))
                }
                Text(stringResource(R.string.locations_edit_hint), color = Tone.muted, style = MaterialTheme.typography.bodySmall)
                TextButton({ actions.askDelete(editing) }, Modifier.heightIn(min = 48.dp), enabled = !paper.busy) {
                    Text(stringResource(R.string.locations_delete), color = Tone.danger)
                }
            }
        },
        confirmButton = { TextButton(actions::saveEdit, enabled = !paper.busy) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton({ paper.editing = null }, enabled = !paper.busy) { Text(stringResource(R.string.cancel)) } })
    paper.confirmDelete?.let { location ->
        AlertDialog(onDismissRequest = { paper.confirmDelete = null },
            title = { Text(stringResource(R.string.locations_delete)) },
            text = { Text(stringResource(R.string.locations_delete_confirm, location.label)) },
            confirmButton = { TextButton(actions::delete) { Text(stringResource(R.string.delete), color = Tone.danger) } },
            dismissButton = { TextButton({ paper.confirmDelete = null }) { Text(stringResource(R.string.cancel)) } })
    }
    paper.renaming?.let { category ->
        AlertDialog(onDismissRequest = { if (!paper.busy) paper.renaming = null },
            title = { Text(stringResource(R.string.paper_category_rename_for, category.prefix)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(paper.renameName, { if (it.length <= 100) { paper.renameName = it; paper.renameProblem = null } },
                        Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.paper_category_name)) }, singleLine = true,
                        enabled = !paper.busy, isError = paper.renameProblem != null,
                        supportingText = paper.renameProblem?.let { problem -> { Text(problemText(problem)) } })
                    Text(stringResource(R.string.paper_category_prefix_fixed), color = Tone.muted, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(actions::saveRename, enabled = !paper.busy) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton({ paper.renaming = null }, enabled = !paper.busy) { Text(stringResource(R.string.cancel)) } })
    }
}

// ---- Paper tab: copy actions ----

/** Buttons under a paper copy on the document's Paper tab. */
@Composable
internal fun CopyActionButtons(copy: NativePaperCopy, busy: Boolean, actions: NativeCopyActions) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val moveFor = stringResource(R.string.paper_move_for, copy.stickerCode)
        val historyFor = stringResource(R.string.paper_history_for, copy.stickerCode)
        val labelFor = stringResource(R.string.label_for, copy.stickerCode)
        OutlinedButton({ actions.startMove(copy) }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = moveFor },
            enabled = !busy && !copy.missing) { Text(stringResource(R.string.paper_move)) }
        OutlinedButton({ actions.showLabel(copy) }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = labelFor }) {
            Text(stringResource(R.string.label_button))
        }
        OutlinedButton({ actions.loadHistory(copy) }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = historyFor },
            enabled = !busy) { Text(stringResource(R.string.paper_history)) }
    }
    if (copy.missing) Text(stringResource(R.string.paper_mark_found_first), color = Tone.muted, style = MaterialTheme.typography.bodySmall)
    TextButton({ actions.startReplace(copy) }, Modifier.heightIn(min = 48.dp), enabled = !busy) {
        Text(stringResource(if (copy.reserved) R.string.paper_change_code else R.string.paper_replace_label))
    }
}

/** Dialogs for the Paper tab's copy actions. */
@Composable
internal fun CopyActionDialogs(extras: NativeExtrasState, actions: NativeCopyActions) {
    val state = extras.copyActions
    state.label?.let { label -> LabelDialog(label, actions.labels) { state.label = null } }
    val locations = remember(extras.locations) { nativeLocationTree(extras.locations) }
    val moving = state.moving
    if (moving != null && state.movePicker) {
        LocationPickerDialog(stringResource(R.string.paper_move_title, moving.stickerCode), locations, state.moveTargetId,
            stringResource(R.string.paper_no_location), onPick = { state.moveTargetId = it; state.movePath = ""; state.movePicker = false; state.moveProblem = null },
            onDismiss = { state.movePicker = false })
    } else if (moving != null) AlertDialog(onDismissRequest = { if (!extras.paperBusy) state.moving = null },
        title = { Text(stringResource(R.string.paper_move_title, moving.stickerCode)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val chosen = locations.firstOrNull { it.id == state.moveTargetId }?.label ?: stringResource(R.string.paper_no_location)
                OutlinedButton({ state.movePicker = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    enabled = !extras.paperBusy && state.movePath.isBlank()) {
                    Text(stringResource(R.string.paper_location_value, chosen))
                }
                OutlinedTextField(state.movePath, { if (it.length <= 1200) { state.movePath = it; state.moveProblem = null } },
                    Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.paper_location_path)) },
                    placeholder = { Text(stringResource(R.string.paper_location_path_placeholder)) }, singleLine = true,
                    enabled = !extras.paperBusy, isError = state.moveProblem != null,
                    supportingText = { Text(state.moveProblem?.let { problemText(it) } ?: stringResource(R.string.paper_location_path_hint)) })
                Text(stringResource(R.string.paper_move_hint), color = Tone.muted, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(actions::move, enabled = !extras.paperBusy) { Text(stringResource(R.string.paper_move)) } },
        dismissButton = { TextButton({ state.moving = null }, enabled = !extras.paperBusy) { Text(stringResource(R.string.cancel)) } })
    state.historyFor?.let { copy ->
        AlertDialog(onDismissRequest = { state.historyFor = null },
            title = { Text(stringResource(R.string.paper_history_title, copy.stickerCode)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.historyLoading) Text(stringResource(R.string.loading))
                    if (state.historyError.isNotBlank()) Text(state.historyError, color = Tone.danger)
                    if (!state.historyLoading && state.historyError.isBlank() && state.history.isEmpty())
                        Text(stringResource(R.string.paper_history_empty), color = Tone.muted)
                    state.history.forEach { move ->
                        Column {
                            Text(move.to.joinToString(" / ").ifBlank { stringResource(R.string.paper_no_location) }, fontWeight = FontWeight.SemiBold)
                            val parts = listOfNotNull(nativeShortTime(move.at), move.note.takeIf { it.isNotBlank() },
                                move.by.takeIf { it.isNotBlank() }?.let { stringResource(R.string.paper_moved_by, it) })
                            Text(parts.joinToString(" · "), color = Tone.muted, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = { TextButton({ state.historyFor = null }) { Text(stringResource(R.string.close)) } })
    }
    state.replacing?.let { copy ->
        AlertDialog(onDismissRequest = { state.replacing = null },
            title = { Text(stringResource(if (copy.reserved) R.string.paper_change_code else R.string.paper_replace_label)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(if (copy.reserved) R.string.paper_replace_reserved_confirm else R.string.paper_replace_confirm,
                        copy.stickerCode, state.replacePrefix))
                    if (!copy.reserved) Text(stringResource(R.string.paper_replace_hint), color = Tone.muted, style = MaterialTheme.typography.bodySmall)
                    extras.categories.forEach { category ->
                        Choice("${category.prefix} · ${category.name}", category.prefix == state.replacePrefix) { state.replacePrefix = category.prefix }
                    }
                }
            },
            confirmButton = { TextButton(actions::replaceLabel, enabled = !extras.paperBusy && extras.categories.isNotEmpty()) {
                Text(stringResource(if (copy.reserved) R.string.paper_change_code else R.string.paper_replace_label))
            } },
            dismissButton = { TextButton({ state.replacing = null }) { Text(stringResource(R.string.cancel)) } })
    }
}
