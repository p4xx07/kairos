package io.kairos.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import java.net.URLEncoder
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.UUID

internal data class NativeLibraryFilters(
    val sort: String = "",
    val dateFrom: String = "",
    val dateTo: String = "",
    val copyStatus: String = "",
    val correspondentId: String = "",
    val documentTypeId: String = "",
    val tagId: String = "",
    /** One custom field with an exact value (text contains; yes/no; number or date equals) or a number/date range. */
    val customFieldId: String = "",
    val customValue: String = "",
    val customMin: String = "",
    val customMax: String = "",
) {
    fun normalized(): NativeLibraryFilters = copy(dateFrom = dateFrom.trim(), dateTo = dateTo.trim(),
        customValue = customValue.trim(), customMin = customMin.trim(), customMax = customMax.trim())

    val usesCustomField: Boolean get() = customFieldId.isNotEmpty()

    /** Shape checks the server makes without knowing the field's type; [nativeCheckCustomFilter] adds the type rules. */
    fun valid(): Boolean {
        if (sort !in SORTS || copyStatus !in COPY_STATUSES) return false
        if (listOf(correspondentId, documentTypeId, tagId, customFieldId).any { it.isNotEmpty() && !isUuid(it) }) return false
        val custom = listOf(customValue, customMin, customMax)
        if (customFieldId.isEmpty() && custom.any { it.isNotBlank() }) return false
        if (custom.any { it.trim().length > 500 }) return false
        if (customValue.isNotBlank() && (customMin.isNotBlank() || customMax.isNotBlank())) return false
        val from = parseDate(dateFrom) ?: if (dateFrom.isNotBlank()) return false else null
        val to = parseDate(dateTo) ?: if (dateTo.isNotBlank()) return false else null
        return from == null || to == null || !from.isAfter(to)
    }

    companion object {
        val SORTS = setOf("", "newest", "oldest", "document_newest", "document_oldest", "title_asc", "title_desc")
        val COPY_STATUSES = setOf("", "paper", "virtual", "missing")
        private fun isUuid(value: String) = try {
            UUID.fromString(value).toString().equals(value, ignoreCase = true)
        } catch (_: IllegalArgumentException) {
            false
        }

        private fun parseDate(value: String): LocalDate? = try {
            LocalDate.parse(value.trim())
        } catch (_: DateTimeParseException) {
            null
        }
    }
}

/** An upload or refresh must not submit a search the user is still typing. */
internal fun NativeState.prepareLibrarySearch(nextView: String, refresh: Boolean, clearSelection: () -> Unit) {
    if (refresh && nextView == view) return
    clearSelection()
    appliedSearch = search
}

internal fun nativeListPath(view: String, search: String, cursor: String, filters: NativeLibraryFilters): String {
    fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
    val params = mutableListOf("view=${encode(view)}")
    if (search.isNotBlank()) params += "q=${encode(search)}"
    if (view == "documents") {
        val selected = filters.normalized()
        if (selected.sort.isNotEmpty()) params += "sort=${encode(selected.sort)}"
        if (selected.dateFrom.isNotEmpty()) params += "date_from=${encode(selected.dateFrom)}"
        if (selected.dateTo.isNotEmpty()) params += "date_to=${encode(selected.dateTo)}"
        if (selected.copyStatus.isNotEmpty()) params += "copy_status=${encode(selected.copyStatus)}"
        if (selected.correspondentId.isNotEmpty()) params += "correspondent_id=${encode(selected.correspondentId)}"
        if (selected.documentTypeId.isNotEmpty()) params += "document_type_id=${encode(selected.documentTypeId)}"
        if (selected.tagId.isNotEmpty()) params += "tag_id=${encode(selected.tagId)}"
        if (selected.customFieldId.isNotEmpty()) {
            params += "custom_field_id=${encode(selected.customFieldId)}"
            if (selected.customValue.isNotEmpty()) params += "custom_value=${encode(selected.customValue)}"
            if (selected.customMin.isNotEmpty()) params += "custom_min=${encode(selected.customMin)}"
            if (selected.customMax.isNotEmpty()) params += "custom_max=${encode(selected.customMax)}"
        }
    }
    if (cursor.isNotEmpty()) params += "cursor=${encode(cursor)}"
    return "/api/documents?${params.joinToString("&")}"
}

/** Account-scoped sender, type, and tag choices for the Library filters. */
internal data class NativeLibraryChoices(
    val correspondents: List<NativeFilingItem> = emptyList(),
    val documentTypes: List<NativeFilingItem> = emptyList(),
    val tags: List<NativeFilingItem> = emptyList(),
    val customFields: List<NativeCustomField> = emptyList(),
)

/** Drops a chosen sender, type, tag, or custom field that no longer exists in this account (deleted, or another account's). */
internal fun NativeLibraryFilters.keepKnown(choices: NativeLibraryChoices): NativeLibraryFilters {
    val kept = copy(
        correspondentId = correspondentId.takeIf { id -> choices.correspondents.any { it.id == id } }.orEmpty(),
        documentTypeId = documentTypeId.takeIf { id -> choices.documentTypes.any { it.id == id } }.orEmpty(),
        tagId = tagId.takeIf { id -> choices.tags.any { it.id == id } }.orEmpty(),
    )
    return if (customFieldId.isEmpty() || choices.customFields.any { it.id == customFieldId }) kept else kept.withCustomField("")
}

/** Choosing another custom field (or none) starts with no value, as in the PWA. */
internal fun NativeLibraryFilters.withCustomField(id: String): NativeLibraryFilters =
    copy(customFieldId = id, customValue = "", customMin = "", customMax = "")

/** An exact value replaces a range and a range replaces an exact value, as in the PWA. */
internal fun NativeLibraryFilters.withCustomValue(value: String): NativeLibraryFilters =
    if (value.isNotEmpty()) copy(customValue = value, customMin = "", customMax = "") else copy(customValue = "")

internal fun NativeLibraryFilters.withCustomRange(min: String, max: String): NativeLibraryFilters =
    copy(customMin = min, customMax = max, customValue = if (min.isNotEmpty() || max.isNotEmpty()) "" else customValue)

internal enum class NativeCustomFilterProblem { FIELD_MISSING, EXACT_AND_RANGE, VALUE, RANGE_KIND, RANGE_ORDER }

/** [filters] is ready to send (a number with a decimal comma gets a dot), or [problem] says what to fix. */
internal data class NativeCustomFilterCheck(val filters: NativeLibraryFilters?, val problem: NativeCustomFilterProblem?)

/**
 * Mirrors the server's custom-field filter rules (normalize_filter_value / normalize_filter_range): yes or no for
 * a yes/no field, text up to 500 characters, numbers and dates checked like stored values, and ranges only for
 * numbers and dates, start not after end. [field] is the chosen definition, or null when it is not known.
 */
internal fun nativeCheckCustomFilter(filters: NativeLibraryFilters, field: NativeCustomField?): NativeCustomFilterCheck {
    val selected = filters.normalized()
    fun bad(problem: NativeCustomFilterProblem) = NativeCustomFilterCheck(null, problem)
    if (selected.customFieldId.isEmpty()) return NativeCustomFilterCheck(selected.withCustomField(""), null)
    if (field == null || field.id != selected.customFieldId) return bad(NativeCustomFilterProblem.FIELD_MISSING)
    val value = selected.customValue
    val min = selected.customMin
    val max = selected.customMax
    if (value.isNotEmpty() && (min.isNotEmpty() || max.isNotEmpty())) return bad(NativeCustomFilterProblem.EXACT_AND_RANGE)
    if (listOf(value, min, max).any { it.length > 500 }) return bad(NativeCustomFilterProblem.VALUE)
    return when (field.kind) {
        "boolean", "text" -> when {
            min.isNotEmpty() || max.isNotEmpty() -> bad(NativeCustomFilterProblem.RANGE_KIND)
            field.kind == "boolean" && value.isNotEmpty() && value.lowercase() !in setOf("yes", "no", "true", "false") ->
                bad(NativeCustomFilterProblem.VALUE)
            else -> NativeCustomFilterCheck(selected, null)
        }
        "number", "date" -> {
            fun checked(raw: String): String? = if (raw.isEmpty()) "" else
                nativeCheckCustomField(field.kind, raw).takeIf { it.problem == null }?.value?.toString()
            val exact = checked(value) ?: return bad(NativeCustomFilterProblem.VALUE)
            val low = checked(min) ?: return bad(NativeCustomFilterProblem.VALUE)
            val high = checked(max) ?: return bad(NativeCustomFilterProblem.VALUE)
            if (low.isNotEmpty() && high.isNotEmpty()) {
                val reversed = if (field.kind == "number") java.math.BigDecimal(low) > java.math.BigDecimal(high)
                    else LocalDate.parse(low).isAfter(LocalDate.parse(high))
                if (reversed) return bad(NativeCustomFilterProblem.RANGE_ORDER)
            }
            NativeCustomFilterCheck(selected.copy(customValue = exact, customMin = low, customMax = high), null)
        }
        else -> bad(NativeCustomFilterProblem.VALUE)
    }
}

/** "Parent › Child" labels for nested tags, sorted by that label; a broken or looping parent chain stops safely. */
internal fun nativeTagPaths(tags: List<NativeFilingItem>): List<NativeFilingItem> {
    val byId = tags.associateBy { it.id }
    return tags.map { tag ->
        val names = mutableListOf(tag.name)
        val seen = mutableSetOf(tag.id)
        var parent = byId[tag.parentId]
        while (parent != null && seen.add(parent.id) && names.size < 10) {
            names.add(0, parent.name)
            parent = byId[parent.parentId]
        }
        tag.copy(name = names.joinToString(" › "))
    }.sortedBy { it.name.lowercase() }
}

internal fun nativeSearchHit(text: String, query: String) = buildAnnotatedString {
    append(text)
    val terms = query.split(Regex("\\s+")).filter { it.length >= 2 && it.all(Char::isLetterOrDigit) }
    for (term in terms.distinct()) {
        var index = text.indexOf(term, ignoreCase = true)
        while (index >= 0) {
            addStyle(SpanStyle(background = Color(0xFFFFE2A2), color = Color(0xFF23332D)), index, index + term.length)
            index = text.indexOf(term, index + term.length, ignoreCase = true)
        }
    }
}
