package io.ripiano.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

/** "Email this document" on the document detail. Part of [NativeExtrasState], so it is replaced on every document open. */
internal class NativeEmailDocState {
    var opened by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var data by mutableStateOf<NativeDocumentEmail?>(null)
    var to by mutableStateOf("")
    var message by mutableStateOf("")
    var attachment by mutableStateOf("original")
    var busy by mutableStateOf(false)
    var error by mutableStateOf("")
    var notice by mutableStateOf("")
    var problem by mutableStateOf<NativeSourceProblem?>(null)
    var problemDetail by mutableStateOf("")
    var polls = 0
}

/** Requests for emailing one document. Each answer checks that the document's extras are still the same object. */
internal class NativeEmailDocumentActions(
    private val api: NativeApi,
    private val state: NativeState,
    private val context: Context,
) {
    private val main = Handler(Looper.getMainLooper())
    private fun text(id: Int): String = context.getString(id)
    private fun failure(error: Throwable, fallback: Int) = nativeAutomationError(error, state.usingToken, text(fallback),
        text(R.string.email_doc_sign_in_directly), text(R.string.extras_forbidden))

    /** Personal API tokens cannot send documents out of Ripiano (the server answers 403). */
    val allowed: Boolean get() = !state.usingToken

    val words: NativeSourcesText get() = NativeSourcesText(context.resources)

    private fun current(): Pair<NativeExtrasState, NativeDocument>? {
        val extras = state.extras
        val document = state.document ?: return null
        return (extras to document).takeIf { document.id == extras.documentId && document.access == "owner" }
    }

    fun open() {
        val (extras, _) = current() ?: return
        extras.email.opened = true
        if (allowed) load()
    }

    fun load() {
        val (extras, document) = current() ?: return
        val email = extras.email
        email.loading = true
        api.async({ NativeDocumentEmail.fromJson(api.request(nativeDocumentEmailPath(document.id))) }) { result ->
            if (state.extras !== extras) return@async
            email.loading = false
            result.onSuccess { data ->
                email.data = data
                schedulePoll(extras)
            }.onFailure { email.error = failure(it, R.string.email_doc_load_failed) }
        }
    }

    /** While a send is queued, look again every two seconds for up to a minute, as the PWA does. */
    private fun schedulePoll(extras: NativeExtrasState) {
        val email = extras.email
        if (email.data?.queued != true || email.polls >= 30) { email.polls = 0; return }
        email.polls += 1
        main.postDelayed({ if (state.extras === extras && state.screen == "detail" && !email.loading) load() }, 2000)
    }

    fun send() {
        val (extras, document) = current() ?: return
        val email = extras.email
        if (email.busy || !allowed) return
        email.error = ""
        email.notice = ""
        val request = nativeDocumentEmailRequest(email.to, email.message, email.attachment, document.archiveAvailable)
        email.problem = request.problem
        email.problemDetail = request.detail
        val body = request.body ?: return
        email.busy = true
        api.async({ api.request(nativeDocumentEmailPath(document.id), "POST", body) }) { result ->
            if (state.extras !== extras) return@async
            email.busy = false
            result.onSuccess {
                email.notice = text(R.string.email_doc_sending_now)
                email.to = ""
                email.message = ""
                email.polls = 0
                load()
            }.onFailure { email.error = failure(it, R.string.email_doc_send_failed) }
        }
    }
}

@Composable
internal fun EmailDocumentSection(document: NativeDocument, extras: NativeExtrasState, actions: NativeEmailDocumentActions) {
    if (document.access != "owner" || document.trashedAt.isNotBlank()) return
    val email = extras.email
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Tone.card)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.email_doc_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold)
            if (!email.opened) {
                OutlinedButton(actions::open, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.email_doc_write)) }
                return@Column
            }
            if (!actions.allowed) {
                Text(stringResource(R.string.email_doc_sign_in_directly))
                return@Column
            }
            if (email.error.isNotBlank()) Text(email.error, color = Tone.danger)
            if (email.notice.isNotBlank()) Text(email.notice, color = Tone.accent)
            val data = email.data
            if (data == null) {
                if (email.loading) Text(stringResource(R.string.loading))
                else OutlinedButton(actions::load, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.retry)) }
                return@Column
            }
            if (!data.configured) Text(stringResource(R.string.email_doc_not_configured))
            else {
                if (data.fromEmail.isNotBlank()) Text(stringResource(R.string.email_doc_from, data.fromEmail), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(email.to, { email.to = it.take(1000) }, Modifier.fillMaxWidth(), enabled = !email.busy,
                    label = { Text(stringResource(R.string.email_doc_to)) }, supportingText = { Text(stringResource(R.string.email_doc_to_hint)) },
                    singleLine = true, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Email))
                OutlinedTextField(email.message, { email.message = it.take(2000) }, Modifier.fillMaxWidth(), enabled = !email.busy,
                    label = { Text(stringResource(R.string.email_doc_message)) }, supportingText = { Text(stringResource(R.string.email_doc_optional)) },
                    minLines = 3)
                Text(stringResource(R.string.email_doc_attach), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = email.attachment == "original", onClick = { email.attachment = "original" }, enabled = !email.busy,
                        label = { Text(stringResource(R.string.email_doc_original)) })
                    FilterChip(selected = email.attachment == "searchable", onClick = { email.attachment = "searchable" },
                        enabled = !email.busy && document.archiveAvailable,
                        label = {
                            Text(stringResource(R.string.email_doc_searchable) +
                                if (document.archiveAvailable) "" else stringResource(R.string.email_doc_not_ready))
                        })
                }
                Text(stringResource(R.string.email_doc_hint), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
                SourceProblem(email.problem, email.problemDetail)
                Button(actions::send, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !email.busy) {
                    Text(stringResource(R.string.email_doc_send))
                }
            }
            val words = actions.words
            data.sends.forEach { send ->
                Text(listOf(words.emailStatus(send), nativeShortTime(send.createdAt), send.detail).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = if (send.status == "failed") Tone.danger else Tone.muted)
            }
        }
    }
}
