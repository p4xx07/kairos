package io.kairos.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.net.URLEncoder
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.UUID

/** A saved search ("saved view") from /api/saved-views, or one shared with this person via /api/shared-filing. */
internal data class NativeSavedView(
    val id: String, val name: String, val query: String = "", val dashboardPinned: Boolean = false,
    val tagId: String = "", val correspondentId: String = "", val documentTypeId: String = "",
    val copyStatus: String = "", val customFieldId: String = "", val customValue: String = "",
    val customMin: String = "", val customMax: String = "", val dateFrom: String = "", val dateTo: String = "",
    val owned: Boolean = true, val ownerName: String = "",
    /** For a view someone shared: "view" or "edit" (edit lets this person rename it). Empty for own views. */
    val level: String = "",
) {
    val usesCustomField: Boolean
        get() = customFieldId.isNotEmpty() || customValue.isNotBlank() || customMin.isNotBlank() || customMax.isNotBlank()

    /** Own views can be changed in full; a shared view with edit access can be renamed. */
    val canRename: Boolean get() = owned || level == "edit"

    companion object {
        fun fromJson(json: JSONObject, owned: Boolean = true): NativeSavedView? {
            val id = json.text("id")
            val name = json.text("name").trim()
            if (!isUuid(id) || name.isEmpty()) return null
            return NativeSavedView(id, name, json.text("query"), json.optBoolean("dashboard_pinned"),
                json.text("tag_id"), json.text("correspondent_id"), json.text("document_type_id"),
                json.text("copy_status"), json.text("custom_field_id"), json.text("custom_value"),
                json.text("custom_min"), json.text("custom_max"), json.text("date_from"), json.text("date_to"),
                owned, if (owned) "" else json.optJSONObject("owner")?.text("name").orEmpty(),
                if (owned) "" else json.text("level").takeIf { it in setOf("view", "edit") }.orEmpty())
        }

        /** Own views come under "views"; views others shared come under "saved_views" of /api/shared-filing. */
        fun list(json: JSONObject, key: String, owned: Boolean): List<NativeSavedView> = json.optJSONArray(key)?.let { array ->
            (0 until array.length()).mapNotNull { index -> array.optJSONObject(index)?.let { fromJson(it, owned) } }
        } ?: emptyList()
    }
}

/** What applying a saved view could not carry over into the native Library. */
internal enum class NativeSavedViewGap { OTHER_PERSON_FILING, INVALID }

internal data class NativeSavedViewApplication(
    val search: String, val filters: NativeLibraryFilters, val gaps: Set<NativeSavedViewGap>,
)

/**
 * Maps a saved view onto the native Library. Saved views have no sort order, so the current one stays.
 * Nothing is dropped silently: every filter left out is reported in [NativeSavedViewApplication.gaps].
 */
internal fun NativeSavedView.toLibrary(currentSort: String = ""): NativeSavedViewApplication {
    val gaps = mutableSetOf<NativeSavedViewGap>()
    fun filingId(value: String): String = when {
        value.isEmpty() -> ""
        // Someone else's sender, type, tag, or custom field cannot filter this person's own Library.
        !owned -> { gaps += NativeSavedViewGap.OTHER_PERSON_FILING; "" }
        !isUuid(value) -> { gaps += NativeSavedViewGap.INVALID; "" }
        else -> value
    }
    val tag = filingId(tagId)
    val sender = filingId(correspondentId)
    val type = filingId(documentTypeId)
    var field = filingId(customFieldId)
    var value = customValue.trim()
    var min = customMin.trim()
    var max = customMax.trim()
    if (field.isEmpty() && customFieldId.isEmpty() && listOf(value, min, max).any { it.isNotEmpty() }) gaps += NativeSavedViewGap.INVALID
    if (field.isNotEmpty() && ((value.isNotEmpty() && (min.isNotEmpty() || max.isNotEmpty())) ||
            listOf(value, min, max).any { it.length > 500 })) {
        gaps += NativeSavedViewGap.INVALID
        field = ""
    }
    if (field.isEmpty()) { value = ""; min = ""; max = "" }
    val copy = if (copyStatus in NativeLibraryFilters.COPY_STATUSES) copyStatus else { gaps += NativeSavedViewGap.INVALID; "" }
    var from = dateFrom.trim()
    var to = dateTo.trim()
    val start = parseIsoDate(from)
    val end = parseIsoDate(to)
    if ((from.isNotEmpty() && start == null) || (to.isNotEmpty() && end == null) ||
        (start != null && end != null && start.isAfter(end))) {
        gaps += NativeSavedViewGap.INVALID
        from = ""
        to = ""
    }
    val sort = if (currentSort in NativeLibraryFilters.SORTS) currentSort else ""
    return NativeSavedViewApplication(query.trim().take(200),
        NativeLibraryFilters(sort, from, to, copy, sender, type, tag, field, value, min, max), gaps)
}

/** The first few documents of a dashboard collection, with every stored filter it can use. */
internal fun nativeCollectionPath(view: NativeSavedView): String {
    val applied = view.toLibrary("newest")
    return nativeListPath("documents", applied.search, "", applied.filters) + "&preview=collection"
}

/** Body for "Save current filters as a view", or null when the name or filters are not valid. Sort is not stored. */
internal fun nativeSavedViewPayload(name: String, search: String, filters: NativeLibraryFilters): JSONObject? {
    val cleanName = name.trim()
    val query = search.trim()
    val selected = filters.normalized()
    if (cleanName.length !in 1..100 || query.length > 200 || !selected.valid()) return null
    fun orNull(value: String): Any = value.ifEmpty { JSONObject.NULL }
    return JSONObject().put("name", cleanName).put("query", query).put("copy_status", selected.copyStatus)
        .put("tag_id", orNull(selected.tagId)).put("correspondent_id", orNull(selected.correspondentId))
        .put("document_type_id", orNull(selected.documentTypeId))
        .put("date_from", orNull(selected.dateFrom)).put("date_to", orNull(selected.dateTo))
        .put("custom_field_id", orNull(selected.customFieldId)).put("custom_value", selected.customValue)
        .put("custom_min", selected.customMin).put("custom_max", selected.customMax)
}

/** Detail route for pinning, changing, or deleting one of the person's own saved views. */
internal fun nativeSavedViewPath(view: NativeSavedView): String {
    require(view.owned && isUuid(view.id)) { "Only your own saved searches can be changed" }
    return "/api/saved-views/${view.id}"
}

/** Rename request: own views through /api/saved-views, shared views with edit access through /api/shared-filing. */
internal fun nativeSavedViewRename(view: NativeSavedView, name: String): Pair<String, JSONObject>? {
    val clean = name.trim()
    if (clean.length !in 1..100 || !isUuid(view.id) || !view.canRename) return null
    val path = if (view.owned) nativeSavedViewPath(view) else "/api/shared-filing/saved_view/${view.id}"
    return path to JSONObject().put("name", clean)
}

/** "Update with current filters": the full filter set replaces the stored one; the name and pin stay. */
internal fun nativeSavedViewUpdate(view: NativeSavedView, search: String, filters: NativeLibraryFilters): JSONObject? {
    if (!view.owned) return null
    return nativeSavedViewPayload(view.name, search, filters)?.apply { remove("name") }
}

/** People and groups with access to one of the person's own saved views (/api/object-access/saved_view/<id>). */
internal fun nativeSavedViewAccessPath(view: NativeSavedView, grantId: String = ""): String {
    require(view.owned && isUuid(view.id)) { "Only your own saved searches can be shared" }
    require(grantId.isEmpty() || isUuid(grantId)) { "Invalid access" }
    return "/api/object-access/saved_view/${view.id}" + if (grantId.isNotEmpty()) "/$grantId" else ""
}

/** The server keeps at most six collections on the dashboard. */
internal const val NATIVE_DASHBOARD_LIMIT = 6

private fun isUuid(value: String) = try {
    UUID.fromString(value).toString().equals(value, ignoreCase = true)
} catch (_: IllegalArgumentException) {
    false
}

private fun parseIsoDate(value: String): LocalDate? = if (value.isEmpty()) null else try {
    LocalDate.parse(value)
} catch (_: DateTimeParseException) {
    null
}

@Composable
internal fun SavedViewsScreen(
    state: NativeState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onApply: (NativeSavedView) -> Unit,
    onSave: () -> Unit,
    onPin: (NativeSavedView, Boolean) -> Unit,
    onDelete: (NativeSavedView) -> Unit,
    work: NativeLibraryWork,
) {
    val pinnedCount = state.savedViews.count { it.dashboardPinned }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onBack) { Text(stringResource(R.string.back)) }
        Text(stringResource(R.string.saved_views), style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.saved_views_intro), color = Tone.muted)

        Text(stringResource(R.string.saved_view_save_heading), style = MaterialTheme.typography.titleMedium)
        Text(savedViewSummary(state.appliedSearch, state.libraryFilters.let {
            NativeSavedView("", "", "", false, it.tagId, it.correspondentId, it.documentTypeId, it.copyStatus,
                it.customFieldId, it.customValue, it.customMin, it.customMax, it.dateFrom, it.dateTo)
        }), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
        if (state.libraryFilters.sort.isNotEmpty()) Text(stringResource(R.string.saved_view_sort_not_saved),
            style = MaterialTheme.typography.bodySmall, color = Tone.muted)
        OutlinedTextField(state.savedViewName, { if (it.length <= 100) state.savedViewName = it }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.saved_view_name)) }, singleLine = true)
        Button(onSave, Modifier.fillMaxWidth(),
            enabled = !state.savedViewBusy && state.savedViewName.trim().isNotEmpty()) {
            Text(stringResource(R.string.saved_view_save))
        }

        Text(stringResource(R.string.saved_views_yours), style = MaterialTheme.typography.titleMedium)
        if (state.savedViewsLoading) Text(stringResource(R.string.loading))
        if (state.savedViewsError.isNotBlank()) Row {
            Text(state.savedViewsError, Modifier.weight(1f), color = Tone.danger)
            TextButton(onRetry) { Text(stringResource(R.string.retry)) }
        }
        if (!state.savedViewsLoading && state.savedViewsError.isBlank() && state.savedViews.isEmpty())
            Text(stringResource(R.string.saved_views_empty), color = Tone.muted)
        state.savedViews.forEach { view ->
            SavedViewCard(view, state.savedViewBusy, onApply) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (view.dashboardPinned) TextButton({ onPin(view, false) }, enabled = !state.savedViewBusy) {
                        Text(stringResource(R.string.saved_view_unpin))
                    } else if (pinnedCount < NATIVE_DASHBOARD_LIMIT) TextButton({ onPin(view, true) },
                        enabled = !state.savedViewBusy) { Text(stringResource(R.string.saved_view_pin)) }
                    SavedViewAction(R.string.saved_view_rename, view, !state.savedViewBusy) { work.openEdit(view, "rename") }
                    SavedViewAction(R.string.saved_view_update, view, !state.savedViewBusy) { work.openEdit(view, "update") }
                    SavedViewAction(R.string.saved_view_share, view, !state.savedViewBusy) { work.openEdit(view, "share") }
                    TextButton({ state.confirmDeleteView = view }, enabled = !state.savedViewBusy) {
                        Text(stringResource(R.string.delete))
                    }
                }
            }
        }

        if (state.sharedSavedViews.isNotEmpty() || state.sharedSavedViewsError.isNotBlank()) {
            Text(stringResource(R.string.saved_views_shared), style = MaterialTheme.typography.titleMedium)
            if (state.sharedSavedViewsError.isNotBlank()) Text(state.sharedSavedViewsError, color = Tone.danger)
            state.sharedSavedViews.forEach { view ->
                SavedViewCard(view, state.savedViewBusy, onApply) {
                    if (view.canRename) SavedViewAction(R.string.saved_view_rename, view, !state.savedViewBusy) {
                        work.openEdit(view, "rename")
                    }
                }
            }
        }
    }
    state.libraryWork.edit?.let { SavedViewEditDialog(it, state, work) }
    state.confirmDeleteView?.let { view ->
        AlertDialog(onDismissRequest = { state.confirmDeleteView = null },
            title = { Text(stringResource(R.string.saved_view_delete_title, view.name)) },
            text = { Text(stringResource(R.string.saved_view_delete_help)) },
            confirmButton = { TextButton({ state.confirmDeleteView = null; onDelete(view) }) {
                Text(stringResource(R.string.delete))
            } },
            dismissButton = { TextButton({ state.confirmDeleteView = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
private fun SavedViewCard(
    view: NativeSavedView, busy: Boolean, onApply: (NativeSavedView) -> Unit, actions: @Composable () -> Unit,
) {
    val applyLabel = stringResource(R.string.saved_view_apply, view.name)
    Card(onClick = { onApply(view) }, enabled = !busy, modifier = Modifier.fillMaxWidth()
        .semantics { onClick(label = applyLabel) { onApply(view); true } },
        shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Tone.card)) {
        Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(view.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (!view.owned && view.ownerName.isNotBlank()) Text(stringResource(R.string.saved_view_shared_by, view.ownerName),
                style = MaterialTheme.typography.bodySmall, color = Tone.muted)
            Text(savedViewSummary(view.query, view), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
            if (view.dashboardPinned && view.owned) Text(stringResource(R.string.saved_view_on_overview),
                style = MaterialTheme.typography.bodySmall, color = Tone.accent)
            if (!view.owned && (view.tagId.isNotEmpty() || view.correspondentId.isNotEmpty() ||
                    view.documentTypeId.isNotEmpty() || view.customFieldId.isNotEmpty()))
                Text(stringResource(R.string.saved_view_gap_shared_filing), style = MaterialTheme.typography.bodySmall,
                    color = Tone.danger)
            actions()
        }
    }
}

/** A text action on a saved search card; the screen reader hears which search it changes. */
@Composable
private fun SavedViewAction(label: Int, view: NativeSavedView, enabled: Boolean, onClick: () -> Unit) {
    val text = stringResource(label)
    val description = stringResource(R.string.saved_view_action_for, text, view.name)
    TextButton(onClick, Modifier.semantics { contentDescription = description }, enabled = enabled) { Text(text) }
}

@Composable
private fun savedViewSummary(query: String, view: NativeSavedView): String {
    val parts = mutableListOf<String>()
    if (query.isNotBlank()) parts += stringResource(R.string.saved_view_summary_search, query.trim())
    when (view.copyStatus) {
        "paper" -> parts += stringResource(R.string.library_copy_paper)
        "virtual" -> parts += stringResource(R.string.library_copy_digital)
        "missing" -> parts += stringResource(R.string.library_copy_missing)
    }
    if (view.correspondentId.isNotEmpty()) parts += stringResource(R.string.library_sender)
    if (view.documentTypeId.isNotEmpty()) parts += stringResource(R.string.library_type)
    if (view.tagId.isNotEmpty()) parts += stringResource(R.string.library_tag)
    if (view.customFieldId.isNotEmpty()) parts += stringResource(R.string.library_custom_field)
    if (view.dateFrom.isNotEmpty() || view.dateTo.isNotEmpty())
        parts += stringResource(R.string.saved_view_summary_dates, view.dateFrom.ifEmpty { "…" }, view.dateTo.ifEmpty { "…" })
    return if (parts.isEmpty()) stringResource(R.string.saved_view_summary_everything) else parts.joinToString(" · ")
}
