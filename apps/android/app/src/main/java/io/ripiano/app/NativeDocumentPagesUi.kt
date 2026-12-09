package io.ripiano.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
    pages.confirmRestore?.let { version ->
        AlertDialog(onDismissRequest = { pages.confirmRestore = null },
            title = { Text(stringResource(R.string.versions_restore_title, version.number)) },
            text = { Text(stringResource(R.string.versions_restore_help)) },
            confirmButton = { TextButton({ actions.restore(version) }) { Text(stringResource(R.string.versions_make_current)) } },
            dismissButton = { TextButton({ pages.confirmRestore = null }) { Text(stringResource(R.string.cancel)) } })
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
