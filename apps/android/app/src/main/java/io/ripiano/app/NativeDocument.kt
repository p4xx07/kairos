package io.ripiano.app

import org.json.JSONObject

/** Small native Library model. The server remains the source of truth for access and edit versions. */
internal data class NativeDocument(
    val id: String, val title: String, val status: String, val date: String, val snippet: String,
    val access: String, val editVersion: String, val actionStatus: String, val actionDueDate: String,
    val actionNote: String, val archiveAvailable: Boolean, val trashedAt: String = "",
) {
    fun patch(draft: NativeDocumentDraft): JSONObject {
        require(access != "view") { "Document is read-only" }
        val body = JSONObject().put("base_version", editVersion)
        if (draft.title != title) body.put("title", draft.title)
        if (draft.date != date) body.put("document_date", draft.date)
        if (draft.actionStatus != actionStatus) body.put("action_status", draft.actionStatus)
        if (draft.actionDueDate != actionDueDate) body.put("action_due_date", draft.actionDueDate)
        if (draft.actionNote != actionNote) body.put("action_note", draft.actionNote)
        return body
    }

    companion object {
        fun fromJson(json: JSONObject) = NativeDocument(json.text("id"), json.text("title"),
            json.text("status"), json.text("document_date"), json.text("snippet"),
            json.text("access"), json.text("edit_version"), json.text("action_status"),
            json.text("action_due_date"), json.text("action_note"), json.optBoolean("archive_available"), json.text("trashed_at"))
    }
}

internal data class NativeDocumentDraft(
    val title: String, val date: String, val actionStatus: String, val actionDueDate: String,
    val actionNote: String,
)

internal data class NativePage(val documents: List<NativeDocument>, val nextCursor: String) {
    companion object {
        fun fromJson(json: JSONObject): NativePage {
            val array = json.optJSONArray("documents")
            val documents = (0 until (array?.length() ?: 0)).mapNotNull { index ->
                array?.optJSONObject(index)?.let(NativeDocument::fromJson)
            }
            return NativePage(documents, json.text("next_cursor"))
        }
    }
}

internal fun appendNativePage(existing: List<NativeDocument>, next: NativePage): List<NativeDocument> =
    (existing + next.documents).distinctBy(NativeDocument::id)

internal fun JSONObject.text(key: String): String = if (isNull(key)) "" else optString(key)
