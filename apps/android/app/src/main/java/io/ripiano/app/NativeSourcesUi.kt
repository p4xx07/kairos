package io.ripiano.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

// ---- Shared pieces ----

@Composable
private fun sourceProblemText(problem: NativeSourceProblem?, detail: String = ""): String = when (problem) {
    null -> ""
    NativeSourceProblem.NAME -> stringResource(R.string.automation_problem_name)
    NativeSourceProblem.KIND -> stringResource(R.string.automation_problem_choice)
    NativeSourceProblem.FOLDER_OWNER -> stringResource(R.string.src_problem_folder_owner)
    NativeSourceProblem.ENDPOINT -> stringResource(R.string.src_problem_endpoint)
    NativeSourceProblem.BUCKET -> stringResource(R.string.src_problem_bucket)
    NativeSourceProblem.REGION -> stringResource(R.string.src_problem_region)
    NativeSourceProblem.USERNAME -> stringResource(R.string.src_problem_username)
    NativeSourceProblem.SECRET -> stringResource(R.string.src_problem_secret)
    NativeSourceProblem.SECRET_LONG -> stringResource(R.string.src_problem_secret_long)
    NativeSourceProblem.BOT_TOKEN -> stringResource(R.string.src_problem_bot_token)
    NativeSourceProblem.PATH -> stringResource(R.string.src_problem_path)
    NativeSourceProblem.PATTERNS -> stringResource(R.string.src_problem_patterns)
    NativeSourceProblem.MAX_SIZE -> stringResource(R.string.src_problem_max_size)
    NativeSourceProblem.DATE -> stringResource(R.string.src_problem_date)
    NativeSourceProblem.PROCESSED -> stringResource(R.string.src_problem_processed)
    NativeSourceProblem.PROCESSED_INSIDE -> stringResource(R.string.src_problem_processed_inside)
    NativeSourceProblem.RETENTION -> stringResource(R.string.src_problem_retention)
    NativeSourceProblem.POLL -> stringResource(R.string.src_problem_poll)
    NativeSourceProblem.TOO_MANY_TAGS -> stringResource(R.string.automation_problem_too_many_tags, NativeSourceChoices.MAX_TAGS)
    NativeSourceProblem.CLIENT_ID -> stringResource(R.string.src_problem_client_id)
    NativeSourceProblem.CLIENT_SECRET -> stringResource(R.string.src_problem_client_secret)
    NativeSourceProblem.SCOPES -> stringResource(R.string.agent_problem_scopes)
    NativeSourceProblem.DAYS -> stringResource(R.string.token_expiry_invalid)
    NativeSourceProblem.PASSWORD -> stringResource(R.string.agent_problem_password)
    NativeSourceProblem.NAME_TAKEN -> stringResource(R.string.agent_problem_name_taken)
    NativeSourceProblem.OLLAMA_URL -> stringResource(R.string.sem_problem_url)
    NativeSourceProblem.MODEL -> stringResource(R.string.sem_problem_model)
    NativeSourceProblem.RECIPIENTS -> stringResource(R.string.email_doc_problem_recipients)
    NativeSourceProblem.ADDRESS -> stringResource(R.string.email_doc_problem_address, detail)
    NativeSourceProblem.MESSAGE_LONG -> stringResource(R.string.email_doc_problem_message)
    NativeSourceProblem.SEARCHABLE -> stringResource(R.string.email_doc_problem_searchable)
}

@Composable
internal fun SourceProblem(problem: NativeSourceProblem?, detail: String = "") {
    val text = sourceProblemText(problem, detail)
    if (text.isNotEmpty()) Text(text, color = Tone.danger)
}

@Composable
private fun Secret(value: String, onChange: (String) -> Unit, label: String, hint: String = "", limit: Int = 500, enabled: Boolean = true) {
    OutlinedTextField(value, { onChange(it.take(limit)) }, Modifier.fillMaxWidth(), label = { Text(label) }, enabled = enabled,
        singleLine = true, visualTransformation = PasswordVisualTransformation(),
        supportingText = if (hint.isNotEmpty()) { { Text(hint) } } else null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
}

@Composable
private fun RadioRow(label: String, selected: Boolean, detail: String = "", enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null, enabled = enabled)
        Column(Modifier.padding(start = 12.dp)) {
            Text(label, fontWeight = if (detail.isNotEmpty()) FontWeight.SemiBold else null)
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = Tone.muted)
        }
    }
}

private fun List<NativeFilingItem>.options() = map { it.id to it.name }

private fun nameOf(items: List<NativeFilingItem>, id: String, fallback: String) =
    if (id.isEmpty()) fallback else items.firstOrNull { it.id == id }?.name ?: "…"

private fun namesOf(items: List<NativeFilingItem>, ids: List<String>, fallback: String) =
    if (ids.isEmpty()) fallback else ids.joinToString(", ") { id -> items.firstOrNull { it.id == id }?.name ?: "…" }

@Composable
private fun LoadState(loading: Boolean, loaded: Boolean, error: String, retry: () -> Unit) {
    if (loading && !loaded) Text(stringResource(R.string.loading))
    if (error.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
        Text(error, Modifier.weight(1f), color = Tone.danger)
        TextButton(retry, enabled = !loading) { Text(stringResource(R.string.retry)) }
    }
}

// ---- Sources ----

@Composable
internal fun SourcesSection(a: NativeAutomationState, m: NativeSourcesManager) {
    val x = a.sources
    x.confirmDeleteSource?.let { source ->
        AlertDialog(onDismissRequest = { x.confirmDeleteSource = null },
            title = { Text(stringResource(R.string.src_remove_title, source.name)) },
            text = { Text(stringResource(R.string.src_remove_help)) },
            confirmButton = { TextButton(m::deleteSource) { Text(stringResource(R.string.automation_remove), color = Tone.danger) } },
            dismissButton = { TextButton({ x.confirmDeleteSource = null }) { Text(stringResource(R.string.automation_keep)) } })
    }
    x.sourceDraft?.let { SourceEditor(it, a, m); return }
    AutoFeedback(x.sourceError, x.sourceNotice)
    if (x.oauthOpened) AutoExplanation(stringResource(R.string.src_oauth_opened)) { x.oauthOpened = false }
    LoadState(x.sourcesLoading, x.sourcesLoaded, x.sourcesLoadError, m::loadSources)
    if (!x.sourcesLoaded) return
    val words = m.words
    val busy = x.sourceBusy
    AutoCard(stringResource(R.string.src_connected), stringResource(R.string.src_connected_intro)) {
        val sources = x.sources.sources
        if (sources.isEmpty()) {
            Text(stringResource(R.string.src_empty_title), fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.src_empty_text), color = Tone.muted)
        }
        sources.forEachIndexed { index, source ->
            if (index > 0) HorizontalDivider(color = Tone.divider)
            SourceCard(source, x, m, words, busy)
        }
        if (sources.any { it.cloud }) Text(stringResource(R.string.src_oauth_browser_note), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
        Button(m::startSource, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy) { Text(stringResource(R.string.src_add)) }
    }
    val apps = x.apps
    if (m.admin && apps != null && apps.providers.isNotEmpty()) SignInApps(apps, x, m)
}

@Composable
private fun SourceCard(source: NativeSource, x: NativeSourcesState, m: NativeSourcesManager, words: NativeSourcesText, busy: Boolean) {
    val problem = nativeSourceState(source).let { it == NativeSourceState.PROBLEM || it == NativeSourceState.NOT_CONNECTED }
    Text(source.name + if (!source.enabled) stringResource(R.string.automation_paused_suffix) else "", fontWeight = FontWeight.SemiBold)
    Text(words.source(source), style = MaterialTheme.typography.bodySmall)
    Text(words.status(source, ::nativeShortTime), style = MaterialTheme.typography.bodySmall, color = if (problem) Tone.danger else Tone.muted)
    if (source.kind == "telegram") {
        source.pendingChats.forEach { chat ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.src_chat_waiting, chat.name), Modifier.weight(1f))
                TextButton({ m.changeChat(source, chat, allow = true) }, enabled = !busy) { Text(stringResource(R.string.src_allow)) }
                val ignore = stringResource(R.string.src_ignore_named, chat.name)
                TextButton({ m.changeChat(source, chat, allow = false) }, Modifier.semantics { contentDescription = ignore }, enabled = !busy) {
                    Text(stringResource(R.string.src_ignore))
                }
            }
        }
        source.allowedChats.forEach { chat ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.src_chat_allowed_label, chat.name), Modifier.weight(1f))
                val remove = stringResource(R.string.src_remove_chat_named, chat.name)
                TextButton({ m.changeChat(source, chat, allow = false) }, Modifier.semantics { contentDescription = remove }, enabled = !busy) {
                    Text(stringResource(R.string.automation_remove))
                }
            }
        }
    }
    x.preview?.takeIf { it.first == source.id }?.second?.let { preview -> PreviewBox(preview) { x.preview = null } }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (source.connected == false) Button({ m.connect(source) }, enabled = !busy) { Text(stringResource(R.string.src_connect_account)) }
        if (source.connected == true) TextButton({ m.connect(source) }, enabled = !busy) { Text(stringResource(R.string.src_reconnect)) }
        TextButton({ m.previewSource(source) }, enabled = !busy) {
            Text(stringResource(if (source.kind == "telegram") R.string.src_test else R.string.src_preview))
        }
        TextButton({ m.checkSource(source) }, enabled = !busy && source.enabled) { Text(stringResource(R.string.src_check_now)) }
        TextButton({ m.toggleSource(source) }, enabled = !busy) {
            Text(stringResource(if (source.enabled) R.string.automation_pause else R.string.automation_resume))
        }
        TextButton({ m.editSource(source) }, enabled = !busy) { Text(stringResource(R.string.automation_edit)) }
        if (!source.builtin) {
            val remove = stringResource(R.string.src_remove_named, source.name)
            TextButton({ x.confirmDeleteSource = source }, Modifier.semantics { contentDescription = remove }, enabled = !busy) {
                Text(stringResource(R.string.automation_remove), color = Tone.danger)
            }
        }
    }
}

@Composable
private fun PreviewBox(preview: NativeSourcePreview, onClose: () -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = Tone.selected)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when {
                preview.bot != null -> Text(stringResource(R.string.src_connected_to, preview.bot), fontWeight = FontWeight.SemiBold)
                preview.matching.isEmpty() -> Text(stringResource(R.string.src_nothing_new), fontWeight = FontWeight.SemiBold)
                else -> {
                    Text(stringResource(R.string.src_would_import), fontWeight = FontWeight.SemiBold)
                    preview.matching.take(50).forEach { file ->
                        Text("${file.path} · ${nativeSourceSize(file.size)}", style = MaterialTheme.typography.bodySmall)
                    }
                    if (preview.matching.size > 50) Text(stringResource(R.string.src_and_more, preview.matching.size - 50),
                        style = MaterialTheme.typography.bodySmall, color = Tone.muted)
                }
            }
            val extra = listOfNotNull(
                if (preview.alreadyImported > 0) stringResource(R.string.src_already_imported, preview.alreadyImported) else null,
                preview.skipped.entries.joinToString(" · ") { "${it.value} ${it.key}" }.takeIf { it.isNotEmpty() })
            if (extra.isNotEmpty()) Text(extra.joinToString(" "), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
            TextButton(onClose, Modifier.align(Alignment.End)) { Text(stringResource(R.string.src_close_preview)) }
        }
    }
}

@Composable
private fun SignInApps(apps: NativeSourceApps, x: NativeSourcesState, m: NativeSourcesManager) {
    AutoCard(stringResource(R.string.src_apps_title), stringResource(R.string.src_apps_intro)) {
        SelectionContainer { Text(apps.redirectUri, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
        if (x.appNotice.isNotBlank()) Text(x.appNotice, color = Tone.accent)
        apps.providers.forEach { app ->
            HorizontalDivider(color = Tone.divider)
            val status = stringResource(when {
                !app.configured -> R.string.src_app_not_set_up
                app.fromEnvironment -> R.string.src_app_set_up_environment
                else -> R.string.src_app_set_up
            })
            Text("${app.label} · $status", fontWeight = FontWeight.SemiBold)
            if (app.console.isNotBlank()) TextButton({ m.openConsole(app) }) { Text(stringResource(R.string.src_app_console, app.label)) }
            val (clientId, secret) = x.appEdits[app.provider] ?: (app.clientId to "")
            AutoField(clientId, { x.appEdits = x.appEdits + (app.provider to (it to secret)) }, stringResource(R.string.src_app_client_id), 300,
                enabled = !x.sourceBusy, plain = true)
            Secret(secret, { x.appEdits = x.appEdits + (app.provider to (clientId to it)) }, stringResource(R.string.src_app_client_secret),
                stringResource(if (app.clientId.isNotBlank()) R.string.src_secret_saved else R.string.src_stored_encrypted), enabled = !x.sourceBusy)
            x.appProblem?.takeIf { it.first == app.provider }?.let { SourceProblem(it.second) }
            OutlinedButton({ m.saveApp(app) }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !x.sourceBusy) {
                Text(stringResource(R.string.src_app_save, app.label))
            }
        }
    }
}

@Composable
private fun SourceEditor(draft: NativeSourceDraft, a: NativeAutomationState, m: NativeSourcesManager) {
    val x = a.sources
    val words = m.words
    val busy = x.sourceBusy
    var picker by rememberSaveable { mutableStateOf("") }
    fun edit(change: (NativeSourceDraft) -> NativeSourceDraft) { x.sourceDraft = x.sourceDraft?.let(change) }
    val kind = draft.kind
    val telegram = kind == "telegram"
    val cloud = kind in NativeSourceChoices.CLOUD
    val dontSet = stringResource(R.string.src_dont_set)

    when (picker) {
        "kind" -> SingleChoiceDialog(stringResource(R.string.src_storage), NativeSourceChoices.KINDS
            .filter { it != "folder" || m.admin || kind == "folder" }.map { it to words.kind(it) }, kind, null,
            { edit { d -> d.withKind(it) }; picker = "" }, { picker = "" })
        "tags" -> MultiChoiceDialog(stringResource(R.string.src_add_tags), a.tags.options(), draft.tagIds,
            { ids -> edit { it.copy(tagIds = ids) } }, { picker = "" })
        "sender" -> SingleChoiceDialog(stringResource(R.string.src_sender), a.senders.options(), draft.correspondentId, dontSet,
            { id -> edit { it.copy(correspondentId = id) }; picker = "" }, { picker = "" })
        "type" -> SingleChoiceDialog(stringResource(R.string.src_type), a.types.options(), draft.documentTypeId, dontSet,
            { id -> edit { it.copy(documentTypeId = id) }; picker = "" }, { picker = "" })
    }

    AutoFeedback(x.sourceError, "")
    AutoCard(if (draft.editing) stringResource(R.string.src_edit_named, draft.name) else stringResource(R.string.src_new)) {
        AutoField(draft.name, { v -> edit { it.copy(name = v) } }, stringResource(R.string.automation_name), 100, !busy,
            placeholder = stringResource(R.string.src_name_placeholder))
        Text(stringResource(R.string.src_connection), style = MaterialTheme.typography.titleSmall)
        if (draft.builtin) Text(stringResource(R.string.src_builtin_note), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
        else PickButton(stringResource(R.string.src_storage), words.kind(kind), !busy) { picker = "kind" }
        when {
            telegram -> {
                Secret(draft.secret, { v -> edit { it.copy(secret = v) } }, stringResource(R.string.src_bot_token),
                    stringResource(if (draft.hasSecret) R.string.src_bot_token_saved else R.string.src_bot_token_hint), 100, !busy)
                Pills(stringResource(R.string.src_reply_language), listOf("en" to "English", "it" to "Italiano"), draft.replyLanguage, !busy) { v ->
                    edit { it.copy(replyLanguage = v) }
                }
            }
            cloud -> Text(stringResource(R.string.src_cloud_note, nativeCloudLabel(kind)), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
            kind == "folder" && !draft.builtin -> Text(stringResource(R.string.src_folder_note), style = MaterialTheme.typography.bodySmall,
                color = Tone.muted)
            kind == "webdav" -> {
                AutoField(draft.endpoint, { v -> edit { it.copy(endpoint = v) } }, stringResource(R.string.src_address), 300, !busy,
                    hint = stringResource(R.string.src_webdav_hint), plain = true, placeholder = "https://cloud.example.com/remote.php/dav/files/ada")
                AutoField(draft.username, { v -> edit { it.copy(username = v) } }, stringResource(R.string.src_user_name), 200, !busy, plain = true)
                Secret(draft.secret, { v -> edit { it.copy(secret = v) } }, stringResource(R.string.src_password),
                    stringResource(if (draft.hasSecret) R.string.src_secret_saved else R.string.src_app_password_hint), enabled = !busy)
            }
            kind == "s3" -> {
                AutoField(draft.endpoint, { v -> edit { it.copy(endpoint = v) } }, stringResource(R.string.src_address), 300, !busy, plain = true,
                    placeholder = "https://s3.eu-south-1.amazonaws.com")
                AutoField(draft.bucket, { v -> edit { it.copy(bucket = v) } }, stringResource(R.string.src_bucket), 100, !busy, plain = true)
                AutoField(draft.region, { v -> edit { it.copy(region = v) } }, stringResource(R.string.src_region), 50, !busy, plain = true)
                Text(stringResource(R.string.src_address_style), style = MaterialTheme.typography.labelLarge)
                RadioRow(stringResource(R.string.src_path_style), draft.addressing == "path", enabled = !busy) { edit { it.copy(addressing = "path") } }
                RadioRow(stringResource(R.string.src_virtual_hosted), draft.addressing == "virtual", enabled = !busy) {
                    edit { it.copy(addressing = "virtual") }
                }
                AutoField(draft.username, { v -> edit { it.copy(username = v) } }, stringResource(R.string.src_access_key), 200, !busy, plain = true)
                Secret(draft.secret, { v -> edit { it.copy(secret = v) } }, stringResource(R.string.src_secret_key),
                    stringResource(if (draft.hasSecret) R.string.src_secret_saved else R.string.src_stored_encrypted), enabled = !busy)
            }
        }

        HorizontalDivider(color = Tone.divider)
        Text(stringResource(R.string.src_what_to_import), style = MaterialTheme.typography.titleSmall)
        if (!telegram) {
            val folderHint = stringResource(when {
                cloud -> R.string.src_folder_hint_cloud
                draft.builtin -> R.string.src_folder_hint_builtin
                kind == "folder" -> R.string.src_folder_hint_server
                kind == "webdav" -> R.string.src_folder_hint_webdav
                else -> R.string.src_folder_hint_bucket
            })
            AutoField(draft.path, { v -> edit { it.copy(path = v) } }, stringResource(R.string.src_folder), 500, !busy, hint = folderHint, plain = true)
            CheckRow(stringResource(R.string.src_include_subfolders), draft.recursive, !busy) { v -> edit { it.copy(recursive = v) } }
        }
        AutoField(draft.includePatterns, { v -> edit { it.copy(includePatterns = v) } }, stringResource(R.string.src_only_names), 500, !busy,
            hint = stringResource(R.string.src_only_names_hint), plain = true)
        AutoField(draft.excludePatterns, { v -> edit { it.copy(excludePatterns = v) } }, stringResource(R.string.src_skip_names), 500, !busy,
            hint = stringResource(R.string.src_skip_names_hint), plain = true)
        Text(stringResource(R.string.src_file_types), style = MaterialTheme.typography.labelLarge)
        Text(stringResource(R.string.src_file_types_hint), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
        x.sources.fileTypes.forEach { type ->
            CheckRow(words.fileType(type), type in draft.fileTypes, !busy) { on ->
                edit { it.copy(fileTypes = if (on) it.fileTypes + type else it.fileTypes - type) }
            }
        }
        AutoField(draft.maxSizeText, { v -> edit { it.copy(maxSizeText = v) } }, stringResource(R.string.src_largest_file), 3, !busy,
            hint = if (telegram) stringResource(R.string.src_telegram_limit) else "", number = true)
        AutoField(draft.modifiedAfter, { v -> edit { it.copy(modifiedAfter = v) } }, stringResource(R.string.src_changed_after), 10, !busy,
            hint = stringResource(R.string.iso_date_hint), plain = true)

        if (!telegram) {
            HorizontalDivider(color = Tone.divider)
            Text(stringResource(R.string.src_after_import), style = MaterialTheme.typography.titleSmall)
            NativeSourceChoices.AFTER.forEach { value ->
                RadioRow(words.after(value), draft.after == value, enabled = !busy) { edit { it.copy(after = value) } }
            }
            if (draft.after == "move") {
                AutoField(draft.processedPath, { v -> edit { it.copy(processedPath = v) } }, stringResource(R.string.src_processed_folder), 500,
                    !busy, plain = true)
                AutoField(draft.retentionText, { v -> edit { it.copy(retentionText = v) } }, stringResource(R.string.src_delete_after), 4, !busy,
                    hint = stringResource(R.string.src_keeps_them), number = true)
            }
        }

        HorizontalDivider(color = Tone.divider)
        Text(stringResource(R.string.src_file_imported), style = MaterialTheme.typography.titleSmall)
        PickButton(stringResource(R.string.src_add_tags), namesOf(a.tags, draft.tagIds, stringResource(R.string.automation_none)), !busy) {
            picker = "tags"
        }
        PickButton(stringResource(R.string.src_sender), nameOf(a.senders, draft.correspondentId, dontSet), !busy) { picker = "sender" }
        PickButton(stringResource(R.string.src_type), nameOf(a.types, draft.documentTypeId, dontSet), !busy) { picker = "type" }
        if (!telegram) AutoField(draft.pollText, { v -> edit { it.copy(pollText = v) } }, stringResource(R.string.src_check_every), 4, !busy,
            number = true)

        SourceProblem(x.sourceProblem)
        Button(m::saveSource, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy) {
            Text(stringResource(if (draft.editing) R.string.src_save else R.string.src_add))
        }
        OutlinedButton(m::cancelSource, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy) { Text(stringResource(R.string.cancel)) }
    }
}

// ---- Agents ----

@Composable
internal fun AgentsSection(a: NativeAutomationState, m: NativeSourcesManager) {
    val x = a.sources
    val words = m.words
    val busy = x.agentBusy
    var picker by rememberSaveable { mutableStateOf(false) }
    x.confirmRevoke?.let { grant ->
        AlertDialog(onDismissRequest = { x.confirmRevoke = null },
            title = { Text(stringResource(R.string.agent_revoke_title, grant.name)) },
            text = { Text(stringResource(R.string.agent_revoke_help)) },
            confirmButton = { TextButton(m::revokeAgent) { Text(stringResource(R.string.agent_confirm_revoke), color = Tone.danger) } },
            dismissButton = { TextButton({ x.confirmRevoke = null }) { Text(stringResource(R.string.cancel)) } })
    }
    x.removing?.let { grant ->
        AlertDialog(onDismissRequest = m::cancelRemove,
            title = { Text(stringResource(R.string.agent_remove_title, grant.name)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Secret(x.removePassword, { x.removePassword = it }, stringResource(R.string.agent_remove_password), limit = 128, enabled = !busy)
                    SourceProblem(x.removeProblem)
                    if (x.removeError.isNotBlank()) Text(x.removeError, color = Tone.danger)
                }
            },
            confirmButton = {
                TextButton(m::removeAgent, enabled = !busy && x.removePassword.isNotEmpty()) {
                    Text(stringResource(R.string.agent_confirm_remove), color = Tone.danger)
                }
            },
            dismissButton = { TextButton(m::cancelRemove, enabled = !busy) { Text(stringResource(R.string.cancel)) } })
    }
    if (picker) SingleChoiceDialog(stringResource(R.string.agent_document_access), a.tags.map { it.id to stringResource(R.string.agent_only_tag, it.name) },
        x.agentTagId, stringResource(R.string.agent_all_documents), { x.agentTagId = it; picker = false }, { picker = false })

    AutoFeedback(x.agentError, x.agentNotice)
    if (x.newToken.isNotEmpty()) Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Tone.warningContainer)) {
        SecureWhileShown()
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.agent_copy_now), fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.agent_show_once))
            SelectionContainer { Text(x.newToken, fontFamily = FontFamily.Monospace) }
            Button(m::copyToken, Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(if (x.copied) R.string.token_copied else R.string.token_copy))
            }
            Text(stringResource(R.string.agent_mcp_url), style = MaterialTheme.typography.labelLarge)
            SelectionContainer { Text(m.mcpUrl, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
        }
    }
    LoadState(x.agentsLoading, x.agentsLoaded, x.agentsLoadError, m::loadAgents)
    if (!x.agentsLoaded) return
    val active = x.agents.active()
    val inactive = x.agents.inactive()
    val date: (String) -> String = { it.take(10) }

    AutoCard(stringResource(R.string.agent_connected), stringResource(R.string.agent_connected_intro)) {
        if (x.agents.grants.isEmpty()) {
            Text(stringResource(R.string.agent_empty_title), fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.agent_empty_text), color = Tone.muted)
        }
        active.forEachIndexed { index, grant ->
            if (index > 0) HorizontalDivider(color = Tone.divider)
            GrantCard(grant, x, words, date)
            val revoke = stringResource(R.string.agent_revoke_named, grant.name)
            TextButton({ x.confirmRevoke = grant }, Modifier.semantics { contentDescription = revoke }, enabled = !busy) {
                Text(stringResource(R.string.token_revoke), color = Tone.danger)
            }
        }
        if (inactive.isNotEmpty()) {
            HorizontalDivider(color = Tone.divider)
            TextButton({ x.showInactive = !x.showInactive }, Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(if (x.showInactive) R.string.agent_inactive_hide else R.string.agent_inactive_show, inactive.size))
            }
            if (x.showInactive) {
                Text(stringResource(R.string.agent_inactive_intro), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
                inactive.forEach { grant ->
                    GrantCard(grant, x, words, date)
                    val remove = stringResource(R.string.agent_remove_named, grant.name)
                    TextButton({ m.startRemove(grant) }, Modifier.semantics { contentDescription = remove }, enabled = !busy) {
                        Text(stringResource(R.string.automation_remove), color = Tone.danger)
                    }
                }
            }
        }
    }

    AutoCard(stringResource(R.string.agent_activity), stringResource(R.string.agent_activity_intro)) {
        if (x.events.isEmpty()) Text(stringResource(R.string.agent_no_activity), color = Tone.muted)
        x.events.take(x.shownEvents).forEach { event ->
            Column {
                Text("${event.agent} · ${words.tool(event.action)}", fontWeight = FontWeight.SemiBold)
                if (event.documentTitle.isNotBlank()) Text(stringResource(R.string.agent_on_document, event.documentTitle),
                    style = MaterialTheme.typography.bodySmall)
                Text("${words.outcome(event.outcome)} · ${nativeShortTime(event.at)}", style = MaterialTheme.typography.bodySmall, color = Tone.muted)
            }
        }
        val left = x.events.size - x.shownEvents
        if (left > 0) TextButton({ x.shownEvents += 20 }) { Text(stringResource(R.string.agent_show_more, left)) }
    }

    AutoCard(stringResource(R.string.agent_connect), stringResource(R.string.agent_connect_intro)) {
        AutoField(x.agentName, { x.agentName = it }, stringResource(R.string.automation_name), 100, !busy,
            placeholder = stringResource(R.string.agent_name_placeholder))
        Text(stringResource(R.string.agent_permissions), style = MaterialTheme.typography.labelLarge)
        nativeAgentScopeChoices(x.agents.scopes).forEach { scope ->
            CheckRow(words.scope(scope, x.agents.scopes), scope in x.agentScopes, !busy) { on ->
                x.agentScopes = if (on) x.agentScopes + scope else x.agentScopes - scope
            }
        }
        PickButton(stringResource(R.string.agent_document_access),
            a.tags.firstOrNull { it.id == x.agentTagId }?.let { stringResource(R.string.agent_only_tag, it.name) }
                ?: stringResource(R.string.agent_all_documents), !busy) { picker = true }
        AutoField(x.agentDays, { x.agentDays = it }, stringResource(R.string.token_expires_after), 3, !busy,
            hint = stringResource(R.string.agent_days_hint), number = true)
        Secret(x.agentPassword, { x.agentPassword = it }, stringResource(R.string.agent_password), limit = 128, enabled = !busy)
        SourceProblem(x.agentProblem)
        Button(m::createAgent, Modifier.fillMaxWidth().heightIn(min = 48.dp),
            enabled = !busy && x.agentScopes.isNotEmpty() && x.agentPassword.isNotEmpty()) {
            Text(stringResource(if (busy) R.string.agent_creating else R.string.agent_create))
        }
        Text(stringResource(R.string.agent_tip), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
    }
}

@Composable
private fun GrantCard(grant: NativeAgentGrant, x: NativeSourcesState, words: NativeSourcesText, date: (String) -> String) {
    Text(grant.name, fontWeight = FontWeight.SemiBold)
    Text(words.grantState(grant, date), style = MaterialTheme.typography.bodySmall)
    Text(grant.scopes.joinToString(" · ") { words.scope(it, x.agents.scopes) }, style = MaterialTheme.typography.bodySmall, color = Tone.muted)
    if (grant.filterTagName.isNotBlank()) Text(stringResource(R.string.agent_only_tagged, grant.filterTagName), style = MaterialTheme.typography.bodySmall)
    if (grant.lastUsedAt.isNotBlank()) Text(stringResource(R.string.agent_last_used, nativeShortTime(grant.lastUsedAt)),
        style = MaterialTheme.typography.bodySmall, color = Tone.muted)
}

// ---- Search by meaning and learned suggestions ----

@Composable
internal fun SearchSuggestionsSection(x: NativeSourcesState, m: NativeSourcesManager) {
    if (m.admin) SemanticCard(x, m)
    LearningCard(x, m)
}

@Composable
private fun SemanticCard(x: NativeSourcesState, m: NativeSourcesManager) {
    AutoCard(stringResource(R.string.sem_title), stringResource(R.string.sem_intro)) {
        AutoFeedback(x.semanticError, x.semanticNotice)
        if (x.semanticLoading && !x.semanticLoaded) Text(stringResource(R.string.loading))
        val status = x.semantic ?: run {
            if (x.semanticError.isNotBlank()) TextButton(m::loadSemantic, enabled = !x.semanticLoading) { Text(stringResource(R.string.retry)) }
            return@AutoCard
        }
        val draft = x.semanticDraft
        val busy = x.semanticBusy
        Text(stringResource(R.string.sem_where), style = MaterialTheme.typography.labelLarge)
        listOf(
            Triple("off", R.string.sem_mode_off, R.string.sem_mode_off_detail),
            Triple("ollama", R.string.sem_mode_ollama, R.string.sem_mode_ollama_detail),
            Triple("nas", R.string.sem_mode_server, R.string.sem_mode_server_detail),
        ).forEach { (mode, label, detail) ->
            RadioRow(stringResource(label), draft.mode == mode, stringResource(detail), !busy) { x.semanticDraft = draft.copy(mode = mode) }
        }
        if (draft.mode != "off" && !status.databaseSupported) Text(stringResource(R.string.sem_no_pgvector), style = MaterialTheme.typography.bodySmall)
        if (draft.mode == "ollama") AutoField(draft.url, { x.semanticDraft = x.semanticDraft.copy(url = it) }, stringResource(R.string.sem_ollama_address),
            300, !busy, plain = true, placeholder = "http://192.168.1.30:11434")
        if (draft.mode != "off") {
            val default = if (draft.mode == "ollama") status.defaultOllama else status.defaultNas
            AutoField(draft.model, { x.semanticDraft = x.semanticDraft.copy(model = it) }, stringResource(R.string.sem_model), 200, !busy,
                hint = stringResource(if (draft.mode == "ollama") R.string.sem_leave_empty_ollama else R.string.sem_leave_empty, default), plain = true)
            CheckRow(stringResource(R.string.sem_keep_loaded), draft.keep, !busy) { x.semanticDraft = x.semanticDraft.copy(keep = it) }
        }
        SourceProblem(x.semanticProblem)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(m::saveSemantic, Modifier.heightIn(min = 48.dp), enabled = !busy) { Text(stringResource(R.string.save)) }
            if (status.mode != "off") OutlinedButton(m::testSemantic, Modifier.heightIn(min = 48.dp), enabled = !busy) {
                Text(stringResource(R.string.sem_test))
            }
        }
        if (status.mode != "off") {
            val ready = stringResource(R.string.sem_ready, status.indexed ?: 0, status.total) +
                if ((status.waiting ?: 0) > 0) stringResource(R.string.sem_waiting, status.waiting ?: 0) else ""
            Text(ready, style = MaterialTheme.typography.bodySmall, color = Tone.muted)
            if (status.lastError.isNotBlank()) Text(stringResource(R.string.sem_last_problem, status.lastError,
                nativeShortTime(status.lastErrorAt)), style = MaterialTheme.typography.bodySmall, color = Tone.danger)
        }
    }
}

@Composable
private fun LearningCard(x: NativeSourcesState, m: NativeSourcesManager) {
    val model = x.learning
    val words = m.words
    AutoCard(stringResource(R.string.learn_title), stringResource(R.string.learn_intro, nativePercent(model?.threshold ?: 0.6))) {
        if (x.learningError.isNotBlank()) Text(x.learningError, color = Tone.danger)
        if (x.learningNotice.isNotBlank()) Text(x.learningNotice, color = Tone.accent)
        if (x.learningLoading && model == null) Text(stringResource(R.string.loading))
        if (model == null) {
            if (x.learningError.isNotBlank()) TextButton(m::loadLearning, enabled = !x.learningLoading) { Text(stringResource(R.string.retry)) }
            return@AutoCard
        }
        val busy = x.learningBusy
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(model.autoApply, enabled = !busy, role = Role.Checkbox) { m.setAutoApply(it) },
            verticalAlignment = Alignment.CenterVertically) {
            Checkbox(model.autoApply, onCheckedChange = null, enabled = !busy)
            Column(Modifier.padding(start = 12.dp)) {
                Text(stringResource(R.string.learn_auto_title), fontWeight = FontWeight.SemiBold)
                Text(pluralStringResource(R.plurals.learn_auto_intro, model.autoMinTested, model.autoMinTested, nativePercent(model.autoThreshold),
                    nativePercent(model.autoMinPrecision)), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
            }
        }
        Text(when {
            model.running -> stringResource(R.string.learn_learning)
            model.status == "failed" -> stringResource(R.string.learn_failed, model.error)
            model.trainedAt.isNotBlank() -> stringResource(R.string.learn_last, nativeShortTime(model.trainedAt))
            else -> stringResource(R.string.learn_not_learned)
        }, color = if (model.status == "failed") Tone.danger else Tone.ink)
        if (model.trainedAt.isNotBlank()) NativeLearnedKinds.ALL.forEach { kind ->
            val metrics = model.metrics[kind]
            Column {
                Text(words.learnedKind(kind), fontWeight = FontWeight.SemiBold)
                Text(words.learned(kind, metrics), style = MaterialTheme.typography.bodySmall)
                Text(words.auto(metrics, model), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
            }
        }
        OutlinedButton(m::learnNow, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy && !model.running) {
            Text(stringResource(if (model.running) R.string.learn_learning else R.string.learn_now))
        }
    }
}
