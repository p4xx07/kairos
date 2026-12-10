package io.ripiano.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private val sections = listOf("tags" to R.string.filing_section_tags, "senders" to R.string.filing_section_senders,
    "types" to R.string.filing_section_types, "fields" to R.string.filing_section_fields,
    "paths" to R.string.filing_section_paths)

private val paletteNames = listOf(R.string.color_green, R.string.color_teal, R.string.color_blue, R.string.color_purple,
    R.string.color_rose, R.string.color_red, R.string.color_amber, R.string.color_olive, R.string.color_grey)

@Composable
private fun problemText(problem: NativeFilingProblem?): String = when (problem) {
    null, NativeFilingProblem.UNCHANGED -> ""
    NativeFilingProblem.NAME -> stringResource(R.string.custom_field_invalid_name)
    NativeFilingProblem.PATH -> stringResource(R.string.tag_path_invalid)
    NativeFilingProblem.DUPLICATE -> stringResource(R.string.filing_name_taken)
    NativeFilingProblem.COLOR -> stringResource(R.string.tag_color_invalid)
    NativeFilingProblem.PARENT -> stringResource(R.string.tag_parent_invalid)
    NativeFilingProblem.TEMPLATE -> stringResource(R.string.storage_path_template_invalid)
    NativeFilingProblem.PLACEHOLDER -> stringResource(R.string.storage_path_placeholder_invalid)
    NativeFilingProblem.DEPTH -> stringResource(R.string.storage_path_depth_invalid)
}

@Composable
private fun kindLabel(kind: String): String = when (kind) {
    "text" -> stringResource(R.string.custom_field_kind_text)
    "number" -> stringResource(R.string.custom_field_kind_number)
    "date" -> stringResource(R.string.custom_field_kind_date)
    "boolean" -> stringResource(R.string.custom_field_kind_boolean)
    else -> kind
}

private fun tagColor(hex: String): Color = Color(nativeTagArgb(hex) ?: nativeTagArgb(NATIVE_TAG_DEFAULT_COLOR)!!)

@Composable
private fun ColorDot(hex: String, size: Int = 14) {
    Box(Modifier.size(size.dp).background(tagColor(hex), CircleShape))
}

/** Tags & filing: tags (nested), senders, document types, custom field definitions, and storage paths. */
@Composable
internal fun FilingScreen(state: NativeState, actions: NativeFilingManager, onBack: () -> Unit) {
    val filing = state.filing
    BackHandler { if (!filing.busy) onBack() }
    if (filing.editing != null && !filing.editParentPicker) FilingEditDialog(filing, actions)
    if (filing.editParentPicker) filing.editing?.let { target ->
        TagParentDialog(nativeTagMoveTargets(filing.tags, target.id), filing.editParentId,
            onChoose = { filing.editParentId = it; filing.editParentPicker = false },
            onDismiss = { filing.editParentPicker = false })
    }
    if (filing.parentPicker) TagParentDialog(nativeTagTree(filing.tags), filing.newParentId,
        onChoose = { filing.newParentId = it; filing.parentPicker = false }, onDismiss = { filing.parentPicker = false })
    filing.confirmDelete?.let { target -> FilingDeleteDialog(target, onConfirm = actions::delete,
        onDismiss = { filing.confirmDelete = null }) }
    filing.detail?.let { detail -> FilingDetailDialog(filing, detail, actions.rules) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(key = "head") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onBack, enabled = !filing.busy) { Text(stringResource(R.string.back)) }
                Text(stringResource(R.string.filing_manage_title), style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.filing_manage_intro), color = Tone.muted)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    sections.forEach { (value, label) ->
                        FilterChip(selected = filing.section == value, onClick = { actions.section(value) },
                            enabled = !filing.busy, label = { Text(stringResource(label)) })
                    }
                }
                if (filing.error.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(filing.error, Modifier.weight(1f), color = Tone.danger)
                    if (!filing.loaded) TextButton(actions::load, enabled = !filing.loading) { Text(stringResource(R.string.retry)) }
                }
                if (filing.loading && !filing.loaded) Text(stringResource(R.string.loading))
            }
        }
        if (filing.loaded) when (filing.section) {
            "tags" -> tagSection(filing, actions)
            "senders" -> vocabularySection(filing, actions, "sender", filing.correspondents, R.string.filing_sender_intro,
                R.string.filing_new_sender, R.string.filing_senders_empty)
            "types" -> vocabularySection(filing, actions, "type", filing.documentTypes, R.string.filing_type_intro,
                R.string.filing_new_type, R.string.filing_types_empty)
            "fields" -> fieldSection(filing, actions)
            else -> storagePathSection(filing, actions)
        }
    }
}

@Composable
private fun FormCard(content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Tone.card)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable
private fun ItemCard(label: String, detail: String, onClick: () -> Unit, leading: @Composable () -> Unit = {},
                     indent: Int = 0, editLabel: String) {
    Card(Modifier.fillMaxWidth().padding(start = (indent * 16).dp), shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Tone.card)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClickLabel = editLabel, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            leading()
            Column(Modifier.weight(1f)) {
                Text(label, fontWeight = FontWeight.SemiBold)
                if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, color = Tone.muted)
            }
        }
    }
}

@Composable
private fun Palette(selected: String, enabled: Boolean, onChoose: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        NATIVE_TAG_PALETTE.forEachIndexed { index, hex ->
            val chosen = hex.equals(selected, ignoreCase = true)
            val name = stringResource(paletteNames[index])
            Box(Modifier.size(48.dp).selectable(chosen, enabled = enabled, role = Role.RadioButton) { onChoose(hex) }
                .semantics { contentDescription = name }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(32.dp).background(tagColor(hex), CircleShape)
                    .then(if (chosen) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier))
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.tagSection(filing: NativeFilingState, actions: NativeFilingManager) {
    val rows = nativeTagTree(filing.tags)
    item(key = "tag-form") {
        FormCard {
            Text(stringResource(R.string.tag_create_heading), style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(filing.newName, { filing.newName = it; filing.formProblem = null }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.tag_name)) }, singleLine = true,
                supportingText = { Text(stringResource(R.string.tag_path_hint)) })
            val parent = rows.firstOrNull { it.tag.id == filing.newParentId }?.path ?: stringResource(R.string.tag_top_level)
            OutlinedButton({ filing.parentPicker = true }, Modifier.fillMaxWidth(), enabled = !filing.busy) {
                Text(stringResource(R.string.tag_under_value, parent))
            }
            OutlinedTextField(filing.newKeywords, { filing.newKeywords = it; filing.newExtrasProblem = false }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.tag_keywords)) }, singleLine = true,
                placeholder = { Text(stringResource(R.string.tag_keywords_example)) },
                supportingText = { Text(stringResource(R.string.tag_keywords_hint)) })
            OutlinedTextField(filing.newBarcode, { filing.newBarcode = it.take(100); filing.newExtrasProblem = false },
                Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.tag_barcode_value)) }, singleLine = true,
                placeholder = { Text(stringResource(R.string.tag_barcode_example)) },
                supportingText = { Text(stringResource(R.string.tag_barcode_hint)) })
            if (filing.newExtrasProblem) Text(stringResource(R.string.tag_extras_invalid), color = Tone.danger)
            Text(stringResource(R.string.tag_color), style = MaterialTheme.typography.labelLarge)
            Palette(filing.newColor, !filing.busy) { filing.newColor = it }
            problemText(filing.formProblem).takeIf { it.isNotBlank() }?.let { Text(it, color = Tone.danger) }
            Button(actions::create, Modifier.fillMaxWidth(), enabled = !filing.busy && filing.newName.isNotBlank()) {
                Text(stringResource(R.string.tag_create))
            }
        }
    }
    item(key = "tag-starter") {
        Column {
            Text(stringResource(R.string.starter_tags_intro), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
            TextButton(actions::addStarterTags, enabled = !filing.busy) { Text(stringResource(R.string.starter_tags_add)) }
        }
    }
    if (rows.isEmpty()) item(key = "tag-empty") { Text(stringResource(R.string.tags_empty), color = Tone.muted) }
    items(rows, key = { "tag-" + it.tag.id }) { row ->
        val parentPath = row.path.substringBeforeLast(" › ", "")
        ItemCard(row.tag.name, parentPath, onClick = { actions.edit(NativeFilingTarget("tag", row.tag.id, row.tag.name)) },
            leading = { ColorDot(row.tag.color); Spacer(Modifier.width(12.dp)) }, indent = row.depth.coerceAtMost(4),
            editLabel = stringResource(R.string.filing_edit_named, row.path))
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.vocabularySection(
    filing: NativeFilingState, actions: NativeFilingManager, kind: String, items: List<NativeFilingItem>,
    intro: Int, newLabel: Int, empty: Int,
) {
    item(key = "$kind-form") {
        FormCard {
            Text(stringResource(intro), color = Tone.muted)
            OutlinedTextField(filing.newName, { filing.newName = it; filing.formProblem = null }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(newLabel)) }, singleLine = true)
            problemText(filing.formProblem).takeIf { it.isNotBlank() }?.let { Text(it, color = Tone.danger) }
            Button(actions::create, Modifier.fillMaxWidth(), enabled = !filing.busy && filing.newName.isNotBlank()) {
                Text(stringResource(R.string.filing_add))
            }
        }
    }
    if (items.isEmpty()) item(key = "$kind-empty") { Text(stringResource(empty), color = Tone.muted) }
    items(items, key = { "$kind-" + it.id }) { item ->
        ItemCard(item.name, "", onClick = { actions.edit(NativeFilingTarget(kind, item.id, item.name)) },
            editLabel = stringResource(R.string.filing_edit_named, item.name))
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.fieldSection(filing: NativeFilingState, actions: NativeFilingManager) {
    item(key = "field-form") {
        FormCard {
            Text(stringResource(R.string.filing_fields_intro), color = Tone.muted)
            OutlinedTextField(filing.newName, { filing.newName = it; filing.formProblem = null }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.custom_field_name)) }, singleLine = true,
                placeholder = { Text(stringResource(R.string.custom_field_name_hint)) })
            Text(stringResource(R.string.custom_field_type), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NativeCustomField.KINDS.forEach { kind ->
                    FilterChip(selected = filing.newKind == kind, onClick = { filing.newKind = kind },
                        enabled = !filing.busy, label = { Text(kindLabel(kind)) })
                }
            }
            problemText(filing.formProblem).takeIf { it.isNotBlank() }?.let { Text(it, color = Tone.danger) }
            Button(actions::create, Modifier.fillMaxWidth(), enabled = !filing.busy && filing.newName.isNotBlank()) {
                Text(stringResource(R.string.custom_field_add))
            }
        }
    }
    if (filing.fields.isEmpty()) item(key = "field-empty") { Text(stringResource(R.string.custom_fields_empty), color = Tone.muted) }
    items(filing.fields, key = { "field-" + it.id }) { field ->
        ItemCard(field.name, kindLabel(field.kind), onClick = { actions.edit(NativeFilingTarget("field", field.id, field.name)) },
            editLabel = stringResource(R.string.filing_edit_named, field.name))
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.storagePathSection(filing: NativeFilingState, actions: NativeFilingManager) {
    val data = filing.storagePaths
    item(key = "path-form") {
        FormCard {
            Text(stringResource(R.string.storage_paths_intro), color = Tone.muted)
            if (filing.storagePathsError.isNotBlank()) Text(filing.storagePathsError, color = Tone.danger)
            OutlinedTextField(filing.newName, { filing.newName = it; filing.formProblem = null }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.storage_path_name)) }, singleLine = true)
            OutlinedTextField(filing.newTemplate, { filing.newTemplate = it; filing.formProblem = null }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.storage_path_template)) }, singleLine = true,
                supportingText = {
                    Text(stringResource(R.string.storage_path_template_hint) + if (data.placeholders.isEmpty()) "" else
                        " " + stringResource(R.string.storage_path_placeholders, data.placeholders.joinToString(" ") { "{$it}" }))
                })
            problemText(filing.formProblem).takeIf { it.isNotBlank() }?.let { Text(it, color = Tone.danger) }
            Button(actions::create, Modifier.fillMaxWidth(),
                enabled = !filing.busy && filing.newName.isNotBlank() && filing.storagePathsError.isBlank()) {
                Text(stringResource(R.string.filing_add))
            }
        }
    }
    if (data.paths.isEmpty() && filing.storagePathsError.isBlank())
        item(key = "path-empty") { Text(stringResource(R.string.storage_paths_empty), color = Tone.muted) }
    items(data.paths, key = { "path-" + it.id }) { path ->
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = Tone.card)) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(path.name, fontWeight = FontWeight.SemiBold)
                    Text(path.template, style = MaterialTheme.typography.bodySmall, color = Tone.muted)
                    if (path.documents > 0) Text(androidx.compose.ui.res.pluralStringResource(R.plurals.storage_path_documents,
                        path.documents, path.documents), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
                }
                val label = stringResource(R.string.filing_delete_named, path.name)
                TextButton({ actions.askDelete(NativeFilingTarget("path", path.id, path.name)) },
                    Modifier.semantics { contentDescription = label }, enabled = !filing.busy) {
                    Text(stringResource(R.string.delete), color = Tone.danger)
                }
            }
        }
    }
}

@Composable
private fun FilingEditDialog(filing: NativeFilingState, actions: NativeFilingManager) {
    val target = filing.editing ?: return
    val isTag = target.kind == "tag"
    AlertDialog(onDismissRequest = { if (!filing.busy) actions.closeEdit() },
        title = { Text(stringResource(R.string.filing_edit_named, target.name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(filing.editName, { filing.editName = it; filing.editProblem = null }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.filing_name)) }, singleLine = true)
                if (isTag) {
                    val parent = nativeTagTree(filing.tags).firstOrNull { it.tag.id == filing.editParentId }?.path
                        ?: stringResource(R.string.tag_top_level)
                    OutlinedButton({ filing.editParentPicker = true }, Modifier.fillMaxWidth(), enabled = !filing.busy) {
                        Text(stringResource(R.string.tag_under_value, parent))
                    }
                    Text(stringResource(R.string.tag_color), style = MaterialTheme.typography.labelLarge)
                    Palette(filing.editColor, !filing.busy) { filing.editColor = it; filing.editProblem = null }
                }
                if (target.kind == "field") Text(stringResource(R.string.filing_field_type_web), color = Tone.muted,
                    style = MaterialTheme.typography.bodySmall)
                if (nativeFilingShareKind(target.kind) != null) FilingDetailButtons(filing, target, actions.rules)
                problemText(filing.editProblem).takeIf { it.isNotBlank() }?.let { Text(it, color = Tone.danger) }
                TextButton({ actions.askDelete(target) }, enabled = !filing.busy) {
                    Text(stringResource(R.string.filing_delete_named, target.name), color = Tone.danger)
                }
            }
        },
        confirmButton = { TextButton(actions::saveEdit, enabled = !filing.busy) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(actions::closeEdit, enabled = !filing.busy) { Text(stringResource(R.string.cancel)) } })
}

@Composable
private fun TagParentDialog(rows: List<NativeTagRow>, selected: String, onChoose: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.tag_parent_title)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                item(key = "top") { ParentRow(stringResource(R.string.tag_top_level), null, 0, selected.isEmpty()) { onChoose("") } }
                items(rows, key = { it.tag.id }) { row ->
                    ParentRow(row.tag.name, row.tag.color, row.depth.coerceAtMost(4), row.tag.id == selected) { onChoose(row.tag.id) }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } })
}

@Composable
private fun ParentRow(label: String, color: String?, depth: Int, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = onClick)
        .background(if (selected) Tone.selected else Color.Transparent, RoundedCornerShape(8.dp))
        .padding(start = (12 + depth * 16).dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (color != null) { ColorDot(color); Spacer(Modifier.width(10.dp)) }
        Text(label, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable
private fun FilingDeleteDialog(target: NativeFilingTarget, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.filing_delete_title, target.name)) },
        text = { Text(stringResource(when (target.kind) {
            "tag" -> R.string.tag_delete_help
            "field" -> R.string.field_delete_help
            "path" -> R.string.storage_path_delete_help
            else -> R.string.filing_delete_help
        })) },
        confirmButton = { TextButton(onConfirm) { Text(stringResource(R.string.delete), color = Tone.danger) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } })
}
