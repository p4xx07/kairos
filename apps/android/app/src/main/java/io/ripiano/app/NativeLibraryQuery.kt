package io.ripiano.app

import java.net.URLEncoder
import java.time.LocalDate
import java.time.format.DateTimeParseException

internal data class NativeLibraryFilters(
    val sort: String = "",
    val dateFrom: String = "",
    val dateTo: String = "",
    val copyStatus: String = "",
) {
    fun normalized(): NativeLibraryFilters = copy(dateFrom = dateFrom.trim(), dateTo = dateTo.trim())

    fun valid(): Boolean {
        if (sort !in SORTS || copyStatus !in COPY_STATUSES) return false
        val from = parseDate(dateFrom) ?: if (dateFrom.isNotBlank()) return false else null
        val to = parseDate(dateTo) ?: if (dateTo.isNotBlank()) return false else null
        return from == null || to == null || !from.isAfter(to)
    }

    companion object {
        val SORTS = setOf("", "newest", "oldest", "document_newest", "document_oldest", "title_asc", "title_desc")
        val COPY_STATUSES = setOf("", "paper", "virtual", "missing")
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
    }
    if (cursor.isNotEmpty()) params += "cursor=${encode(cursor)}"
    return "/api/documents?${params.joinToString("&")}"
}
