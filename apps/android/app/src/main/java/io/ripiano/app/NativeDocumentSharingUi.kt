package io.ripiano.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.Instant

@Composable
private fun SharingCard(title: String, intro: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Tone.card)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(intro, color = Tone.muted, style = MaterialTheme.typography.bodySmall)
            content()
        }
    }
}

@Composable
private fun StatusLines(error: String, notice: String) {
    if (error.isNotBlank()) Text(error, color = Tone.danger)
    if (notice.isNotBlank()) Text(notice, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = Tone.accent)
}

@Composable
private fun levelLabel(level: String) = stringResource(if (level == "edit") R.string.sharing_can_edit else R.string.sharing_can_view)

/** Owner only: people and groups with access, and expiring public links to the original. */
@Composable
internal fun SharingSection(document: NativeDocument, extras: NativeExtrasState, actions: NativeSharingActions) {
    if (document.access != "owner") return
    if (document.trashedAt.isNotBlank()) {
        Text(stringResource(R.string.sharing_trashed), color = Tone.muted)
        return
    }
    val sharing = extras.sharing
    if (!actions.canChange) Text(stringResource(R.string.sharing_sign_in_directly), color = Tone.muted)
    if (!sharing.loaded) {
        if (sharing.loading) CircularProgressIndicator()
        if (sharing.grantError.isNotBlank()) {
            Text(sharing.grantError, color = Tone.danger)
            TextButton(actions::load, enabled = !sharing.loading) { Text(stringResource(R.string.retry)) }
        }
        return
    }
    PeopleWithAccess(sharing, actions)
    PublicLinks(sharing, actions)
}

@Composable
private fun PeopleWithAccess(sharing: NativeSharingState, actions: NativeSharingActions) {
    var picking by remember { mutableStateOf(false) }
    SharingCard(stringResource(R.string.sharing_people_title), stringResource(R.string.sharing_people_intro)) {
        StatusLines(sharing.grantError, sharing.grantNotice)
        if (actions.canChange) {
            if (sharing.targets.isEmpty()) Text(stringResource(R.string.sharing_no_one))
            else {
                val chosen = sharing.targets.firstOrNull { it.key == sharing.target }
                OutlinedButton({ picking = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !sharing.grantBusy) {
                    Text(stringResource(R.string.sharing_person_or_group, chosen?.label ?: stringResource(R.string.sharing_choose)))
                }
                Text(stringResource(R.string.sharing_access), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NATIVE_ACCESS_LEVELS.forEach { level ->
                        FilterChip(selected = sharing.level == level, onClick = { sharing.level = level }, enabled = !sharing.grantBusy,
                            label = { Text(levelLabel(level)) }, modifier = Modifier.heightIn(min = 48.dp))
                    }
                }
                Button(actions::addGrant, Modifier.heightIn(min = 48.dp), enabled = !sharing.grantBusy && chosen != null) {
                    Text(stringResource(R.string.sharing_share))
                }
            }
        }
        if (sharing.grants.isEmpty()) Text(stringResource(R.string.sharing_only_you))
        sharing.grants.forEach { grant -> GrantRow(grant, sharing, actions) }
    }
    if (picking) TargetPicker(sharing, onDismiss = { picking = false })
    sharing.confirmRemove?.let { grant ->
        AlertDialog(onDismissRequest = { sharing.confirmRemove = null },
            title = { Text(stringResource(R.string.sharing_remove_title, grant.name)) },
            text = { Text(stringResource(R.string.sharing_remove_help)) },
            confirmButton = { TextButton({ actions.removeGrant(grant) }) { Text(stringResource(R.string.sharing_remove)) } },
            dismissButton = { TextButton({ sharing.confirmRemove = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
private fun GrantRow(grant: NativeAccessGrant, sharing: NativeSharingState, actions: NativeSharingActions) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val suffix = (if (grant.kind == "group") stringResource(R.string.sharing_group_suffix) else "") +
            (if (!grant.active) stringResource(R.string.sharing_account_off) else "")
        Text(grant.name + suffix, fontWeight = FontWeight.SemiBold)
        if (actions.canChange) {
            val accessFor = stringResource(R.string.sharing_access_for, grant.name)
            FlowRow(Modifier.semantics { contentDescription = accessFor }, horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                NATIVE_ACCESS_LEVELS.forEach { level ->
                    FilterChip(selected = grant.level == level, onClick = { actions.setLevel(grant, level) }, enabled = !sharing.grantBusy,
                        label = { Text(levelLabel(level)) }, modifier = Modifier.heightIn(min = 48.dp))
                }
                val removeLabel = stringResource(R.string.sharing_remove_for, grant.name)
                TextButton({ sharing.confirmRemove = grant }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = removeLabel },
                    enabled = !sharing.grantBusy) { Text(stringResource(R.string.sharing_remove), color = Tone.danger) }
            }
        } else Text(levelLabel(grant.level), color = Tone.muted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun TargetPicker(sharing: NativeSharingState, onDismiss: () -> Unit) {
    var search by remember { mutableStateOf("") }
    val filtered = sharing.targets.filter { it.label.contains(search.trim(), ignoreCase = true) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sharing_person_or_group_title)) },
        text = {
            Column {
                if (sharing.targets.size > 6) OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.search)) }, singleLine = true)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    items(filtered, key = { it.key }) { target ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected = sharing.target == target.key, role = Role.RadioButton,
                                onClick = { sharing.target = target.key; onDismiss() })
                            .padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = sharing.target == target.key, onClick = null)
                            Text(target.label + if (target.kind == "group") stringResource(R.string.sharing_group_suffix) else "",
                                Modifier.padding(start = 12.dp))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } })
}

@Composable
private fun linkState(link: NativeShareLink): String = when {
    link.revokedAt.isNotBlank() -> stringResource(when (link.revokedReason) {
        "password_changed" -> R.string.links_revoked_password
        "account_off" -> R.string.links_revoked_account_off
        else -> R.string.links_revoked_state
    }) + " · " + nativeShortTime(link.revokedAt)
    link.active -> stringResource(R.string.links_active_until, nativeShortTime(link.expiresAt))
    else -> stringResource(R.string.links_expired_on, nativeShortTime(link.expiresAt))
}

@Composable
private fun PublicLinks(sharing: NativeSharingState, actions: NativeSharingActions) {
    SharingCard(stringResource(R.string.links_title), stringResource(R.string.links_intro)) {
        StatusLines(sharing.linkError, sharing.linkNotice)
        if (actions.canChange) {
            Text(stringResource(R.string.links_expires_after), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NATIVE_LINK_DAYS.forEach { days ->
                    FilterChip(selected = sharing.days == days, onClick = { sharing.days = days }, enabled = !sharing.linkBusy,
                        label = { Text(pluralStringResource(R.plurals.links_days, days, days)) }, modifier = Modifier.heightIn(min = 48.dp))
                }
            }
            Button(actions::createLink, Modifier.heightIn(min = 48.dp), enabled = !sharing.linkBusy) { Text(stringResource(R.string.links_create)) }
        }
        if (sharing.createdUrl.isNotBlank()) CreatedLink(sharing.createdUrl, actions::copyCreated, actions::shareCreated)
        if (sharing.links.isEmpty()) Text(stringResource(R.string.links_empty))
        sharing.links.forEach { link ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(linkState(link), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    color = if (link.active) Tone.ink else Tone.muted)
                if (link.active && actions.canChange) TextButton({ sharing.confirmRevoke = link }, Modifier.heightIn(min = 48.dp),
                    enabled = !sharing.linkBusy) { Text(stringResource(R.string.links_revoke), color = Tone.danger) }
            }
        }
    }
    sharing.confirmRevoke?.let { link ->
        AlertDialog(onDismissRequest = { sharing.confirmRevoke = null },
            title = { Text(stringResource(R.string.links_revoke_title)) },
            text = { Text(stringResource(R.string.links_revoke_help)) },
            confirmButton = { TextButton({ actions.revokeLink(link) }) { Text(stringResource(R.string.links_revoke)) } },
            dismissButton = { TextButton({ sharing.confirmRevoke = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

/** A freshly created link: shown once, selectable, with Copy and the Android share sheet. */
@Composable
private fun CreatedLink(url: String, onCopy: () -> Unit, onShare: () -> Unit) {
    // Shown only once: no screenshots, recording, or recent-apps preview while it is on screen.
    SecureWhileShown()
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Tone.selected)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.links_new), style = MaterialTheme.typography.labelLarge)
            SelectionContainer { Text(url, style = MaterialTheme.typography.bodySmall) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onCopy, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.links_copy)) }
                OutlinedButton(onShare, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.links_share)) }
            }
        }
    }
}

/** "Share as one link" for the Library selection: one ZIP of the originals behind an expiring link. */
@Composable
internal fun BundleDialog(bundle: NativeBundleState, actions: NativeSharingActions, onDismiss: () -> Unit) {
    val count = bundle.ids.size
    AlertDialog(onDismissRequest = { if (!bundle.busy) onDismiss() },
        title = { Text(stringResource(R.string.bundle_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.bundle_intro), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
                if (!actions.canChange) {
                    Text(stringResource(R.string.sharing_sign_in_directly))
                    return@Column
                }
                if (bundle.error.isNotBlank()) Text(bundle.error, color = Tone.danger)
                if (count > NATIVE_BUNDLE_LIMIT) Text(stringResource(R.string.bundle_too_many), color = Tone.danger)
                OutlinedTextField(bundle.title, { bundle.title = it.take(200) }, Modifier.fillMaxWidth(), enabled = !bundle.busy,
                    label = { Text(stringResource(R.string.bundle_name)) },
                    supportingText = { Text(stringResource(R.string.bundle_name_hint)) }, singleLine = true)
                Text(stringResource(R.string.links_expires_after), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NATIVE_BUNDLE_DAYS.forEach { days ->
                        FilterChip(selected = bundle.days == days, onClick = { bundle.days = days }, enabled = !bundle.busy,
                            label = { Text(pluralStringResource(R.plurals.links_days, days, days)) })
                    }
                }
                Button(actions::createBundle, Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    enabled = !bundle.busy && count in 1..NATIVE_BUNDLE_LIMIT) {
                    Text(pluralStringResource(R.plurals.bundle_create, count, count))
                }
                if (bundle.url.isNotBlank()) {
                    CreatedLink(bundle.url, actions::copyBundle, actions::shareBundle)
                    Text(stringResource(if (bundle.copied) R.string.links_copied else R.string.bundle_copy_now),
                        style = MaterialTheme.typography.bodySmall)
                }
                val list = bundle.bundles
                if (list == null && bundle.error.isBlank()) CircularProgressIndicator()
                list?.filter { it.active }?.forEach { item ->
                    Column {
                        val status = when (item.status) {
                            "building" -> stringResource(R.string.bundle_preparing)
                            "failed" -> stringResource(R.string.bundle_failed)
                            else -> stringResource(R.string.bundle_downloaded, item.downloads)
                        }
                        Text(item.title, fontWeight = FontWeight.SemiBold)
                        Text("$status · ${stringResource(R.string.bundle_expires, nativeShortTime(item.expiresAt))}",
                            style = MaterialTheme.typography.bodySmall, color = if (item.status == "failed") Tone.danger else Tone.muted)
                        if (item.documentTitles.isNotEmpty()) Text(item.documentTitles.joinToString(", "),
                            style = MaterialTheme.typography.bodySmall, color = Tone.muted)
                        val label = stringResource(R.string.bundle_revoke_label, item.title)
                        TextButton({ actions.revokeBundle(item) }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = label },
                            enabled = !bundle.busy) { Text(stringResource(R.string.links_revoke), color = Tone.danger) }
                    }
                }
                list?.let { nativeSelfRevokedBundles(it, Instant.now()) }?.forEach { item ->
                    Text("${item.title} · " + stringResource(when (item.revokedReason) {
                        "password_changed" -> R.string.links_revoked_password
                        "account_off" -> R.string.links_revoked_account_off
                        else -> R.string.links_revoked_state
                    }), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
                }
            }
        },
        confirmButton = { TextButton(onDismiss, enabled = !bundle.busy) { Text(stringResource(R.string.close)) } })
}
