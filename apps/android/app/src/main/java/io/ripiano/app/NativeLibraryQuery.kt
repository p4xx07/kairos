package io.ripiano.app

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
) {
    fun normalized(): NativeLibraryFilters = copy(dateFrom = dateFrom.trim(), dateTo = dateTo.trim())

    fun valid(): Boolean {
        if (sort !in SORTS || copyStatus !in COPY_STATUSES) return false
        if (listOf(correspondentId, documentTypeId, tagId).any { it.isNotEmpty() && !isUuid(it) }) return false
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
    }
    if (cursor.isNotEmpty()) params += "cursor=${encode(cursor)}"
    return "/api/documents?${params.joinToString("&")}"
}

/** Account-scoped sender, type, and tag choices for the Library filters. */
internal data class NativeLibraryChoices(
    val correspondents: List<NativeFilingItem> = emptyList(),
    val documentTypes: List<NativeFilingItem> = emptyList(),
    val tags: List<NativeFilingItem> = emptyList(),
)

/** Drops a chosen sender, type, or tag that no longer exists in this account (deleted, or another account's). */
internal fun NativeLibraryFilters.keepKnown(choices: NativeLibraryChoices): NativeLibraryFilters = copy(
    correspondentId = correspondentId.takeIf { id -> choices.correspondents.any { it.id == id } }.orEmpty(),
    documentTypeId = documentTypeId.takeIf { id -> choices.documentTypes.any { it.id == id } }.orEmpty(),
    tagId = tagId.takeIf { id -> choices.tags.any { it.id == id } }.orEmpty(),
)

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
