package io.ripiano.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun matchModeLabel(mode: String): String = stringResource(when (mode) {
    "any" -> R.string.match_any
    "all" -> R.string.match_all
    "fuzzy" -> R.string.match_fuzzy
    "regex" -> R.string.match_regex
    else -> R.string.match_phrase
})

/** In the edit dialog of a tag, sender, or type: open its matching phrases (and barcode) or its sharing. */
@Composable
internal fun FilingDetailButtons(filing: NativeFilingState, target: NativeFilingTarget, actions: NativeFilingRulesActions) {
    val count = filing.rules.count { it.targetId == target.id }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ actions.open(target, "rules") }, Modifier.heightIn(min = 48.dp), enabled = !filing.busy) {
            Text(stringResource(if (target.kind == "tag") R.string.filing_phrases_and_barcode else R.string.filing_phrases_count,
                count))
        }
        OutlinedButton({ actions.open(target, "share") }, Modifier.heightIn(min = 48.dp), enabled = !filing.busy) {
            Text(stringResource(R.string.sharing_share))
        }
    }
}

@Composable
internal fun FilingDetailDialog(filing: NativeFilingState, detail: NativeFilingDetail, actions: NativeFilingRulesActions) {
    val target = detail.target
    AlertDialog(onDismissRequest = actions::close,
        title = {
            Text(stringResource(if (detail.mode == "share") R.string.filing_share_title else R.string.filing_phrases_title, target.name))
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (detail.error.isNotBlank()) Text(detail.error, color = Tone.danger)
                if (detail.notice.isNotBlank()) Text(detail.notice, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = Tone.accent)
                if (detail.mode == "share") ShareContent(detail, actions) else RulesContent(filing, detail, actions)
            }
        },
        confirmButton = { TextButton(actions::close, enabled = !detail.busy) { Text(stringResource(R.string.done)) } })
    detail.confirmRemove?.let { grant ->
        AlertDialog(onDismissRequest = { detail.confirmRemove = null },
            title = { Text(stringResource(R.string.sharing_remove_title, grant.name)) },
            text = { Text(stringResource(R.string.filing_unshare_help)) },
            confirmButton = { TextButton({ actions.removeGrant(grant) }) { Text(stringResource(R.string.sharing_remove)) } },
            dismissButton = { TextButton({ detail.confirmRemove = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
private fun RulesContent(filing: NativeFilingState, detail: NativeFilingDetail, actions: NativeFilingRulesActions) {
    val target = detail.target
    Text(stringResource(R.string.filing_phrases_intro), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
    if (filing.rulesError.isNotBlank()) Text(filing.rulesError, color = Tone.danger)
    val rules = filing.rules.filter { it.targetId == target.id }
    if (rules.isEmpty() && filing.rulesError.isBlank()) Text(stringResource(R.string.filing_phrases_empty), color = Tone.muted)
    rules.forEach { rule ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(rule.pattern, fontWeight = FontWeight.SemiBold)
                if (rule.match != "phrase") Text(matchModeLabel(rule.match), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
            }
            val label = stringResource(R.string.filing_phrase_remove_label, rule.pattern, target.name)
            TextButton({ actions.removeRule(rule) }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = label },
                enabled = !detail.busy) { Text(stringResource(R.string.sharing_remove), color = Tone.danger) }
        }
    }
    Text(stringResource(R.string.filing_phrase_add), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
    OutlinedTextField(detail.pattern, { detail.pattern = it.take(200); detail.error = "" }, Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.filing_phrase_for, target.name)) },
        placeholder = { Text(stringResource(R.string.filing_phrase_hint)) }, singleLine = true, enabled = !detail.busy)
    Text(stringResource(R.string.filing_phrase_how), style = MaterialTheme.typography.labelLarge)
    Column {
        NATIVE_MATCH_MODES.forEach { mode ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .selectable(detail.match == mode, enabled = !detail.busy, role = Role.RadioButton) { detail.match = mode },
                verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = detail.match == mode, onClick = null)
                Text(matchModeLabel(mode), Modifier.padding(start = 12.dp))
            }
        }
    }
    OutlinedButton(actions::addRule, Modifier.fillMaxWidth().heightIn(min = 48.dp),
        enabled = !detail.busy && detail.pattern.isNotBlank()) { Text(stringResource(R.string.filing_add)) }
    if (target.kind == "tag") {
        Text(stringResource(R.string.tag_barcode_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.tag_barcode_hint), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
        OutlinedTextField(detail.barcode, { detail.barcode = it.take(100); detail.barcodeProblem = null }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.tag_barcode_for, target.name)) },
            placeholder = { Text(stringResource(R.string.tag_barcode_placeholder)) }, singleLine = true, enabled = !detail.busy,
            isError = detail.barcodeProblem != null,
            supportingText = detail.barcodeProblem?.let { problem -> { Text(stringResource(when (problem) {
                NativeBarcodeProblem.LENGTH -> R.string.tag_barcode_too_long
                NativeBarcodeProblem.CHARACTERS -> R.string.tag_barcode_characters
                NativeBarcodeProblem.RESERVED -> R.string.tag_barcode_reserved
            })) } })
        OutlinedButton(actions::saveBarcode, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !detail.busy) {
            Text(stringResource(R.string.tag_barcode_save))
        }
    }
}

@Composable
private fun ShareContent(detail: NativeFilingDetail, actions: NativeFilingRulesActions) {
    Text(stringResource(when (detail.target.kind) {
        "tag" -> R.string.filing_share_help_tag
        "sender" -> R.string.filing_share_help_sender
        else -> R.string.filing_share_help_type
    }), style = MaterialTheme.typography.bodySmall)
    if (detail.loading) Text(stringResource(R.string.loading))
    val signIn = stringResource(R.string.sharing_sign_in_directly)
    if (!detail.loaded && !detail.loading && detail.error.isNotBlank() && detail.error != signIn)
        TextButton({ actions.loadGrants(detail) }) { Text(stringResource(R.string.retry)) }
    if (!detail.loaded) return
    if (detail.grants.isEmpty()) Text(stringResource(R.string.filing_share_only_you), color = Tone.muted)
    detail.grants.forEach { grant ->
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text(grant.name + if (grant.kind == "group") stringResource(R.string.sharing_group_suffix) else "",
                fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("view" to R.string.sharing_can_view, "edit" to R.string.filing_level_edit).forEach { (level, label) ->
                    FilterChip(selected = grant.level == level, enabled = !detail.busy, onClick = { actions.setLevel(grant, level) },
                        label = { Text(stringResource(label)) })
                }
                val remove = stringResource(R.string.sharing_remove_for, grant.name)
                TextButton({ detail.confirmRemove = grant }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = remove },
                    enabled = !detail.busy) { Text(stringResource(R.string.sharing_remove), color = Tone.danger) }
            }
        }
    }
    val available = detail.targets.filter { target -> detail.grants.none { it.kind == target.kind && it.targetId == target.id } }
    if (detail.targets.isEmpty()) { Text(stringResource(R.string.sharing_no_one), color = Tone.muted); return }
    if (available.isEmpty()) return
    Text(stringResource(R.string.sharing_person_or_group_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
    available.forEach { target ->
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .selectable(detail.shareTarget == target.key, enabled = !detail.busy, role = Role.RadioButton) { detail.shareTarget = target.key },
            verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = detail.shareTarget == target.key, onClick = null)
            Text(target.label + if (target.kind == "group") stringResource(R.string.sharing_group_suffix) else "",
                Modifier.padding(start = 12.dp))
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("view" to R.string.sharing_can_view, "edit" to R.string.filing_level_edit).forEach { (level, label) ->
            FilterChip(selected = detail.level == level, onClick = { detail.level = level }, label = { Text(stringResource(label)) })
        }
    }
    OutlinedButton(actions::addGrant, Modifier.fillMaxWidth().heightIn(min = 48.dp),
        enabled = !detail.busy && available.any { it.key == detail.shareTarget }) { Text(stringResource(R.string.sharing_share)) }
}
