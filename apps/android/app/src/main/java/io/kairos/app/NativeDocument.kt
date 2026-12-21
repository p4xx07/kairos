package io.kairos.app

import org.json.JSONObject
import org.json.JSONArray

internal data class NativeFilingItem(val id: String, val name: String, val parentId: String = "") {
    companion object {
        fun fromJson(json: JSONObject) = NativeFilingItem(json.text("id"), json.text("name"), json.text("parent_id"))
        fun list(json: JSONObject, key: String): List<NativeFilingItem> = json.optJSONArray(key)?.let { array ->
            (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::fromJson) }
        } ?: emptyList()
    }
}

internal fun newFilingName(raw: String, choices: List<NativeFilingItem>): String? = raw.trim().takeIf { name ->
    name.length in 1..100 && choices.none { it.name.equals(name, ignoreCase = true) }
}

internal data class NativeNote(val id: String, val body: String, val author: String, val createdAt: String) {
    companion object {
        fun fromJson(json: JSONObject) = NativeNote(json.text("id"), json.text("body"),
            json.text("author"), json.text("created_at"))
    }
}

internal data class NativeNotePage(val notes: List<NativeNote>, val nextOffset: Int?) {
    companion object {
        fun fromJson(json: JSONObject): NativeNotePage {
            val array = json.optJSONArray("notes")
            val notes = (0 until (array?.length() ?: 0)).mapNotNull { array?.optJSONObject(it)?.let(NativeNote::fromJson) }
            return NativeNotePage(notes, if (json.isNull("next_offset")) null else json.optInt("next_offset"))
        }
    }
}

/** Small native Library model. The server remains the source of truth for access and edit versions. */
internal data class NativeDocument(
    val id: String, val title: String, val status: String, val date: String, val snippet: String,
    val access: String, val editVersion: String, val actionStatus: String, val actionDueDate: String,
    val actionNote: String, val archiveAvailable: Boolean, val trashedAt: String = "",
    val correspondent: NativeFilingItem? = null, val documentType: NativeFilingItem? = null,
    val tags: List<NativeFilingItem> = emptyList(),
    val paymentNotices: List<NativePaymentNotice> = emptyList(),
    val asn: Long? = null, val isSplitSource: Boolean = false, val versionNumber: Int = 0,
    /** Inbox details: OCR error, a partly-readable warning, and an exact copy of another document. */
    val error: String = "", val warning: String = "", val processingWarning: String = "",
    val warningReviewed: Boolean = false, val duplicateOfTitle: String = "", val duplicateOf: Boolean = false,
    val duplicateReviewed: Boolean = false,
    /** Shared with me: the owner's username. */
    val sharedBy: String = "",
    /** The uploaded file's name (shown when choosing a document to use as a new version). */
    val originalName: String = "",
) {
    /** A processed document with a caveat the owner has not checked yet (the PWA's hasOpenWarning). */
    val openWarning: Boolean get() = processingWarning.isNotBlank() && !warningReviewed

    /** An exact copy of another document that nobody has reviewed. */
    val openCopy: Boolean get() = duplicateOf && !duplicateReviewed

    /** Not waiting for or in OCR. */
    val settled: Boolean get() = status != "pending" && status != "processing"

    fun patch(draft: NativeDocumentDraft): JSONObject {
        require(access != "view") { "Document is read-only" }
        val body = JSONObject().put("base_version", editVersion)
        if (draft.title != title) body.put("title", draft.title)
        if (draft.date != date) body.put("document_date", draft.date)
        if (draft.actionStatus != actionStatus) body.put("action_status", draft.actionStatus)
        if (draft.actionDueDate != actionDueDate) body.put("action_due_date", draft.actionDueDate)
        if (draft.actionNote != actionNote) body.put("action_note", draft.actionNote)
        if (access == "owner") {
            if (draft.correspondentId != null && draft.correspondentId != correspondent?.id.orEmpty())
                body.put("correspondent_id", draft.correspondentId)
            if (draft.documentTypeId != null && draft.documentTypeId != documentType?.id.orEmpty())
                body.put("document_type_id", draft.documentTypeId)
            if (draft.tagIds != null && draft.tagIds != tags.map { it.id }.toSet())
                body.put("tags", JSONArray(draft.tagIds.sorted()))
            if (draft.asn != null) {
                val check = nativeAsnCheck(draft.asn)
                require(check.valid) { "Invalid archive number" }
                if (check.value != asn) body.put("asn", check.value ?: JSONObject.NULL)
            }
        }
        return body
    }

    companion object {
        fun fromJson(json: JSONObject) = NativeDocument(json.text("id"), json.text("title"),
            json.text("status"), json.text("document_date"), json.text("snippet"),
            json.text("access"), json.text("edit_version"), json.text("action_status"),
            json.text("action_due_date"), json.text("action_note"), json.optBoolean("archive_available"), json.text("trashed_at"),
            json.optJSONObject("correspondent")?.let(NativeFilingItem::fromJson),
            json.optJSONObject("document_type")?.let(NativeFilingItem::fromJson),
            NativeFilingItem.list(json, "tags"), NativePaymentNotice.list(json),
            if (json.isNull("asn") || !json.has("asn")) null else json.optLong("asn").takeIf { it > 0 },
            json.optBoolean("is_split_source"), json.optInt("version_number"),
            json.text("error"), json.text("warning"), json.text("processing_warning"),
            json.text("processing_warning_reviewed_at").isNotBlank(),
            json.optJSONObject("duplicate_of")?.text("title").orEmpty(), json.optJSONObject("duplicate_of") != null,
            json.text("duplicate_reviewed_at").isNotBlank(), json.text("shared_by"), json.text("original_name"))
    }
}

internal data class NativeDocumentDraft(
    val title: String, val date: String, val actionStatus: String, val actionDueDate: String,
    val actionNote: String,
    val correspondentId: String? = null, val documentTypeId: String? = null, val tagIds: Set<String>? = null,
    /** Owner only: the typed archive number (blank clears it); null leaves it unchanged. */
    val asn: String? = null,
)

/** A checked archive number: [value] null means "no number". */
internal data class NativeAsnCheck(val valid: Boolean, val value: Long?)

/** Mirrors the server and the PWA: blank, or a whole number from 1 to 999999999. */
internal fun nativeAsnCheck(text: String): NativeAsnCheck {
    val typed = text.trim()
    if (typed.isEmpty()) return NativeAsnCheck(true, null)
    if (!Regex("\\d{1,9}").matches(typed)) return NativeAsnCheck(false, null)
    val value = typed.toLong()
    return if (value in 1..999_999_999) NativeAsnCheck(true, value) else NativeAsnCheck(false, null)
}

internal data class NativePage(val documents: List<NativeDocument>, val nextCursor: String, val suggestion: String = "", val total: Int = 0) {
    companion object {
        fun fromJson(json: JSONObject): NativePage {
            val array = json.optJSONArray("documents")
            val documents = (0 until (array?.length() ?: 0)).mapNotNull { index ->
                array?.optJSONObject(index)?.let(NativeDocument::fromJson)
            }
            return NativePage(documents, json.text("next_cursor"), json.text("suggestion").trim().take(200),
                json.optJSONObject("counts")?.optInt("total", documents.size) ?: documents.size)
        }
    }
}

internal fun appendNativePage(existing: List<NativeDocument>, next: NativePage): List<NativeDocument> =
    (existing + next.documents).distinctBy(NativeDocument::id)

internal fun JSONObject.text(key: String): String = if (isNull(key)) "" else optString(key)
