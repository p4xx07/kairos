package io.kairos.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.text.NumberFormat
import java.util.Locale

internal data class NativeCount(val name: String, val count: Int)

/** Something on the Overview that needs the person; [view] is the native list that shows it, if there is one. */
internal data class NativeAttention(val kind: String, val count: Int, val view: String?)

/** /api/overview: archive totals, things that need attention, and simple charts. */
internal data class NativeOverview(
    val total: Int = 0, val bytes: Long = 0, val needsAction: Int = 0, val overdue: Int = 0,
    val waiting: Int = 0, val pending: Int? = null, val processing: Int? = null,
    val failed: Int = 0, val warnings: Int = 0, val duplicates: Int = 0, val untagged: Int = 0,
    val monthly: List<NativeCount> = emptyList(), val byType: List<NativeCount> = emptyList(),
    val topTags: List<NativeCount> = emptyList(), val bySource: List<NativeCount> = emptyList(),
    val backupStatus: String = "", val backupAt: String = "", val archiveOwner: Boolean = false,
    val mailboxes: Int = 0, val mailboxesWithErrors: Int = 0, val workflowsEnabled: Int = 0, val workflowsFailed: Int = 0,
    val processingProblem: String = "", val maintenanceDown: Boolean = false,
    val recent: List<NativeDocument> = emptyList(),
) {
    /** Queued plus being processed, the same count as Background jobs; older servers only send `waiting`. */
    val inProgress: Int get() = if (pending != null && processing != null && pending + processing > 0) pending + processing else waiting

    fun attention(): List<NativeAttention> = listOf(
        NativeAttention("failed", failed, "exceptions"),
        NativeAttention("warnings", warnings, "exceptions"),
        NativeAttention("overdue", overdue, "actions"),
        NativeAttention("duplicates", duplicates, "exceptions"),
        NativeAttention("mailboxes", mailboxesWithErrors, null),
        NativeAttention("workflows", workflowsFailed, null),
    ).filter { it.count > 0 }

    val needsLook: Boolean get() = attention().isNotEmpty() || processingProblem.isNotEmpty() || maintenanceDown

    companion object {
        private fun counts(json: JSONObject, key: String): List<NativeCount> = json.optJSONArray(key)?.let { array ->
            (0 until array.length()).mapNotNull { index ->
                array.optJSONObject(index)?.let { row ->
                    val name = row.text("name").ifEmpty { row.text("month") }
                    if (name.isEmpty()) null else NativeCount(name, row.optInt("count").coerceAtLeast(0))
                }
            }
        } ?: emptyList()

        private fun JSONObject.count(key: String): Int = optInt(key).coerceAtLeast(0)
        private fun JSONObject.countOrNull(key: String): Int? = if (has(key) && !isNull(key)) count(key) else null

        fun fromJson(json: JSONObject): NativeOverview {
            val documents = json.optJSONObject("documents") ?: JSONObject()
            val health = json.optJSONObject("health") ?: JSONObject()
            val backup = health.optJSONObject("backup")
            val mailboxes = health.optJSONObject("mailboxes") ?: JSONObject()
            val workflows = health.optJSONObject("workflows") ?: JSONObject()
            val sources = json.optJSONObject("by_source")
            val maintenance = health.optJSONObject("maintenance_worker")
            return NativeOverview(
                documents.count("total"), documents.optLong("bytes").coerceAtLeast(0), documents.count("needs_action"),
                documents.count("overdue"), documents.count("waiting"), documents.countOrNull("pending"),
                documents.countOrNull("processing"), documents.count("failed"), documents.count("warnings"),
                documents.count("duplicates"), documents.count("untagged"),
                counts(json, "monthly"), counts(json, "by_type"), counts(json, "top_tags"),
                sources?.keys()?.asSequence()?.map { NativeCount(it, sources.optInt(it).coerceAtLeast(0)) }
                    ?.sortedWith(compareByDescending<NativeCount> { it.count }.thenBy { it.name })?.toList() ?: emptyList(),
                backup?.text("status").orEmpty(), backup?.text("at").orEmpty(),
                // Only the archive owner gets queue depths and the maintenance worker state.
                health.optJSONObject("queues") != null || maintenance != null,
                mailboxes.count("total"), mailboxes.count("with_errors"),
                workflows.count("enabled"), workflows.count("failed_last_week"),
                health.optJSONObject("processing")?.text("problem").orEmpty(),
                maintenance != null && !maintenance.optBoolean("running", true),
                json.optJSONArray("recent")?.let { rows ->
                    (0 until minOf(rows.length(), 5)).mapNotNull { rows.optJSONObject(it)?.let(NativeDocument::fromJson) }
                }.orEmpty(),
            )
        }
    }
}

/** The total and first three documents of a dashboard collection. */
internal data class NativeCollectionPreview(val total: Int, val documents: List<NativeDocument>) {
    companion object {
        fun fromJson(json: JSONObject): NativeCollectionPreview {
            val page = NativePage.fromJson(json)
            val total = json.optJSONObject("counts")?.optInt("total", page.documents.size) ?: page.documents.size
            return NativeCollectionPreview(total.coerceAtLeast(0), page.documents.take(3))
        }
    }
}

internal fun nativeSize(bytes: Long, locale: Locale = Locale.getDefault()): String = when {
    bytes >= 1024L * 1024 * 1024 -> String.format(locale, "%.1f GB", bytes / (1024.0 * 1024 * 1024))
    bytes >= 1024L * 1024 -> String.format(locale, "%.0f MB", bytes / (1024.0 * 1024))
    else -> "${(bytes / 1024.0).toLong().coerceAtLeast(0)} KB"
}

/** "2026-03" → a short month name such as "Mar"; anything else is shown as it came. */
internal fun nativeMonthLabel(value: String, locale: Locale = Locale.getDefault()): String = try {
    YearMonth.parse(value).format(DateTimeFormatter.ofPattern("MMM", locale))
} catch (_: DateTimeParseException) {
    value
}

private val muted: Color @Composable @ReadOnlyComposable get() = Tone.muted
private val danger: Color @Composable @ReadOnlyComposable get() = Tone.danger
private val accent: Color @Composable @ReadOnlyComposable get() = Tone.accent

@Composable
internal fun OverviewScreen(
    state: NativeState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpenList: (String) -> Unit,
    onSearch: (String) -> Unit,
    onOpenCollection: (NativeSavedView) -> Unit,
    onOpenDocument: (String) -> Unit,
    onManageSaved: () -> Unit,
    onAutomatic: (String, Int) -> Unit = { _, _ -> },
    onCreateCollection: () -> Unit = {},
    onPinCollection: (NativeSavedView) -> Unit = {},
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onBack) { Text(stringResource(R.string.back)) }
            Box(Modifier.weight(1f))
            TextButton(onRefresh, enabled = !state.overviewLoading) { Text(stringResource(R.string.refresh)) }
        }
        Text(stringResource(R.string.overview), style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
        Text(stringResource(R.string.overview_intro), color = muted)

        var query by remember(state) { mutableStateOf("") }
        OutlinedTextField(query, { query = it.take(200) }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.search_documents)) }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch(query) }),
            trailingIcon = { TextButton({ onSearch(query) }) { Text(stringResource(R.string.search)) } })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ onSearch("") }, Modifier.weight(1f)) { Text(stringResource(R.string.overview_all)) }
            OutlinedButton({ onSearch("is:untagged") }, Modifier.weight(1f)) { Text(stringResource(R.string.overview_unfiled)) }
        }
        AutomaticCollections(state, onAutomatic, onOpenDocument)
        val recent = state.overview?.recent.orEmpty()
        if (recent.isNotEmpty()) {
            Text(stringResource(R.string.overview_recent), style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() })
            Column {
                recent.forEach { doc ->
                    TextButton({ onOpenDocument(doc.id) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(doc.title, Modifier.fillMaxWidth(), maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Collections(state, onOpenCollection, onOpenDocument, onManageSaved, onRefresh)
        AddCollectionCard(state, onCreateCollection, onPinCollection)

        if (state.overviewLoading && state.overview == null) Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator()
            Text(stringResource(R.string.loading))
        }
        if (state.overviewError.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(state.overviewError, Modifier.weight(1f), color = danger)
            TextButton(onRefresh) { Text(stringResource(R.string.retry)) }
        }
        state.overview?.let { data ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Tile(Modifier.weight(1f), formatCount(data.total), stringResource(R.string.overview_tile_documents)) {
                    onOpenList("documents")
                }
                Tile(Modifier.weight(1f), nativeSize(data.bytes), stringResource(R.string.overview_tile_originals))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Tile(Modifier.weight(1f), formatCount(data.needsAction), stringResource(R.string.overview_tile_need_action)) {
                    onOpenList("actions")
                }
                Tile(Modifier.weight(1f), formatCount(data.inProgress), stringResource(R.string.overview_tile_processing),
                    if (data.pending != null && data.processing != null && data.pending + data.processing > 0)
                        stringResource(R.string.overview_tile_processing_detail, formatCount(data.pending), formatCount(data.processing)) else "")
            }
            Attention(data, onOpenList) { onSearch("is:untagged") }
            Monthly(data.monthly)
            Ranked(stringResource(R.string.overview_types), data.byType)
            Ranked(stringResource(R.string.overview_tags), data.topTags)
            val sourceNames = mapOf("web" to "Web", "android" to "Android", "telegram" to "Telegram",
                "folder" to stringResource(R.string.overview_source_folder), "email" to stringResource(R.string.overview_source_email),
                "s3" to stringResource(R.string.overview_source_s3), "webdav" to "WebDAV", "gdrive" to "Google Drive",
                "onedrive" to "OneDrive", "dropbox" to "Dropbox", "agent" to stringResource(R.string.agent_source))
            Ranked(stringResource(R.string.overview_sources), data.bySource.map { it.copy(name = sourceNames[it.name] ?: it.name) })
        }
    }
}

@Composable
private fun Collections(
    state: NativeState, onOpen: (NativeSavedView) -> Unit, onOpenDocument: (String) -> Unit,
    onManage: () -> Unit, onRetry: () -> Unit,
) {
    val pinned = state.savedViews.filter { it.dashboardPinned }
    Text(stringResource(R.string.overview_collections), style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
    if (state.savedViewsLoading && pinned.isEmpty()) Text(stringResource(R.string.loading), color = muted)
    else if (state.savedViewsError.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
        Text(state.savedViewsError, Modifier.weight(1f), color = danger)
        TextButton(onRetry) { Text(stringResource(R.string.retry)) }
    } else if (pinned.isEmpty()) Text(stringResource(R.string.overview_collections_empty), color = muted)
    pinned.forEach { view ->
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Tone.card)) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                TextButton({ onOpen(view) }, Modifier.fillMaxWidth()) {
                    Text(view.name, Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold)
                }
                val preview = state.collectionPreviews[view.id]
                when {
                    preview == null -> Text(stringResource(R.string.loading), Modifier.padding(horizontal = 12.dp), color = muted)
                    preview.isFailure -> Text(preview.exceptionOrNull()?.message?.ifBlank { null }
                        ?: stringResource(R.string.overview_collection_failed),
                        Modifier.padding(horizontal = 12.dp), color = danger)
                    else -> {
                        val result = preview.getOrThrow()
                        Text(pluralStringResource(R.plurals.overview_collection_count, result.total, result.total),
                            Modifier.padding(horizontal = 12.dp), color = muted, style = MaterialTheme.typography.bodySmall)
                        if (result.documents.isEmpty()) Text(stringResource(R.string.overview_collection_no_matches),
                            Modifier.padding(horizontal = 12.dp, vertical = 6.dp), color = muted)
                        result.documents.forEach { document ->
                            TextButton({ onOpenDocument(document.id) }, Modifier.fillMaxWidth()) {
                                Text(document.title, Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
                TextButton({ onOpen(view) }) { Text(stringResource(R.string.overview_open_all)) }
            }
        }
    }
    OutlinedButton(onManage, Modifier.fillMaxWidth()) { Text(stringResource(R.string.overview_manage_saved)) }
}

@Composable
private fun Tile(modifier: Modifier, value: String, label: String, detail: String = "", onClick: (() -> Unit)? = null) {
    val content: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().heightIn(min = 88.dp).padding(14.dp)) {
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(label, color = muted)
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, color = muted)
        }
    }
    val colors = CardDefaults.cardColors(containerColor = Tone.card)
    if (onClick != null) Card(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(18.dp), colors = colors) { content() }
    else Card(modifier = modifier, shape = RoundedCornerShape(18.dp), colors = colors) { content() }
}

@Composable
private fun Attention(data: NativeOverview, onOpenList: (String) -> Unit, onOpenUntagged: () -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(
        containerColor = if (data.needsLook) Tone.warningContainer else Tone.successContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(if (data.needsLook) R.string.overview_needs_look else R.string.overview_all_calm),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() })
            val items = data.attention()
            if (!data.needsLook) Text(stringResource(R.string.overview_nothing_waiting), color = muted)
            items.forEach { item ->
                val label = pluralStringResource(when (item.kind) {
                    "failed" -> R.plurals.overview_attention_failed
                    "warnings" -> R.plurals.overview_attention_warnings
                    "overdue" -> R.plurals.overview_attention_overdue
                    "duplicates" -> R.plurals.overview_attention_duplicates
                    "mailboxes" -> R.plurals.overview_attention_mailboxes
                    else -> R.plurals.overview_attention_workflows
                }, item.count, item.count)
                val target = item.view
                if (target != null) TextButton({ onOpenList(target) }) { Text(label) }
                else Text(stringResource(R.string.overview_web_only, label), color = Tone.ink)
            }
            if (data.processingProblem.isNotEmpty()) Text(stringResource(
                if (data.processingProblem == "queue_unavailable") R.string.overview_problem_queue
                else R.string.overview_problem_worker), color = danger)
            if (data.maintenanceDown) Text(stringResource(R.string.overview_maintenance_down), color = danger)
            Text(when {
                data.backupStatus.isNotEmpty() -> stringResource(R.string.overview_last_backup, stringResource(when (data.backupStatus) {
                    "complete" -> R.string.overview_backup_complete
                    "pending" -> R.string.overview_backup_pending
                    "running" -> R.string.overview_backup_running
                    else -> R.string.overview_backup_failed
                }), data.backupAt.take(16).replace('T', ' '))
                data.archiveOwner -> stringResource(R.string.overview_no_backup)
                else -> stringResource(R.string.overview_backups_owner_only)
            }, style = MaterialTheme.typography.bodySmall, color = muted)
            Text(pluralStringResource(R.plurals.overview_mailboxes, data.mailboxes, data.mailboxes) + " · " +
                pluralStringResource(R.plurals.overview_workflows, data.workflowsEnabled, data.workflowsEnabled),
                style = MaterialTheme.typography.bodySmall, color = muted)
            if (data.untagged > 0) TextButton(onOpenUntagged) {
                Text(pluralStringResource(R.plurals.overview_untagged, data.untagged, data.untagged))
            } else Text(stringResource(R.string.overview_no_untagged), style = MaterialTheme.typography.bodySmall, color = muted)
        }
    }
}


@Composable
private fun Monthly(rows: List<NativeCount>) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Tone.card)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.overview_monthly), style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
            if (rows.none { it.count > 0 }) {
                Text(stringResource(R.string.overview_nothing_added), color = muted)
                return@Column
            }
            val max = rows.maxOf { it.count }.coerceAtLeast(1)
            val description = stringResource(R.string.overview_monthly_chart, max) + " " +
                rows.joinToString(", ") { "${nativeMonthLabel(it.name)}: ${it.count}" }
            Row(Modifier.fillMaxWidth().height(120.dp).clearAndSetSemantics { contentDescription = description },
                horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
                rows.forEach { row ->
                    Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Bottom) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                            Box(Modifier.fillMaxWidth(0.7f).fillMaxHeight((row.count.toFloat() / max).coerceIn(0.02f, 1f))
                                .background(accent, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)))
                        }
                        Text(nativeMonthLabel(row.name).take(3), style = MaterialTheme.typography.labelSmall,
                            color = muted, maxLines = 1, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

private fun formatCount(value: Int): String = NumberFormat.getIntegerInstance().format(value)

@Composable
private fun Ranked(title: String, rows: List<NativeCount>) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Tone.card)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() })
            if (rows.isEmpty()) Text(stringResource(R.string.overview_nothing_yet), color = muted)
            val max = rows.maxOfOrNull { it.count }?.coerceAtLeast(1) ?: 1
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(row.name, Modifier.weight(1f))
                    Box(Modifier.weight(0.6f).height(8.dp).background(Tone.divider, RoundedCornerShape(4.dp))) {
                        Box(Modifier.fillMaxWidth(row.count.toFloat() / max).fillMaxHeight().background(accent, RoundedCornerShape(4.dp)))
                    }
                    Text(formatCount(row.count))
                }
            }
        }
    }
}

@Composable
private fun AutomaticCollections(state: NativeState, load: (String, Int) -> Unit, open: (String) -> Unit) {
    if (state.automaticError) {
        Text(stringResource(R.string.overview_load_failed))
        return
    }
    val data = state.automatic ?: return
    val counts = data.optJSONObject("counts") ?: return
    val group = data.text("selected")
    val options = listOf("bills" to R.string.automatic_bills, "payments" to R.string.automatic_payments,
        "home" to R.string.automatic_home, "auto" to R.string.automatic_auto,
        "health" to R.string.automatic_health, "deadlines" to R.string.automatic_deadlines)
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val money = NumberFormat.getCurrencyInstance(locale).apply { currency = java.util.Currency.getInstance("EUR") }
    val number = NumberFormat.getNumberInstance(locale)
    fun date(value: String) = runCatching {
        java.time.LocalDate.parse(value).format(DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).withLocale(locale))
    }.getOrDefault(value)
    Text(stringResource(R.string.automatic_title), style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { heading() })
    options.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            pair.forEach { (key, label) ->
                OutlinedButton({ load(key, 0) }, Modifier.weight(1f), enabled = !state.automaticLoading,
                    colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
                        containerColor = if (key == group) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)) {
                    Text(stringResource(label) + " · " + counts.optInt(key))
                }
            }
        }
    }
    if (data.optInt("remaining") > 0) Text(stringResource(R.string.automatic_indexing), color = muted)
    val months = data.optJSONArray("months")
    if (group == "bills" && months != null && months.length() > 0) {
        Text(stringResource(R.string.automatic_months), style = MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            for (index in months.length() - 1 downTo 0) {
                val row = months.optJSONObject(index) ?: continue
                Column {
                    Text(row.text("month"), color = muted)
                    Text(money.format(row.optLong("cents") / 100.0), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    val items = data.optJSONArray("items") ?: return
    Text(stringResource(if (items.length() == 0) R.string.automatic_empty else R.string.automatic_check),
        color = muted, style = MaterialTheme.typography.bodySmall)
    for (index in 0 until items.length()) {
        val row = items.optJSONObject(index) ?: continue
        val due = row.text("due")
        val facts = mutableListOf<String>()
        if (row.text("date").isNotEmpty()) facts.add(date(row.text("date")))
        if (!row.isNull("cents")) facts.add(money.format(row.optLong("cents") / 100.0))
        row.optJSONObject("usage")?.let { usage ->
            for (unit in usage.keys()) facts.add(number.format(usage.optDouble(unit)) + " " + unit)
        }
        if (due.isNotEmpty()) facts.add(stringResource(if (due < data.text("today")) R.string.automatic_past else R.string.automatic_due) + " " + date(due))
        TextButton({ open(row.text("id")) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Column(Modifier.fillMaxWidth()) {
                Text(row.text("title"), fontWeight = FontWeight.SemiBold)
                if (facts.isNotEmpty()) Text(facts.joinToString(" · "), color = muted)
            }
        }
    }
    val offset = data.optInt("offset")
    val size = data.optInt("page_size")
    if (size > 0 && counts.optInt(group) > size) Row {
        TextButton({ load(group, offset - size) }, enabled = offset > 0 && !state.automaticLoading) { Text(stringResource(R.string.automatic_prev)) }
        TextButton({ load(group, offset + size) }, enabled = offset + size < counts.optInt(group) && !state.automaticLoading) { Text(stringResource(R.string.automatic_next)) }
    }
}
