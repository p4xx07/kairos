package io.ripiano.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp

@Composable
private fun PagesCard(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Tone.card)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun Messages(error: String, notice: String) {
    if (error.isNotBlank()) Text(error, color = Tone.danger)
    if (notice.isNotBlank()) Text(notice, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = Tone.accent)
}

/** A labelled icon-sized text button: 48dp target, screen reader label from [label]. */
@Composable
private fun PageAction(symbol: String, label: String, enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick, Modifier.size(48.dp).semantics { contentDescription = label }, enabled = enabled) { Text(symbol) }
}

/** Owner only: page thumbnails with rotate/remove/reorder, split into documents, and the version history. */
@Composable
internal fun PagesSection(document: NativeDocument, extras: NativeExtrasState, actions: NativePagesActions) {
    if (document.access != "owner") return
    if (document.trashedAt.isNotBlank()) {
        Text(stringResource(R.string.sharing_trashed), color = Tone.muted)
        return
    }
    val pages = extras.pages
    Text(stringResource(R.string.pages_intro), color = Tone.muted)
    Messages(pages.error, pages.notice)
    if (pages.created.isNotEmpty()) pages.created.forEach { item ->
        OutlinedButton({ actions.openCreated(item.id) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.pages_open_created, item.title))
        }
    }
    if (!pages.loaded) {
        if (pages.loading) CircularProgressIndicator()
        else if (pages.error.isNotBlank()) TextButton({ actions.load() }) { Text(stringResource(R.string.retry)) }
        return
    }
    if (document.isSplitSource) Text(stringResource(R.string.pages_split_source), color = Tone.muted)
    else if (!actions.ready(document)) {
        Text(stringResource(if (actions.editable(document)) R.string.pages_not_ready_editable else R.string.pages_not_ready), color = Tone.muted)
        if (pages.info == null) TextButton({ actions.load() }, enabled = !pages.loading) { Text(stringResource(R.string.pages_reload)) }
    } else if (pages.info == null) {
        TextButton({ actions.load() }, Modifier.heightIn(min = 48.dp), enabled = !pages.loading) { Text(stringResource(R.string.pages_reload)) }
    }
    pages.info?.let { info -> PageTools(document, info, pages, actions) }
    pages.versions?.let { VersionsCard(document, it, pages, actions) }
}

@Composable
private fun PageTools(document: NativeDocument, info: NativePageInfo, pages: NativePagesState, actions: NativePagesActions) {
    PagesCard(stringResource(R.string.pages_title)) {
        Text(pluralStringResource(R.plurals.pages_count, info.count, info.count) +
            if (info.source == "searchable") stringResource(R.string.pages_uses_searchable) else "")
        if (info.signed) Card(colors = CardDefaults.cardColors(containerColor = Tone.warningContainer)) {
            Column(Modifier.padding(12.dp)) {
                Text(stringResource(R.string.pages_signed_warning))
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(pages.acceptSignature, role = Role.Checkbox) { pages.acceptSignature = it },
                    verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(pages.acceptSignature, onCheckedChange = null)
                    Text(stringResource(R.string.pages_accept_signature), Modifier.padding(start = 8.dp))
                }
            }
        }
        val list = pages.pages
        list.take(pages.shown).forEachIndexed { position, item ->
            PageCard(document, info, item, position, list.size, pages, actions)
        }
        if (list.size > pages.shown) OutlinedButton({ pages.shown += NATIVE_PAGES_STEP }, Modifier.heightIn(min = 48.dp)) {
            Text(pluralStringResource(R.plurals.pages_show_more, list.size - pages.shown, list.size - pages.shown))
        }
        val changed = nativePagesChanged(list)
        val kept = list.count { !it.removed }
        val groups = nativeSplitGroups(list, pages.splitAfter).size
        if (kept == 0) Text(stringResource(R.string.pages_keep_one), color = Tone.danger)
        Button(actions::saveVersion, Modifier.fillMaxWidth().heightIn(min = 48.dp),
            enabled = !pages.busy && changed && kept > 0 && (!info.signed || pages.acceptSignature)) {
            Text(stringResource(R.string.pages_save_version))
        }
        OutlinedButton(actions::split, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !pages.busy && groups >= 2) {
            Text(if (groups < 2) stringResource(R.string.pages_split) else pluralStringResource(R.plurals.pages_split_count, groups, groups))
        }
        if (changed || pages.splitAfter.isNotEmpty()) TextButton(actions::undo, Modifier.heightIn(min = 48.dp), enabled = !pages.busy) {
            Text(stringResource(R.string.pages_undo))
        }
    }
}

@Composable
private fun PageCard(document: NativeDocument, info: NativePageInfo, item: NativePageItem, position: Int, total: Int,
                     pages: NativePagesState, actions: NativePagesActions) {
    val number = item.index + 1
    LaunchedEffect(document.id, info.versionNumber, item.index) { actions.thumbnail(item.index) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(96.dp), contentAlignment = Alignment.Center) {
            val bitmap = pages.thumbnails[item.index]
            when {
                bitmap != null -> Image(bitmap, stringResource(R.string.document_page, number),
                    Modifier.size(96.dp).rotate(item.rotation.toFloat()), contentScale = ContentScale.Fit,
                    alpha = if (item.removed) 0.35f else 1f)
                item.index in pages.thumbnailFailed -> Text(stringResource(R.string.pages_preview_unavailable),
                    style = MaterialTheme.typography.bodySmall, color = Tone.muted)
                else -> CircularProgressIndicator(Modifier.size(24.dp))
            }
        }
        Column(Modifier.weight(1f)) {
            Text(stringResource(if (item.removed) R.string.pages_label_removed else R.string.pages_label, number),
                fontWeight = FontWeight.SemiBold, color = if (item.removed) Tone.muted else Tone.ink)
            FlowRow {
                val enabled = !pages.busy
                PageAction("⟲", stringResource(R.string.pages_rotate_left, number), enabled && !item.removed) { actions.rotate(position, false) }
                PageAction("⟳", stringResource(R.string.pages_rotate_right, number), enabled && !item.removed) { actions.rotate(position, true) }
                PageAction("↑", stringResource(R.string.pages_move_earlier, number), enabled && position > 0) { actions.move(position, -1) }
                PageAction("↓", stringResource(R.string.pages_move_later, number), enabled && position < total - 1) { actions.move(position, 1) }
                PageAction(if (item.removed) "↺" else "✕",
                    stringResource(if (item.removed) R.string.pages_keep_page else R.string.pages_remove_page, number), enabled) {
                    actions.toggleRemoved(position)
                }
            }
            if (position < total - 1) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(position in pages.splitAfter, enabled = !pages.busy, role = Role.Checkbox) { actions.toggleSplit(position) },
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(position in pages.splitAfter, onCheckedChange = null, enabled = !pages.busy)
                Text(stringResource(R.string.pages_split_after, number), Modifier.padding(start = 8.dp),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun VersionsCard(document: NativeDocument, versions: NativeVersions, pages: NativePagesState, actions: NativePagesActions) {
    val editable = actions.editable(document)
    PagesCard(stringResource(R.string.versions_title)) {
        versions.current?.let { current ->
            Text(stringResource(R.string.versions_current, current.number), fontWeight = FontWeight.SemiBold)
            Text(listOf(current.note, nativeShortTime(current.createdAt), nativeFileSize(current.size)).filter { it.isNotBlank() }
                .joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
        }
        versions.older.forEach { version ->
            Column {
                Text(stringResource(R.string.versions_number, version.number), fontWeight = FontWeight.SemiBold)
                Text(listOf(version.note, nativeShortTime(version.createdAt), nativeFileSize(version.size)).filter { it.isNotBlank() }
                    .joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (nativeVersionPreviewable(version)) {
                        val previewLabel = stringResource(R.string.versions_preview_label, version.number)
                        TextButton({ actions.previewVersion(version) },
                            Modifier.heightIn(min = 48.dp).semantics { contentDescription = previewLabel },
                            enabled = !pages.busy) { Text(stringResource(R.string.versions_preview)) }
                    }
                    val saveLabel = stringResource(R.string.versions_save_label, version.number)
                    TextButton({ actions.saveOlder(version) }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = saveLabel },
                        enabled = !pages.busy) { Text(stringResource(R.string.versions_save)) }
                    val restoreLabel = stringResource(R.string.versions_make_current_label, version.number)
                    TextButton({ pages.confirmRestore = version }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = restoreLabel },
                        enabled = !pages.busy && editable) { Text(stringResource(R.string.versions_make_current)) }
                }
            }
        }
        OutlinedButton(actions::pickVersion, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !pages.busy && editable) {
            Text(stringResource(R.string.versions_upload))
        }
        if (pages.busy) CircularProgressIndicator()
    }
    if (editable) ExistingSourceCard(document, pages, actions)
    pages.preview?.let { VersionPreviewDialog(it, actions) }
    pages.confirmRestore?.let { version ->
        AlertDialog(onDismissRequest = { pages.confirmRestore = null },
            title = { Text(stringResource(R.string.versions_restore_title, version.number)) },
            text = { Text(stringResource(R.string.versions_restore_help)) },
            confirmButton = { TextButton({ actions.restore(version) }) { Text(stringResource(R.string.versions_make_current)) } },
            dismissButton = { TextButton({ pages.confirmRestore = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

/** Use another of the owner's ready documents as this document's new file (the PWA's source picker). */
@Composable
private fun ExistingSourceCard(document: NativeDocument, pages: NativePagesState, actions: NativePagesActions) {
    PagesCard(stringResource(R.string.versions_existing_title)) {
        Text(stringResource(R.string.versions_existing_intro), color = Tone.muted, style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(pages.sourceQuery, {
            pages.sourceQuery = it.take(200); pages.sourceSearched = false; pages.sourceResults = emptyList(); pages.sourceChoice = null
        }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.versions_source_search)) },
            placeholder = { Text(stringResource(R.string.versions_source_hint)) }, singleLine = true, enabled = !pages.busy,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { actions.searchSources() }))
        OutlinedButton(actions::searchSources, Modifier.heightIn(min = 48.dp),
            enabled = !pages.busy && !pages.sourceSearching && pages.sourceQuery.trim().length >= 2) {
            Text(stringResource(R.string.search))
        }
        if (pages.sourceError.isNotBlank()) Text(pages.sourceError, color = Tone.danger)
        if (pages.sourceSearching) Text(stringResource(R.string.versions_source_searching),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = Tone.muted)
        if (pages.sourceSearched && pages.sourceResults.isEmpty()) Text(stringResource(
            if (pages.sourceHasMore) R.string.versions_source_none_more else R.string.versions_source_none))
        if (pages.sourceResults.isNotEmpty()) {
            Text(stringResource(R.string.versions_source_choose), style = MaterialTheme.typography.titleSmall)
            Column(Modifier.selectableGroup()) {
                pages.sourceResults.forEach { item ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(pages.sourceChoice?.id == item.id,
                        enabled = !pages.busy, role = Role.RadioButton) { pages.sourceChoice = item },
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = pages.sourceChoice?.id == item.id, onClick = null)
                        Column(Modifier.padding(start = 8.dp).weight(1f)) {
                            Text(item.title.ifBlank { stringResource(R.string.bulk_merge_unnamed) }, fontWeight = FontWeight.SemiBold)
                            if (item.originalName.isNotBlank() || item.versionNumber > 0) Text(
                                stringResource(R.string.versions_source_version, item.originalName, item.versionNumber),
                                style = MaterialTheme.typography.bodySmall, color = Tone.muted)
                        }
                    }
                }
            }
            if (pages.sourceHasMore) Text(stringResource(R.string.versions_source_first), style = MaterialTheme.typography.bodySmall,
                color = Tone.muted)
        }
        Button(actions::useExisting, Modifier.heightIn(min = 48.dp), enabled = !pages.busy && pages.sourceChoice != null &&
            actions.editable(document)) { Text(stringResource(R.string.versions_use_existing)) }
    }
}

/** An older version drawn by the native previewer, page by page, in a full-screen dialog. */
@Composable
private fun VersionPreviewDialog(preview: NativeVersionPreview, actions: NativePagesActions) {
    Dialog(onDismissRequest = { actions.closePreview() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Tone.background) {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.versions_preview_title, preview.version.number), Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    TextButton({ actions.closePreview() }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.close)) }
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val bitmap = preview.bitmap
                    when {
                        preview.error.isNotBlank() -> Text(preview.error, color = Tone.danger)
                        bitmap != null -> {
                            val alt = stringResource(R.string.versions_preview_alt, preview.version.number, preview.page + 1,
                                preview.pageCount)
                            Image(bitmap, alt, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        }
                        else -> CircularProgressIndicator()
                    }
                }
                if (preview.pageCount > 1) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ actions.previewStep(-1) }, Modifier.heightIn(min = 48.dp),
                        enabled = !preview.busy && preview.page > 0) { Text(stringResource(R.string.previous_page)) }
                    Text(stringResource(R.string.versions_preview_page, preview.page + 1, preview.pageCount),
                        Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, textAlign = TextAlign.Center)
                    TextButton({ actions.previewStep(1) }, Modifier.heightIn(min = 48.dp),
                        enabled = !preview.busy && preview.page < preview.pageCount - 1) { Text(stringResource(R.string.next_page)) }
                }
                OutlinedButton({ actions.saveOlder(preview.version) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.versions_save_label, preview.version.number))
                }
            }
        }
    }
}

/** Owner only: documents linked to this one (the link shows on both), with search to add more. */
@Composable
internal fun RelatedSection(document: NativeDocument, extras: NativeExtrasState, actions: NativePagesActions) {
    if (document.access != "owner") return
    if (document.trashedAt.isNotBlank()) {
        Text(stringResource(R.string.sharing_trashed), color = Tone.muted)
        return
    }
    val links = extras.links
    PagesCard(stringResource(R.string.related_title)) {
        Text(stringResource(R.string.related_intro), color = Tone.muted, style = MaterialTheme.typography.bodySmall)
        Messages(links.error, links.notice)
        if (!links.loaded) {
            if (links.loading) CircularProgressIndicator()
            else TextButton(actions::loadLinks) { Text(stringResource(R.string.retry)) }
        } else {
            if (links.links.isEmpty()) Text(stringResource(R.string.related_empty))
            links.links.forEach { item ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ actions.openCreated(item.id) }, Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Text(item.title.ifBlank { stringResource(R.string.bulk_merge_unnamed) }, Modifier.fillMaxWidth())
                    }
                    val label = stringResource(R.string.related_unlink_label, item.title)
                    TextButton({ links.confirmUnlink = item }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = label },
                        enabled = !links.busy) { Text(stringResource(R.string.related_unlink), color = Tone.danger) }
                }
            }
        }
        OutlinedTextField(links.query, { links.query = it.take(200); links.searched = false; links.results = emptyList() },
            Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.related_find)) },
            placeholder = { Text(stringResource(R.string.related_search_hint)) }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { actions.searchLinks() }))
        OutlinedButton(actions::searchLinks, Modifier.heightIn(min = 48.dp), enabled = !links.busy && links.query.trim().length >= 2) {
            Text(stringResource(R.string.search))
        }
        val candidates = nativeLinkCandidates(links.results, document.id, links.links)
        if (links.searched && candidates.isEmpty()) Text(stringResource(R.string.related_no_results))
        candidates.forEach { item ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(item.title, Modifier.weight(1f))
                val label = stringResource(R.string.related_link_label, item.title)
                OutlinedButton({ actions.link(item) }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = label },
                    enabled = !links.busy) { Text(stringResource(R.string.related_link)) }
            }
        }
    }
    links.confirmUnlink?.let { item ->
        AlertDialog(onDismissRequest = { links.confirmUnlink = null },
            title = { Text(stringResource(R.string.related_unlink_title, item.title)) },
            text = { Text(stringResource(R.string.related_unlink_help)) },
            confirmButton = { TextButton({ actions.unlink(item) }) { Text(stringResource(R.string.related_unlink)) } },
            dismissButton = { TextButton({ links.confirmUnlink = null }) { Text(stringResource(R.string.cancel)) } })
    }
}
