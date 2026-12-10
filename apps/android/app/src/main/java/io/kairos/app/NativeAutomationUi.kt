package io.ripiano.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

// ---- Shared pieces ----

@Composable
private fun automationProblemText(problem: NativeAutomationProblem?): String = when (problem) {
    null -> ""
    NativeAutomationProblem.NAME -> stringResource(R.string.automation_problem_name)
    NativeAutomationProblem.DAYS -> stringResource(R.string.wf_problem_days)
    NativeAutomationProblem.ORDER -> stringResource(R.string.automation_problem_order)
    NativeAutomationProblem.TEXT_LONG -> stringResource(R.string.automation_problem_text_long)
    NativeAutomationProblem.TITLE -> stringResource(R.string.wf_problem_title)
    NativeAutomationProblem.TITLE_PLACEHOLDER -> stringResource(R.string.wf_problem_title_placeholder,
        NativeWorkflowChoices.TITLE_PLACEHOLDERS.joinToString(" ") { "{$it}" })
    NativeAutomationProblem.WEBHOOK -> stringResource(R.string.wf_problem_webhook)
    NativeAutomationProblem.EMAIL -> stringResource(R.string.wf_problem_email)
    NativeAutomationProblem.FIELD_VALUE -> stringResource(R.string.wf_problem_field_value)
    NativeAutomationProblem.TOO_MANY_FIELDS -> stringResource(R.string.wf_problem_too_many_fields, NativeWorkflowChoices.MAX_FIELD_VALUES)
    NativeAutomationProblem.TOO_MANY_SHARES -> stringResource(R.string.wf_problem_too_many_shares, NativeWorkflowChoices.MAX_SHARES)
    NativeAutomationProblem.PASSWORDS -> stringResource(R.string.wf_problem_passwords, NativeWorkflowChoices.MAX_PDF_PASSWORDS)
    NativeAutomationProblem.PASSWORDS_TRIGGER -> stringResource(R.string.wf_problem_passwords_trigger)
    NativeAutomationProblem.TOO_MANY_TAGS -> stringResource(R.string.automation_problem_too_many_tags, NativeWorkflowChoices.MAX_TAGS)
    NativeAutomationProblem.HOST -> stringResource(R.string.mail_problem_host)
    NativeAutomationProblem.PORT -> stringResource(R.string.mail_problem_port)
    NativeAutomationProblem.SECURITY, NativeAutomationProblem.CHOICE -> stringResource(R.string.automation_problem_choice)
    NativeAutomationProblem.USERNAME -> stringResource(R.string.mail_problem_username)
    NativeAutomationProblem.PASSWORD_REQUIRED -> stringResource(R.string.mail_problem_password_required)
    NativeAutomationProblem.PASSWORD_LONG -> stringResource(R.string.mail_problem_password_long)
    NativeAutomationProblem.MAILBOX -> stringResource(R.string.mail_problem_mailbox)
    NativeAutomationProblem.FOLDER -> stringResource(R.string.mail_problem_folder)
    NativeAutomationProblem.MAX_AGE -> stringResource(R.string.mail_problem_max_age)
    NativeAutomationProblem.MOVE_TO -> stringResource(R.string.mail_problem_move_to)
}

@Composable
internal fun AutoCard(title: String, intro: String = "", content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Tone.card)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (intro.isNotBlank()) Text(intro, color = Tone.muted, style = MaterialTheme.typography.bodySmall)
            content()
        }
    }
}

@Composable
private fun Feedback(error: String, notice: String) {
    if (error.isNotBlank()) Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Tone.dangerContainer)) {
        Text(error, Modifier.padding(14.dp), color = Tone.danger)
    }
    if (notice.isNotBlank()) Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Tone.successContainer)) {
        Text(notice, Modifier.padding(14.dp), color = Tone.accent)
    }
}

/** Shared with the Sources, Agents, and Search tabs, whose files have their own private helpers of these names. */
@Composable
internal fun AutoFeedback(error: String, notice: String) = Feedback(error, notice)

@Composable
internal fun AutoExplanation(text: String, onDismiss: (() -> Unit)? = null) = Explanation(text, onDismiss)

@Composable
internal fun AutoField(value: String, onChange: (String) -> Unit, label: String, limit: Int, enabled: Boolean = true, hint: String = "",
                       number: Boolean = false, plain: Boolean = false, lines: Int = 1, placeholder: String = "") =
    Field(value, onChange, label, limit, enabled, hint, number, plain, lines, placeholder)

@Composable
private fun Problem(problem: NativeAutomationProblem?) {
    val text = automationProblemText(problem)
    if (text.isNotEmpty()) Text(text, color = Tone.danger)
}

@Composable
private fun Explanation(text: String, onDismiss: (() -> Unit)? = null) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Tone.warningContainer)) {
        Column(Modifier.padding(16.dp)) {
            Text(text)
            if (onDismiss != null) TextButton(onDismiss, Modifier.align(Alignment.End)) { Text(stringResource(R.string.close)) }
        }
    }
}

/** A row of short fixed choices, like the PWA's Segmented pills. */
@Composable
internal fun Pills(label: String, options: List<Pair<String, String>>, selected: String, enabled: Boolean = true, onSelect: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (label.isNotBlank()) Text(label, style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (value, text) ->
                FilterChip(selected = selected == value, onClick = { onSelect(value) }, enabled = enabled, label = { Text(text) })
            }
        }
    }
}

@Composable
internal fun CheckRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Text(label, Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun Field(value: String, onChange: (String) -> Unit, label: String, limit: Int, enabled: Boolean = true, hint: String = "",
                  number: Boolean = false, plain: Boolean = false, lines: Int = 1, placeholder: String = "") {
    OutlinedTextField(value, { onChange(it.take(limit)) }, Modifier.fillMaxWidth(), label = { Text(label) }, enabled = enabled,
        singleLine = lines == 1, minLines = lines,
        placeholder = if (placeholder.isNotEmpty()) { { Text(placeholder) } } else null,
        supportingText = if (hint.isNotEmpty()) { { Text(hint) } } else null,
        keyboardOptions = when {
            number -> KeyboardOptions(keyboardType = KeyboardType.Number)
            plain -> KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri)
            else -> KeyboardOptions.Default
        })
}

/** A button that shows the current choice and opens a picker. */
@Composable
internal fun PickButton(label: String, value: String, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(onClick, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = enabled) {
        Column(Modifier.fillMaxWidth()) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = Tone.muted)
            Text(value)
        }
    }
}

@Composable
internal fun SingleChoiceDialog(title: String, options: List<Pair<String, String>>, selected: String, none: String?,
                               onPick: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = {
        LazyColumn {
            val all = (if (none != null) listOf("" to none) else emptyList()) + options
            items(all, key = { it.first.ifEmpty { "\u0000none" } }) { (value, label) ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected == value, role = Role.RadioButton) { onPick(value) },
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected == value, onClick = null)
                    Text(label, Modifier.padding(start = 12.dp))
                }
            }
        }
    }, confirmButton = {}, dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } })
}

@Composable
internal fun MultiChoiceDialog(title: String, options: List<Pair<String, String>>, selected: List<String>, onChange: (List<String>) -> Unit,
                              onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = {
        LazyColumn {
            items(options, key = { it.first }) { (value, label) ->
                val checked = value in selected
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Checkbox) {
                    onChange(if (checked) selected - value else selected + value)
                }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked, onCheckedChange = null)
                    Text(label, Modifier.padding(start = 12.dp))
                }
            }
        }
    }, confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.automation_done)) } })
}

private fun List<NativeFilingItem>.options() = map { it.id to it.name }

private fun nameOf(items: List<NativeFilingItem>, id: String, fallback: String) =
    if (id.isEmpty()) fallback else items.firstOrNull { it.id == id }?.name ?: "…"

private fun namesOf(items: List<NativeFilingItem>, ids: List<String>, fallback: String) =
    if (ids.isEmpty()) fallback else ids.joinToString(", ") { id -> items.firstOrNull { it.id == id }?.name ?: "…" }

// ---- Screen ----

/** Workflows and Email intake, opened from the Library menu. */
@Composable
internal fun AutomationScreen(state: NativeState, actions: NativeAutomationManager) {
    val a = state.automation
    BackHandler {
        when {
            a.draft != null -> actions.cancelWorkflow()
            a.accountDraft != null -> actions.cancelAccount()
            a.ruleDraft != null -> actions.cancelRule()
            a.sources.sourceDraft != null -> actions.more.cancelSource()
            a.sources.removing != null -> actions.more.cancelRemove()
            else -> actions.close()
        }
    }
    a.confirmDeleteFlow?.let { flow ->
        AlertDialog(onDismissRequest = { a.confirmDeleteFlow = null },
            title = { Text(stringResource(R.string.wf_remove_title, flow.name)) },
            text = { Text(stringResource(R.string.wf_remove_help)) },
            confirmButton = { TextButton(actions::deleteWorkflow) { Text(stringResource(R.string.automation_remove), color = Tone.danger) } },
            dismissButton = { TextButton({ a.confirmDeleteFlow = null }) { Text(stringResource(R.string.automation_keep)) } })
    }
    a.confirmDeleteAccount?.let { account ->
        AlertDialog(onDismissRequest = { a.confirmDeleteAccount = null },
            title = { Text(stringResource(R.string.mail_remove_mailbox_title, account.name)) },
            text = { Text(stringResource(R.string.mail_remove_mailbox_help)) },
            confirmButton = { TextButton(actions::deleteAccount) { Text(stringResource(R.string.automation_remove), color = Tone.danger) } },
            dismissButton = { TextButton({ a.confirmDeleteAccount = null }) { Text(stringResource(R.string.automation_keep)) } })
    }
    a.confirmDeleteRule?.let { rule ->
        AlertDialog(onDismissRequest = { a.confirmDeleteRule = null },
            title = { Text(stringResource(R.string.mail_remove_rule_title, rule.name)) },
            text = { Text(stringResource(R.string.mail_remove_rule_help)) },
            confirmButton = { TextButton(actions::deleteRule) { Text(stringResource(R.string.automation_remove), color = Tone.danger) } },
            dismissButton = { TextButton({ a.confirmDeleteRule = null }) { Text(stringResource(R.string.automation_keep)) } })
    }
    a.runFor?.let { RunDialog(it, a, actions) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(actions::close) { Text(stringResource(R.string.back)) }
            Row(Modifier.weight(1f)) {}
            if (actions.tabAllowed(a.tab)) TextButton(actions::refresh) { Text(stringResource(R.string.refresh)) }
        }
        Text(stringResource(R.string.automation_title), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.automation_intro), color = Tone.muted)
        val editing = a.draft != null || a.accountDraft != null || a.ruleDraft != null || a.sources.sourceDraft != null
        if (!editing) Pills("", listOf("workflows" to stringResource(R.string.wf_title), "mail" to stringResource(R.string.mail_title),
            "sources" to stringResource(R.string.src_title), "agents" to stringResource(R.string.agent_title),
            "ai" to stringResource(R.string.ai_title)), a.tab) {
            actions.tab(it)
        }
        if (!actions.tabAllowed(a.tab)) {
            Explanation(stringResource(R.string.automation_sign_in_directly))
            return@Column
        }
        when (a.tab) {
            "mail" -> MailSection(a, actions)
            "sources" -> SourcesSection(a, actions.more)
            "agents" -> AgentsSection(a, actions.more)
            "ai" -> SearchSuggestionsSection(a.sources, actions.more)
            else -> WorkflowsSection(a, actions)
        }
    }
}

// ---- Workflows ----

@Composable
private fun WorkflowsSection(a: NativeAutomationState, actions: NativeAutomationManager) {
    val draft = a.draft
    if (draft != null) {
        WorkflowEditor(draft, a, actions)
        return
    }
    Feedback(a.flowError, a.flowNotice)
    if (a.flowsLoading && !a.flowsLoaded) Text(stringResource(R.string.loading))
    if (a.flowsLoadError.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
        Text(a.flowsLoadError, Modifier.weight(1f), color = Tone.danger)
        TextButton(actions::loadWorkflows, enabled = !a.flowsLoading) { Text(stringResource(R.string.retry)) }
    }
    if (!a.flowsLoaded) return
    val recipeNames = mapOf(
        NativeWorkflowRecipe.TAG to (R.string.wf_recipe_tag to R.string.wf_recipe_tag_name),
        NativeWorkflowRecipe.REMINDER to (R.string.wf_recipe_reminder to R.string.wf_recipe_reminder_name),
        NativeWorkflowRecipe.NOTIFY to (R.string.wf_recipe_notify to R.string.wf_recipe_notify_name),
        NativeWorkflowRecipe.UNLOCK to (R.string.wf_recipe_unlock to R.string.wf_recipe_unlock_name),
        NativeWorkflowRecipe.TITLE to (R.string.wf_recipe_title to R.string.wf_recipe_title_name),
    )
    val reminderNote = stringResource(R.string.wf_recipe_reminder_note)
    val resolved = recipeNames.mapValues { (_, ids) -> stringResource(ids.first) to stringResource(ids.second) }
    AutoCard(stringResource(R.string.wf_start_recipe)) {
        resolved.forEach { (recipe, texts) ->
            OutlinedButton({ actions.startWorkflow(nativeWorkflowRecipe(recipe, texts.second, reminderNote)) },
                Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !a.flowBusy) { Text(texts.first) }
        }
        Button({ actions.startWorkflow(NativeWorkflowDraft()) }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !a.flowBusy) {
            Text(stringResource(R.string.wf_create_blank))
        }
    }
    val words = actions.words
    val names = actions.names()
    AutoCard(stringResource(R.string.wf_yours), stringResource(R.string.wf_yours_intro)) {
        if (a.flows.workflows.isEmpty()) {
            Text(stringResource(R.string.wf_empty_title), fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.wf_empty_text), color = Tone.muted)
        }
        a.flows.workflows.forEachIndexed { index, flow ->
            if (index > 0) HorizontalDivider(color = Tone.divider)
            Text(flow.name + if (!flow.enabled) stringResource(R.string.automation_paused_suffix) else "", fontWeight = FontWeight.SemiBold)
            Text(words.workflow(flow, names))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton({ actions.toggleWorkflow(flow) }, enabled = !a.flowBusy) {
                    Text(stringResource(if (flow.enabled) R.string.automation_pause else R.string.automation_resume))
                }
                TextButton({ actions.editWorkflow(flow) }, enabled = !a.flowBusy) { Text(stringResource(R.string.automation_edit)) }
                TextButton({ actions.openRun(flow) }, enabled = !a.flowBusy) { Text(stringResource(R.string.wf_run_now)) }
                TextButton({ a.confirmDeleteFlow = flow }, enabled = !a.flowBusy) {
                    Text(stringResource(R.string.automation_remove), color = Tone.danger)
                }
            }
        }
    }
    RecentRuns(a, actions)
}

@Composable
private fun RecentRuns(a: NativeAutomationState, actions: NativeAutomationManager) {
    val failures = a.flows.failures
    AutoCard(stringResource(R.string.wf_recent_runs), stringResource(R.string.wf_recent_runs_intro)) {
        if (failures > 0) {
            Text(pluralStringResource(R.plurals.wf_recent_problems, failures, failures), color = Tone.danger)
            FilterChip(selected = a.onlyProblems, onClick = { a.onlyProblems = !a.onlyProblems },
                label = { Text(stringResource(R.string.automation_only_problems)) })
        }
        val runs = if (a.onlyProblems && failures > 0) a.flows.runs.filter { it.failed } else a.flows.runs
        if (runs.isEmpty()) Text(stringResource(R.string.wf_no_runs), color = Tone.muted)
        val words = actions.words
        runs.forEachIndexed { index, run ->
            if (index > 0) HorizontalDivider(color = Tone.divider)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(run.workflow, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                Text(words.runStatus(run.status), color = if (run.failed) Tone.danger else if (run.status == "skipped") Tone.muted else Tone.accent,
                    style = MaterialTheme.typography.labelLarge)
            }
            Text(nativeShortTime(run.createdAt), color = Tone.muted, style = MaterialTheme.typography.bodySmall)
            if (run.documentId.isNotBlank()) TextButton({ actions.openRunDocument(run.documentId) }, Modifier.heightIn(min = 48.dp)) {
                Text(run.documentTitle.ifBlank { stringResource(R.string.wf_untitled_document) })
            }
            if (run.detail.isNotBlank()) Text(run.detail, color = if (run.failed) Tone.danger else Tone.ink,
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun RunDialog(flow: NativeWorkflow, a: NativeAutomationState, actions: NativeAutomationManager) {
    AlertDialog(onDismissRequest = { if (!a.runBusy) a.runFor = null }, title = { Text(stringResource(R.string.wf_run_title, flow.name)) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.wf_run_help), style = MaterialTheme.typography.bodySmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(a.runSearch, { a.runSearch = it.take(200) }, Modifier.weight(1f), singleLine = true,
                    label = { Text(stringResource(R.string.search)) })
                TextButton(actions::searchRunDocuments, enabled = !a.runSearching) { Text(stringResource(R.string.search)) }
            }
            if (a.runSearching) Text(stringResource(R.string.loading))
            if (a.runError.isNotBlank()) Text(a.runError, color = Tone.danger)
            if (a.runMessage.isNotBlank()) Text(a.runMessage, color = Tone.accent)
            if (!a.runSearching && a.runResults.isEmpty() && a.runError.isBlank()) Text(stringResource(R.string.wf_run_no_documents), color = Tone.muted)
            LazyColumn(Modifier.heightIn(max = 280.dp)) {
                items(a.runResults, key = { it.id }) { document ->
                    TextButton({ actions.runOn(document) }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !a.runBusy) {
                        Text(document.title.ifBlank { stringResource(R.string.wf_untitled_document) }, Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }, confirmButton = { TextButton({ a.runFor = null }, enabled = !a.runBusy) { Text(stringResource(R.string.close)) } })
}

@Composable
private fun WorkflowEditor(draft: NativeWorkflowDraft, a: NativeAutomationState, actions: NativeAutomationManager) {
    val flow = draft.flow
    val busy = a.flowBusy
    var picker by remember { mutableStateOf("") }
    fun update(change: (NativeWorkflow) -> NativeWorkflow) { a.draft = a.draft?.let { it.copy(flow = change(it.flow)) } }
    val words = actions.words
    val any = stringResource(R.string.wf_any)
    val dontChange = stringResource(R.string.wf_dont_change)
    val none = stringResource(R.string.automation_none)

    when (picker) {
        "filterTag" -> SingleChoiceDialog(stringResource(R.string.wf_have_tag), a.tags.options(), flow.filterTagId, any,
            { id -> update { it.copy(filterTagId = id) }; picker = "" }) { picker = "" }
        "filterSender" -> SingleChoiceDialog(stringResource(R.string.wf_have_sender), a.senders.options(), flow.filterCorrespondentId, any,
            { id -> update { it.copy(filterCorrespondentId = id) }; picker = "" }) { picker = "" }
        "filterType" -> SingleChoiceDialog(stringResource(R.string.wf_have_type), a.types.options(), flow.filterDocumentTypeId, any,
            { id -> update { it.copy(filterDocumentTypeId = id) }; picker = "" }) { picker = "" }
        "addTags" -> MultiChoiceDialog(stringResource(R.string.wf_add_tags), a.tags.options(), flow.addTagIds,
            { ids -> update { it.copy(addTagIds = ids) } }) { picker = "" }
        "removeTags" -> MultiChoiceDialog(stringResource(R.string.wf_remove_tags), a.tags.options(), flow.removeTagIds,
            { ids -> update { it.copy(removeTagIds = ids) } }) { picker = "" }
        "setSender" -> SingleChoiceDialog(stringResource(R.string.wf_set_sender), a.senders.options(), flow.setCorrespondentId, dontChange,
            { id -> update { it.copy(setCorrespondentId = id) }; picker = "" }) { picker = "" }
        "setType" -> SingleChoiceDialog(stringResource(R.string.wf_set_type), a.types.options(), flow.setDocumentTypeId, dontChange,
            { id -> update { it.copy(setDocumentTypeId = id) }; picker = "" }) { picker = "" }
        "setPath" -> SingleChoiceDialog(stringResource(R.string.wf_set_path), a.paths.options(), flow.setStoragePathId, dontChange,
            { id -> update { it.copy(setStoragePathId = id) }; picker = "" }) { picker = "" }
    }

    AutoCard(stringResource(if (draft.editing) R.string.wf_edit else R.string.wf_new)) {
        Card(colors = CardDefaults.cardColors(containerColor = Tone.selected), shape = RoundedCornerShape(12.dp)) {
            Column(Modifier.padding(12.dp)) {
                Text(stringResource(R.string.wf_preview), fontWeight = FontWeight.SemiBold)
                Text(words.workflow(draft.preview(), actions.names()))
            }
        }
        Field(flow.name, { v -> update { it.copy(name = v) } }, stringResource(R.string.automation_name), 100, !busy,
            placeholder = stringResource(R.string.wf_name_placeholder))
        Pills(stringResource(R.string.wf_runs), NativeWorkflowChoices.TRIGGERS.map { it to words.trigger(it) }, flow.trigger, !busy) { v ->
            update { it.copy(trigger = v) }
        }
        if (flow.trigger == "scheduled") {
            Field(draft.daysText, { v -> a.draft = a.draft?.copy(daysText = v.filter { it.isDigit() || it == '-' }) },
                stringResource(R.string.wf_days_after), 6, !busy, stringResource(R.string.wf_negative_hint), number = true)
            Pills(stringResource(R.string.wf_counting_from), NativeWorkflowChoices.DATE_FIELDS.map { it to words.dateField(it) },
                flow.scheduleField, !busy) { v -> update { it.copy(scheduleField = v) } }
        }
    }

    AutoCard(stringResource(R.string.wf_only_documents), stringResource(R.string.automation_all_optional)) {
        Field(flow.filterText, { v -> update { it.copy(filterText = v) } }, stringResource(R.string.wf_mention), 200, !busy,
            stringResource(R.string.wf_mention_hint))
        PickButton(stringResource(R.string.wf_have_tag), nameOf(a.tags, flow.filterTagId, any), !busy) { picker = "filterTag" }
        PickButton(stringResource(R.string.wf_have_sender), nameOf(a.senders, flow.filterCorrespondentId, any), !busy) { picker = "filterSender" }
        PickButton(stringResource(R.string.wf_have_type), nameOf(a.types, flow.filterDocumentTypeId, any), !busy) { picker = "filterType" }
        Field(flow.filterFilename, { v -> update { it.copy(filterFilename = v) } }, stringResource(R.string.wf_file_name), 200, !busy,
            plain = true, placeholder = "fattura*.pdf")
        Text(stringResource(R.string.wf_came_from), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NativeWorkflowChoices.SOURCES.forEach { source ->
                val selected = source in flow.filterSources
                FilterChip(selected = selected, enabled = !busy, label = { Text(words.source(source)) }, modifier = Modifier.heightIn(min = 48.dp),
                    onClick = { update { it.copy(filterSources = if (selected) it.filterSources - source else it.filterSources + source) } })
            }
        }
    }

    AutoCard(stringResource(R.string.wf_then)) {
        if (a.tags.isNotEmpty()) {
            PickButton(stringResource(R.string.wf_add_tags), namesOf(a.tags, flow.addTagIds, none), !busy) { picker = "addTags" }
            PickButton(stringResource(R.string.wf_remove_tags), namesOf(a.tags, flow.removeTagIds, none), !busy) { picker = "removeTags" }
        }
        PickButton(stringResource(R.string.wf_set_sender), nameOf(a.senders, flow.setCorrespondentId, dontChange), !busy) { picker = "setSender" }
        PickButton(stringResource(R.string.wf_set_type), nameOf(a.types, flow.setDocumentTypeId, dontChange), !busy) { picker = "setType" }
        if (a.paths.isNotEmpty() || flow.setStoragePathId.isNotEmpty())
            PickButton(stringResource(R.string.wf_set_path), nameOf(a.paths, flow.setStoragePathId, dontChange), !busy) { picker = "setPath" }
        Field(flow.titleTemplate, { v -> update { it.copy(titleTemplate = v) } }, stringResource(R.string.wf_set_title), 200, !busy,
            stringResource(R.string.wf_title_hint, NativeWorkflowChoices.TITLE_PLACEHOLDERS.joinToString(" ") { "{$it}" }), plain = true,
            placeholder = "{correspondent} {document_type} {date}")
        if (a.fields.isNotEmpty()) CustomFieldActions(flow, a, busy, ::update)
        CheckRow(stringResource(R.string.wf_mark_needs_action), flow.setNeedsAction, !busy) { v -> update { it.copy(setNeedsAction = v) } }
        if (flow.setNeedsAction) Field(flow.actionNote, { v -> update { it.copy(actionNote = v) } }, stringResource(R.string.wf_what_needs_doing),
            500, !busy)
        Field(flow.addNote, { v -> update { it.copy(addNote = v) } }, stringResource(R.string.wf_add_note), 2000, !busy, lines = 2)
        ShareActions(flow, a, busy, ::update)
        Field(flow.webhookUrl, { v -> update { it.copy(webhookUrl = v) } }, stringResource(R.string.wf_call_webhook), 500, !busy,
            stringResource(R.string.wf_webhook_hint), plain = true, placeholder = "https://")
        Field(flow.emailTo, { v -> update { it.copy(emailTo = v) } }, stringResource(R.string.wf_email), 500, !busy,
            stringResource(R.string.wf_email_hint), plain = true)
        if (flow.emailTo.isNotBlank()) CheckRow(stringResource(R.string.wf_attach_original), flow.emailAttach, !busy) { v ->
            update { it.copy(emailAttach = v) }
        }
        if (flow.trigger == "added") {
            OutlinedTextField(draft.pdfPasswordsText, { v -> a.draft = a.draft?.copy(pdfPasswordsText = v.take(4200)) }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.wf_unlock_pdfs)) }, minLines = 2, enabled = !busy && !draft.clearPdfPasswords,
                placeholder = if (flow.pdfPasswordCount > 0) { { Text(stringResource(R.string.wf_replace_passwords)) } } else null,
                supportingText = { Text(stringResource(R.string.wf_unlock_hint)) },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Password))
            if (flow.pdfPasswordCount > 0) CheckRow(pluralStringResource(R.plurals.wf_forget_passwords, flow.pdfPasswordCount, flow.pdfPasswordCount),
                draft.clearPdfPasswords, !busy) { v -> a.draft = a.draft?.copy(clearPdfPasswords = v) }
        } else if (flow.pdfPasswordCount > 0) {
            Text(pluralStringResource(R.plurals.wf_passwords_cleared, flow.pdfPasswordCount, flow.pdfPasswordCount), color = Tone.muted)
        }
    }

    AutoCard(stringResource(R.string.automation_order)) {
        Field(draft.orderText, { v -> a.draft = a.draft?.copy(orderText = v.filter(Char::isDigit)) }, stringResource(R.string.automation_order), 5,
            !busy, stringResource(R.string.automation_order_hint), number = true)
        Problem(a.draftProblem)
        if (a.flowError.isNotBlank()) Text(a.flowError, color = Tone.danger)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(actions::saveWorkflow, Modifier.heightIn(min = 48.dp), enabled = !busy) {
                Text(stringResource(if (draft.editing) R.string.wf_save else R.string.wf_create))
            }
            TextButton(actions::cancelWorkflow, Modifier.heightIn(min = 48.dp), enabled = !busy) { Text(stringResource(R.string.cancel)) }
        }
    }
}

@Composable
private fun CustomFieldActions(flow: NativeWorkflow, a: NativeAutomationState, busy: Boolean, update: ((NativeWorkflow) -> NativeWorkflow) -> Unit) {
    var open by rememberSaveable { mutableStateOf(flow.setCustomFields.isNotEmpty()) }
    val count = flow.setCustomFields.size
    TextButton({ open = !open }, Modifier.heightIn(min = 48.dp)) {
        Text(stringResource(R.string.wf_set_fields) + if (count > 0) " ($count)" else "")
    }
    if (!open) return
    Text(stringResource(R.string.wf_fields_hint), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
    a.fields.forEach { field ->
        val entry = flow.setCustomFields.firstOrNull { it.fieldId == field.id }
        CheckRow(field.name, entry != null, !busy) { on ->
            update {
                it.copy(setCustomFields = if (!on) it.setCustomFields.filter { e -> e.fieldId != field.id }
                else it.setCustomFields + NativeWorkflowFieldValue(field.id, if (field.kind == "boolean") "true" else "", field.kind == "boolean"))
            }
        }
        if (entry != null) {
            fun setValue(value: String) = update {
                it.copy(setCustomFields = it.setCustomFields.map { e -> if (e.fieldId == field.id) e.copy(value = value) else e })
            }
            val label = stringResource(R.string.wf_field_value, field.name)
            if (field.kind == "boolean") Pills(label, listOf("true" to stringResource(R.string.wf_yes), "false" to stringResource(R.string.wf_no)),
                if (entry.value == "true") "true" else "false", !busy) { setValue(it) }
            else OutlinedTextField(entry.value, { setValue(it.take(500)) }, Modifier.fillMaxWidth(), label = { Text(label) }, enabled = !busy,
                singleLine = true, placeholder = if (field.kind == "date") { { Text("YYYY-MM-DD") } } else null,
                keyboardOptions = KeyboardOptions(keyboardType = if (field.kind == "number") KeyboardType.Decimal else KeyboardType.Text))
        }
    }
}

@Composable
private fun ShareActions(flow: NativeWorkflow, a: NativeAutomationState, busy: Boolean, update: ((NativeWorkflow) -> NativeWorkflow) -> Unit) {
    val people = a.people.people.filter { it.username != a.me }
    val targets = people.map { Triple("person", it.id, it.label) } +
        a.people.groups.map { Triple("group", it.id, stringResource(R.string.wf_group_name, it.name)) }
    if (targets.isEmpty()) return
    var open by rememberSaveable { mutableStateOf(flow.shareWith.isNotEmpty()) }
    val count = flow.shareWith.size
    TextButton({ open = !open }, Modifier.heightIn(min = 48.dp)) {
        Text(stringResource(R.string.wf_share_with) + if (count > 0) " ($count)" else "")
    }
    if (!open) return
    Text(stringResource(R.string.wf_share_hint), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
    val levels = listOf("" to stringResource(R.string.wf_dont_share), "view" to stringResource(R.string.wf_can_view),
        "edit" to stringResource(R.string.wf_can_edit))
    targets.forEach { (kind, id, name) ->
        val level = flow.shareWith.firstOrNull { it.kind == kind && it.id == id }?.level ?: ""
        Pills(name, levels, level, !busy) { value ->
            update {
                val others = it.shareWith.filter { s -> !(s.kind == kind && s.id == id) }
                it.copy(shareWith = if (value.isEmpty()) others else others + NativeWorkflowShare(kind, id, value))
            }
        }
    }
}

// ---- Email ----

@Composable
private fun MailSection(a: NativeAutomationState, actions: NativeAutomationManager) {
    a.accountDraft?.let { AccountEditor(it, a, actions); return }
    a.ruleDraft?.let { RuleEditor(it, a, actions); return }
    Feedback(a.mailError, a.mailNotice)
    if (a.oauthOpened) Explanation(stringResource(R.string.mail_oauth_opened)) { a.oauthOpened = false }
    if (a.mailLoading && !a.mailLoaded) Text(stringResource(R.string.loading))
    if (a.mailLoadError.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
        Text(a.mailLoadError, Modifier.weight(1f), color = Tone.danger)
        TextButton(actions::loadMail, enabled = !a.mailLoading) { Text(stringResource(R.string.retry)) }
    }
    if (!a.mailLoaded) return
    val words = actions.words
    val busy = a.mailBusy
    val accounts = a.mail.accounts

    AutoCard(stringResource(R.string.mail_mailboxes), stringResource(R.string.mail_mailboxes_intro)) {
        if (accounts.isEmpty()) {
            Text(stringResource(R.string.mail_no_mailbox), fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.mail_no_mailbox_text), color = Tone.muted)
        }
        accounts.forEachIndexed { index, account ->
            if (index > 0) HorizontalDivider(color = Tone.divider)
            val waiting = account.id in a.waiting
            Text(account.name + if (!account.enabled) stringResource(R.string.automation_paused_suffix) else "", fontWeight = FontWeight.SemiBold)
            Text(words.accountLine(account), style = MaterialTheme.typography.bodySmall)
            Text(words.accountStatus(account, waiting, ::nativeShortTime),
                color = if (account.lastError.isNotBlank() && !account.checking && !waiting) Tone.danger else Tone.muted,
                style = MaterialTheme.typography.bodySmall)
            a.testResults[account.id]?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton({ actions.testAccount(account) }, enabled = !busy) { Text(stringResource(R.string.mail_test)) }
                TextButton({ actions.checkAccount(account) }, enabled = !busy && !account.checking && !waiting && account.enabled) {
                    Text(stringResource(R.string.mail_check_now))
                }
                TextButton({ actions.toggleAccount(account) }, enabled = !busy) {
                    Text(stringResource(if (account.enabled) R.string.automation_pause else R.string.automation_resume))
                }
                if (account.auth == "password") TextButton({ actions.editAccount(account) }, enabled = !busy) {
                    Text(stringResource(R.string.automation_edit))
                }
                TextButton({ a.confirmDeleteAccount = account }, enabled = !busy) {
                    Text(stringResource(R.string.automation_remove), color = Tone.danger)
                }
            }
        }
    }

    AutoCard(stringResource(R.string.mail_connect)) {
        if (a.mail.oauthProviders.isNotEmpty()) {
            a.mail.oauthProviders.forEach { provider ->
                OutlinedButton({ actions.startOAuth(provider) }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy) {
                    Text(stringResource(R.string.mail_sign_in_with, words.provider(provider.id)))
                }
            }
            Text(stringResource(R.string.mail_oauth_browser_note), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
            Text(stringResource(R.string.mail_or_app_password), style = MaterialTheme.typography.bodySmall)
        } else Text(stringResource(R.string.mail_imap_hint), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
        Button(actions::startAccount, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy) {
            Text(stringResource(R.string.mail_add_imap))
        }
    }

    AutoCard(stringResource(R.string.mail_rules), stringResource(R.string.mail_rules_intro)) {
        val rules = a.mail.rules
        if (rules.isEmpty()) Text(stringResource(if (accounts.isEmpty()) R.string.mail_connect_first else R.string.mail_add_rule_to_start), color = Tone.muted)
        rules.forEachIndexed { index, rule ->
            if (index > 0) HorizontalDivider(color = Tone.divider)
            val mailbox = accounts.firstOrNull { it.id == rule.accountId }?.name ?: stringResource(R.string.mail_mailbox)
            Text(rule.name + if (!rule.enabled) stringResource(R.string.automation_paused_suffix) else "", fontWeight = FontWeight.SemiBold)
            Text(words.ruleScope(rule, mailbox), style = MaterialTheme.typography.bodySmall)
            Text(words.ruleFilters(rule), style = MaterialTheme.typography.bodySmall)
            Text(words.ruleImports(rule), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton({ actions.toggleRule(rule) }, enabled = !busy) {
                    Text(stringResource(if (rule.enabled) R.string.automation_pause else R.string.automation_resume))
                }
                TextButton({ actions.editRule(rule) }, enabled = !busy) { Text(stringResource(R.string.automation_edit)) }
                TextButton({ a.confirmDeleteRule = rule }, enabled = !busy) {
                    Text(stringResource(R.string.automation_remove), color = Tone.danger)
                }
            }
        }
        if (accounts.isNotEmpty()) Button(actions::startRule, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy) {
            Text(stringResource(R.string.mail_add_a_rule))
        }
    }

    AutoCard(stringResource(R.string.mail_recent), stringResource(R.string.mail_recent_intro)) {
        val failures = a.mail.recent.count { it.failed }
        if (failures > 0) Text(pluralStringResource(R.plurals.mail_recent_problems, failures, failures), color = Tone.danger)
        if (a.mail.recent.isEmpty()) Text(stringResource(R.string.mail_no_mail), color = Tone.muted)
        a.mail.recent.forEachIndexed { index, item ->
            if (index > 0) HorizontalDivider(color = Tone.divider)
            Text("${item.rule} · ${item.sender.ifBlank { item.account }}", style = MaterialTheme.typography.bodySmall, color = Tone.muted)
            Text(item.subject.ifBlank { stringResource(R.string.mail_no_subject) }, fontWeight = FontWeight.SemiBold)
            Text("${words.processedResult(item)} · ${nativeShortTime(item.processedAt)}", style = MaterialTheme.typography.bodySmall,
                color = if (item.failed) Tone.danger else Tone.ink)
        }
    }
}

@Composable
private fun AccountEditor(draft: NativeMailAccountDraft, a: NativeAutomationState, actions: NativeAutomationManager) {
    val busy = a.mailBusy
    fun update(change: (NativeMailAccountDraft) -> NativeMailAccountDraft) { a.accountDraft = a.accountDraft?.let(change) }
    val words = actions.words
    AutoCard(stringResource(if (draft.editing) R.string.mail_edit_mailbox else R.string.mail_connect_mailbox), stringResource(R.string.mail_imap_hint)) {
        Field(draft.name, { v -> update { it.copy(name = v) } }, stringResource(R.string.automation_name), 100, !busy,
            placeholder = stringResource(R.string.mail_name_placeholder))
        Field(draft.host, { v -> update { it.copy(host = v.trim()) } }, stringResource(R.string.mail_imap_server), 255, !busy, plain = true,
            placeholder = "imap.example.com")
        Pills(stringResource(R.string.mail_security), NativeMailChoices.SECURITY.map { it to words.security(it) }, draft.security, !busy) { v ->
            update { it.copy(security = v, portText = NativeMailChoices.defaultPort(v).toString()) }
        }
        if (draft.security == "none") Explanation(stringResource(R.string.mail_no_security_warning))
        Field(draft.portText, { v -> update { it.copy(portText = v.filter(Char::isDigit)) } }, stringResource(R.string.mail_port), 5, !busy, number = true)
        Field(draft.username, { v -> update { it.copy(username = v) } }, stringResource(R.string.username), 255, !busy, plain = true)
        OutlinedTextField(draft.password, { v -> update { it.copy(password = v.take(500)) } }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.password)) }, enabled = !busy, singleLine = true,
            supportingText = if (draft.editing) { { Text(stringResource(R.string.mail_keep_password)) } } else null,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
        Text(stringResource(R.string.mail_passwords_tip), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
        Problem(a.accountProblem)
        if (a.mailError.isNotBlank()) Text(a.mailError, color = Tone.danger)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(actions::saveAccount, Modifier.heightIn(min = 48.dp), enabled = !busy) {
                Text(stringResource(if (draft.editing) R.string.mail_save_and_test else R.string.mail_connect_and_test))
            }
            TextButton(actions::cancelAccount, Modifier.heightIn(min = 48.dp), enabled = !busy) { Text(stringResource(R.string.cancel)) }
        }
    }
}

@Composable
private fun RuleEditor(draft: NativeMailRuleDraft, a: NativeAutomationState, actions: NativeAutomationManager) {
    val busy = a.mailBusy
    val rule = draft.rule
    var picker by remember { mutableStateOf("") }
    fun update(change: (NativeMailRule) -> NativeMailRule) { a.ruleDraft = a.ruleDraft?.let { it.copy(rule = change(it.rule)) } }
    val words = actions.words
    val accounts = a.mail.accounts
    val folders = a.folders[rule.accountId].orEmpty()
    val dontSet = stringResource(R.string.mail_dont_set)
    val none = stringResource(R.string.automation_none)

    when (picker) {
        "mailbox" -> SingleChoiceDialog(stringResource(R.string.mail_mailbox), accounts.map { it.id to it.name }, rule.accountId, null,
            { id -> update { it.copy(accountId = id) }; picker = "" }) { picker = "" }
        "folder" -> SingleChoiceDialog(stringResource(R.string.mail_folder), folders.map { it to it }, rule.folder, null,
            { f -> update { it.copy(folder = f) }; picker = "" }) { picker = "" }
        "moveTo" -> SingleChoiceDialog(stringResource(R.string.mail_move_to), folders.map { it to it }, rule.moveTo, null,
            { f -> update { it.copy(moveTo = f) }; picker = "" }) { picker = "" }
        "sender" -> SingleChoiceDialog(stringResource(R.string.mail_sender), a.senders.options(), rule.correspondentId, dontSet,
            { id -> update { it.copy(correspondentId = id) }; picker = "" }) { picker = "" }
        "type" -> SingleChoiceDialog(stringResource(R.string.mail_document_type), a.types.options(), rule.documentTypeId, dontSet,
            { id -> update { it.copy(documentTypeId = id) }; picker = "" }) { picker = "" }
        "tags" -> MultiChoiceDialog(stringResource(R.string.wf_add_tags), a.tags.options(), rule.tagIds,
            { ids -> update { it.copy(tagIds = ids) } }) { picker = "" }
    }

    AutoCard(stringResource(if (draft.editing) R.string.mail_edit_rule else R.string.mail_add_a_rule), stringResource(R.string.mail_rule_intro)) {
        Field(rule.name, { v -> update { it.copy(name = v) } }, stringResource(R.string.mail_rule_name), 100, !busy,
            placeholder = stringResource(R.string.mail_rule_name_placeholder))
        PickButton(stringResource(R.string.mail_mailbox),
            accounts.firstOrNull { it.id == rule.accountId }?.name ?: stringResource(R.string.mail_choose_mailbox), !busy) { picker = "mailbox" }
        Field(rule.folder, { v -> update { it.copy(folder = v) } }, stringResource(R.string.mail_folder), 200, !busy,
            if (folders.isEmpty()) stringResource(R.string.mail_folder_hint) else "", plain = true)
        if (folders.isNotEmpty()) TextButton({ picker = "folder" }, Modifier.heightIn(min = 48.dp), enabled = !busy) {
            Text(stringResource(R.string.mail_choose_folder))
        }
        Pills(stringResource(R.string.mail_what_to_import), NativeMailChoices.CONSUME.map { it to words.consume(it) }, rule.consume, !busy) { v ->
            update { it.copy(consume = v) }
        }
    }

    AutoCard(stringResource(R.string.mail_only_messages), stringResource(R.string.automation_all_optional)) {
        Field(rule.filterFrom, { v -> update { it.copy(filterFrom = v) } }, stringResource(R.string.mail_sender_contains), 200, !busy, plain = true,
            placeholder = stringResource(R.string.mail_sender_placeholder))
        Field(rule.filterSubject, { v -> update { it.copy(filterSubject = v) } }, stringResource(R.string.mail_subject_contains), 200, !busy,
            placeholder = stringResource(R.string.mail_subject_placeholder))
        Field(rule.filterBody, { v -> update { it.copy(filterBody = v) } }, stringResource(R.string.mail_text_contains), 200, !busy)
        Field(rule.filterAttachment, { v -> update { it.copy(filterAttachment = v) } }, stringResource(R.string.wf_file_name), 200, !busy,
            plain = true, placeholder = stringResource(R.string.mail_file_placeholder))
        CheckRow(stringResource(R.string.mail_include_inline), rule.includeInline, !busy) { v -> update { it.copy(includeInline = v) } }
        Field(draft.maxAgeText, { v -> a.ruleDraft = a.ruleDraft?.copy(maxAgeText = v.filter(Char::isDigit)) },
            stringResource(R.string.mail_received_in_last), 4, !busy, number = true)
    }

    AutoCard(stringResource(R.string.mail_after_importing)) {
        Pills("", NativeMailChoices.AFTER.map { it to words.after(it) }, rule.after, !busy) { v -> update { it.copy(after = v) } }
        if (rule.after == "move") {
            Field(rule.moveTo, { v -> update { it.copy(moveTo = v) } }, stringResource(R.string.mail_move_to), 200, !busy, plain = true)
            if (folders.isNotEmpty()) TextButton({ picker = "moveTo" }, Modifier.heightIn(min = 48.dp), enabled = !busy) {
                Text(stringResource(R.string.mail_choose_folder))
            }
        }
        Pills(stringResource(R.string.mail_document_title), listOf("subject" to stringResource(R.string.mail_title_subject),
            "filename" to stringResource(R.string.mail_title_filename)), rule.titleFrom, !busy) { v -> update { it.copy(titleFrom = v) } }
        PickButton(stringResource(R.string.mail_sender), nameOf(a.senders, rule.correspondentId, dontSet), !busy) { picker = "sender" }
        PickButton(stringResource(R.string.mail_document_type), nameOf(a.types, rule.documentTypeId, dontSet), !busy) { picker = "type" }
        if (a.tags.isNotEmpty()) PickButton(stringResource(R.string.wf_add_tags), namesOf(a.tags, rule.tagIds, none), !busy) { picker = "tags" }
        Field(draft.orderText, { v -> a.ruleDraft = a.ruleDraft?.copy(orderText = v.filter(Char::isDigit)) }, stringResource(R.string.automation_order),
            5, !busy, stringResource(R.string.automation_order_hint), number = true)
        Problem(a.ruleProblem)
        if (a.mailError.isNotBlank()) Text(a.mailError, color = Tone.danger)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(actions::saveRule, Modifier.heightIn(min = 48.dp), enabled = !busy) {
                Text(stringResource(if (draft.editing) R.string.mail_save_rule else R.string.mail_add_rule))
            }
            TextButton(actions::cancelRule, Modifier.heightIn(min = 48.dp), enabled = !busy) { Text(stringResource(R.string.cancel)) }
        }
    }
}
