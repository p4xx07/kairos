package io.ripiano.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
private fun accountProblemText(problem: NativeAccountProblem?): String = when (problem) {
    null, NativeAccountProblem.UNCHANGED -> ""
    NativeAccountProblem.PASSWORD_MISSING -> stringResource(R.string.account_password_missing)
    NativeAccountProblem.PASSWORD_SHORT -> stringResource(R.string.account_password_short)
    NativeAccountProblem.PASSWORD_LONG -> stringResource(R.string.account_password_long)
    NativeAccountProblem.MISMATCH -> stringResource(R.string.account_password_mismatch)
    NativeAccountProblem.CODE -> stringResource(R.string.account_code_invalid)
    NativeAccountProblem.TOKEN_NAME -> stringResource(R.string.token_name_invalid)
    NativeAccountProblem.EXPIRY -> stringResource(R.string.token_expiry_invalid)
    NativeAccountProblem.USERNAME -> stringResource(R.string.person_username_invalid)
    NativeAccountProblem.USERNAME_CHARS -> stringResource(R.string.person_username_chars)
    NativeAccountProblem.PERSON_NAME -> stringResource(R.string.person_name_invalid)
    NativeAccountProblem.GROUP_NAME -> stringResource(R.string.group_name_invalid)
    NativeAccountProblem.GROUP_TAKEN -> stringResource(R.string.group_name_taken)
}

@Composable
private fun AccountHeader(title: Int, intro: Int, onBack: () -> Unit, backEnabled: Boolean = true, onRefresh: (() -> Unit)? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onBack, enabled = backEnabled) { Text(stringResource(R.string.back)) }
            if (onRefresh != null) {
                Row(Modifier.weight(1f)) {}
                TextButton(onRefresh) { Text(stringResource(R.string.refresh)) }
            }
        }
        Text(stringResource(title), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        Text(stringResource(intro), color = Tone.muted)
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Tone.card)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun ProblemText(problem: NativeAccountProblem?) {
    val text = accountProblemText(problem)
    if (text.isNotEmpty()) Text(text, color = Tone.danger)
}

@Composable
private fun Feedback(error: String, notice: String = "") {
    if (error.isNotBlank()) Text(error, color = Tone.danger)
    if (notice.isNotBlank()) Text(notice, color = Tone.accent)
}

@Composable
private fun SecretField(value: String, onChange: (String) -> Unit, label: String, enabled: Boolean = true) {
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, enabled = enabled, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
}

@Composable
private fun Explanation(text: String) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Tone.warningContainer)) {
        Text(text, Modifier.padding(16.dp))
    }
}

// ---- Security ----

/** Password, two-step sign-in, and personal API tokens. */
@Composable
internal fun SecurityScreen(state: NativeState, actions: NativeAccountManager) {
    val security = state.security
    BackHandler(onBack = actions::close)
    security.confirmRevoke?.let { token ->
        AlertDialog(onDismissRequest = { security.confirmRevoke = null },
            title = { Text(stringResource(R.string.token_revoke_title, token.name)) },
            text = { Text(stringResource(R.string.token_revoke_help)) },
            confirmButton = { TextButton(actions::revokeToken) { Text(stringResource(R.string.token_revoke), color = Tone.danger) } },
            dismissButton = { TextButton({ security.confirmRevoke = null }) { Text(stringResource(R.string.cancel)) } })
    }
    security.confirmDeviceRevoke?.let { device ->
        AlertDialog(onDismissRequest = { security.confirmDeviceRevoke = null },
            title = { Text(stringResource(R.string.device_revoke_title, device.name)) },
            text = { Text(stringResource(if (device.current) R.string.device_revoke_current_help else R.string.device_revoke_help)) },
            confirmButton = { TextButton(actions::revokeDevice) { Text(stringResource(R.string.device_revoke), color = Tone.danger) } },
            dismissButton = { TextButton({ security.confirmDeviceRevoke = null }) { Text(stringResource(R.string.cancel)) } })
    }
    if (security.confirmTurnOff) AlertDialog(onDismissRequest = { security.confirmTurnOff = false },
        title = { Text(stringResource(R.string.two_factor_turn_off)) },
        text = { Text(stringResource(R.string.two_factor_turn_off_help)) },
        confirmButton = { TextButton(actions::turnOffTwoFactor) { Text(stringResource(R.string.two_factor_turn_off), color = Tone.danger) } },
        dismissButton = { TextButton({ security.confirmTurnOff = false }) { Text(stringResource(R.string.cancel)) } })

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        AccountHeader(R.string.security_title, R.string.security_intro, actions::close)
        if (!actions.access.security) {
            Explanation(stringResource(R.string.account_sign_in_directly))
            return@Column
        }
        if (security.loading && !security.loaded) Text(stringResource(R.string.loading))
        if (security.loadError.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(security.loadError, Modifier.weight(1f), color = Tone.danger)
            TextButton(actions::loadSecurity, enabled = !security.loading) { Text(stringResource(R.string.retry)) }
        }
        if (!security.loaded) return@Column
        TwoFactorCard(security, actions)
        PasswordCard(security, actions)
        DevicesCard(security, actions)
        TokensCard(security, actions)
    }
}

/** Phones signed in with the browser (D16), each with Sign out. */
@Composable
private fun DevicesCard(security: NativeSecurityState, actions: NativeAccountManager) {
    SectionCard(stringResource(R.string.devices_title)) {
        Text(stringResource(R.string.devices_intro), color = Tone.muted)
        Text(stringResource(R.string.devices_lost), color = Tone.muted)
        if (security.devices.isEmpty()) Text(stringResource(R.string.devices_empty), color = Tone.muted)
        security.devices.forEach { device ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (device.current) stringResource(R.string.device_this_phone, device.name) else device.name, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.device_detail, device.createdAt.take(10),
                        if (device.lastUsedAt.isBlank()) stringResource(R.string.token_never_used)
                        else stringResource(R.string.token_last_used, nativeShortTime(device.lastUsedAt))),
                        style = MaterialTheme.typography.bodySmall, color = Tone.muted)
                }
                val label = stringResource(R.string.device_revoke_named, device.name)
                TextButton({ security.confirmDeviceRevoke = device }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = label },
                    enabled = !security.deviceBusy) {
                    Text(stringResource(R.string.device_revoke))
                }
            }
        }
        Feedback(security.deviceError)
    }
}

/** "Sign in with the browser" on the server and sign-in screens: works with and without a sign-in gateway. */
@Composable
internal fun BrowserSignInButton(busy: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy) {
        Text(stringResource(R.string.browser_sign_in))
    }
    Text(stringResource(R.string.browser_sign_in_help), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
}

@Composable
private fun TwoFactorCard(security: NativeSecurityState, actions: NativeAccountManager) {
    val status = security.status
    SectionCard(stringResource(if (status.twoFactor) R.string.two_factor_on else R.string.two_factor_off)) {
        Text(if (status.twoFactor) pluralStringResource(R.plurals.two_factor_on_detail, status.recoveryRemaining, status.recoveryRemaining)
            else stringResource(R.string.two_factor_off_detail), color = Tone.muted)
        if (security.recoveryCodes.isNotEmpty()) {
            SecureWhileShown()
            Card(colors = CardDefaults.cardColors(containerColor = Tone.warningContainer), shape = RoundedCornerShape(12.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.recovery_codes_title), fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.recovery_codes_help), style = MaterialTheme.typography.bodySmall)
                    SelectionContainer {
                        Column { security.recoveryCodes.forEach { Text(it, fontFamily = FontFamily.Monospace) } }
                    }
                }
            }
        }
        val setup = security.setup
        val busy = security.twoFactorBusy
        when {
            setup != null -> {
                SecureWhileShown()
                Text(stringResource(R.string.two_factor_scan_title), fontWeight = FontWeight.SemiBold)
                setup.qr?.let { QrImage(it) }
                Text(stringResource(R.string.two_factor_key_help))
                SelectionContainer { Text(setup.groupedSecret, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold) }
                if (setup.uri.isNotEmpty()) OutlinedButton(actions::openAuthenticator, Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.two_factor_open_app))
                }
                OutlinedTextField(security.twoFactorCode, { security.twoFactorCode = it.filter(Char::isDigit).take(6) }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.two_factor_app_code)) }, singleLine = true, enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                ProblemText(security.twoFactorProblem)
                Feedback(security.twoFactorError)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(actions::confirmTwoFactor, enabled = !busy) { Text(stringResource(R.string.two_factor_turn_on)) }
                    TextButton(actions::cancelTwoFactorSetup, enabled = !busy) { Text(stringResource(R.string.cancel)) }
                }
            }
            !status.twoFactor -> {
                Text(stringResource(R.string.two_factor_turn_on_title), fontWeight = FontWeight.SemiBold)
                SecretField(security.twoFactorPassword, { security.twoFactorPassword = it }, stringResource(R.string.account_your_password), !busy)
                ProblemText(security.twoFactorProblem)
                Feedback(security.twoFactorError, security.twoFactorNotice)
                Button(actions::beginTwoFactor, enabled = !busy) { Text(stringResource(R.string.two_factor_continue)) }
            }
            else -> {
                Text(stringResource(R.string.two_factor_confirm_title), fontWeight = FontWeight.SemiBold)
                SecretField(security.twoFactorPassword, { security.twoFactorPassword = it }, stringResource(R.string.account_your_password), !busy)
                OutlinedTextField(security.twoFactorCode, { security.twoFactorCode = it.take(32) }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.two_factor_code_or_recovery)) }, singleLine = true, enabled = !busy)
                ProblemText(security.twoFactorProblem)
                Feedback(security.twoFactorError, security.twoFactorNotice)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(actions::regenerateRecoveryCodes, enabled = !busy) { Text(stringResource(R.string.recovery_codes_create)) }
                    OutlinedButton({
                        val request = nativeTwoFactorConfirmRequest(security.twoFactorPassword, security.twoFactorCode)
                        security.twoFactorProblem = request.problem
                        if (request.body != null) security.confirmTurnOff = true
                    }, enabled = !busy) { Text(stringResource(R.string.two_factor_turn_off), color = Tone.danger) }
                }
            }
        }
    }
}

/** Draws the server's QR code dark on light in every theme, so authenticator cameras can read it. */
@Composable
private fun QrImage(qr: NativeQrCode) {
    val description = stringResource(R.string.two_factor_qr)
    Canvas(Modifier.size(220.dp).semantics { contentDescription = description }) {
        val cell = size.minDimension / qr.size
        drawRect(RipianoLight.card)
        qr.runs.forEach { run ->
            drawRect(RipianoLight.ink, topLeft = Offset(run.x * cell, run.y * cell), size = Size(run.length * cell + 0.5f, cell + 0.5f))
        }
    }
}

@Composable
private fun PasswordCard(security: NativeSecurityState, actions: NativeAccountManager) {
    val busy = security.passwordBusy
    SectionCard(stringResource(R.string.password_title)) {
        Text(stringResource(R.string.password_warning), color = Tone.muted)
        SecretField(security.currentPassword, { security.currentPassword = it }, stringResource(R.string.password_current), !busy)
        SecretField(security.newPassword, { security.newPassword = it }, stringResource(R.string.password_new), !busy)
        SecretField(security.repeatPassword, { security.repeatPassword = it }, stringResource(R.string.password_repeat), !busy)
        Text(stringResource(R.string.password_rules), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
        ProblemText(security.passwordProblem)
        Feedback(security.passwordError, security.passwordNotice)
        Button(actions::changePassword, enabled = !busy) { Text(stringResource(R.string.password_change)) }
    }
}

@Composable
private fun TokensCard(security: NativeSecurityState, actions: NativeAccountManager) {
    val busy = security.tokenBusy
    SectionCard(stringResource(R.string.tokens_title)) {
        Text(stringResource(R.string.tokens_intro), color = Tone.muted)
        if (security.createdToken.isNotEmpty()) {
            SecureWhileShown()
            Card(colors = CardDefaults.cardColors(containerColor = Tone.warningContainer), shape = RoundedCornerShape(12.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.token_copy_now), fontWeight = FontWeight.SemiBold)
                    SelectionContainer { Text(security.createdToken, fontFamily = FontFamily.Monospace) }
                    OutlinedButton(actions::copyToken, Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(if (security.copied) R.string.token_copied else R.string.token_copy))
                    }
                }
            }
        }
        if (security.tokens.isEmpty()) Text(stringResource(R.string.tokens_empty), color = Tone.muted)
        security.tokens.forEach { token ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (token.active) token.name else stringResource(R.string.token_expired_name, token.name), fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.token_detail, token.prefix, token.expiresAt.take(10),
                        if (token.lastUsedAt.isBlank()) stringResource(R.string.token_never_used)
                        else stringResource(R.string.token_last_used, nativeShortTime(token.lastUsedAt))),
                        style = MaterialTheme.typography.bodySmall, color = Tone.muted)
                }
                val label = stringResource(R.string.token_revoke_named, token.name)
                TextButton({ security.confirmRevoke = token }, Modifier.semantics { contentDescription = label }, enabled = !busy) {
                    Text(stringResource(R.string.token_revoke))
                }
            }
        }
        Text(stringResource(R.string.token_new), fontWeight = FontWeight.SemiBold)
        OutlinedTextField(security.tokenName, { security.tokenName = it.take(100) }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.token_name)) }, placeholder = { Text(stringResource(R.string.token_name_placeholder)) },
            singleLine = true, enabled = !busy)
        Text(stringResource(R.string.token_expires_after), style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NATIVE_TOKEN_EXPIRY_DAYS.forEach { days ->
                FilterChip(selected = security.tokenDays == days, onClick = { security.tokenDays = days }, enabled = !busy,
                    label = { Text(pluralStringResource(R.plurals.token_days, days, days)) })
            }
        }
        SecretField(security.tokenPassword, { security.tokenPassword = it }, stringResource(R.string.token_password), !busy)
        ProblemText(security.tokenProblem)
        Feedback(security.tokenError)
        Button(actions::createToken, enabled = !busy) { Text(stringResource(R.string.token_create)) }
    }
}

// ---- People and groups ----

/** People who can sign in, and groups to share with (admins only). */
@Composable
internal fun PeopleScreen(state: NativeState, actions: NativeAccountManager) {
    val people = state.people
    BackHandler { if (!people.busy) actions.close() }
    PeopleDialogs(state, actions)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "head") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AccountHeader(R.string.people_title, R.string.people_intro, actions::close, !people.busy, actions::loadPeople)
                if (people.loading && !people.loaded) Text(stringResource(R.string.loading))
                Feedback(people.error, people.notice)
                ProblemText(people.problem)
                if (people.loaded && people.data.admin) {
                    SecretField(people.adminPassword, { people.adminPassword = it }, stringResource(R.string.account_your_password), !people.busy)
                    Text(stringResource(R.string.people_password_hint), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
                }
            }
        }
        if (people.loaded && people.data.admin) {
            item(key = "people-title") { Text(stringResource(R.string.people_section), style = MaterialTheme.typography.titleLarge) }
            people.data.people.forEach { person ->
                item(key = "person-${person.id}") { PersonCard(person, state, actions) }
            }
            item(key = "add-person") { AddPersonCard(people, actions) }
            item(key = "groups") { GroupsCard(people, actions) }
        }
    }
}

@Composable
private fun PersonCard(person: NativePerson, state: NativeState, actions: NativeAccountManager) {
    val people = state.people
    val me = state.accountName
    val groupNames = people.data.groups.filter { it.id in person.groups }.joinToString(", ") { it.name }
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = if (person.isActive) Tone.card else Tone.background)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(person.label, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
            val parts = buildList {
                if (person.name.isNotBlank()) add(person.username)
                add(stringResource(if (person.isAdmin) R.string.person_admin else R.string.person_member))
                if (!person.isActive) add(stringResource(R.string.person_account_off))
                add(if (person.lastLogin.isBlank()) stringResource(R.string.person_never_signed_in)
                    else stringResource(R.string.person_last_signed_in, person.lastLogin.take(10)))
            }
            Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
            if (groupNames.isNotBlank()) Text(stringResource(R.string.person_groups, groupNames), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (people.data.groups.isNotEmpty()) TextButton({ people.membersOf = person }, enabled = !people.busy) {
                    Text(stringResource(R.string.person_edit_groups))
                }
                if (nativeCanResetPassword(person, me)) TextButton({ people.resetFor = person; people.resetPassword = "" }, enabled = !people.busy) {
                    Text(stringResource(R.string.person_reset_password))
                }
                if (nativeCanToggleAccount(person, me)) TextButton({
                    if (people.adminPassword.isEmpty()) people.problem = NativeAccountProblem.PASSWORD_MISSING
                    else people.confirmActive = person
                }, enabled = !people.busy) {
                    Text(stringResource(if (person.isActive) R.string.person_turn_off else R.string.person_turn_on),
                        color = if (person.isActive) Tone.danger else Tone.accent)
                }
            }
        }
    }
}

@Composable
private fun AddPersonCard(people: NativePeopleState, actions: NativeAccountManager) {
    val busy = people.busy
    SectionCard(stringResource(R.string.person_add_title)) {
        Text(stringResource(R.string.person_add_intro), color = Tone.muted)
        OutlinedTextField(people.newUsername, { people.newUsername = it.take(150) }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.person_username)) }, singleLine = true, enabled = !busy)
        OutlinedTextField(people.newName, { people.newName = it.take(150) }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.person_name)) }, singleLine = true, enabled = !busy)
        SecretField(people.newPassword, { people.newPassword = it }, stringResource(R.string.person_password), !busy)
        Text(stringResource(R.string.person_password_hint), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
        if (people.data.groups.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            people.data.groups.forEach { group ->
                FilterChip(selected = group.id in people.newGroups, enabled = !busy, label = { Text(group.name) }, onClick = {
                    people.newGroups = if (group.id in people.newGroups) people.newGroups - group.id else people.newGroups + group.id
                })
            }
        }
        Button(actions::addPerson, enabled = !busy) { Text(stringResource(R.string.person_add)) }
    }
}

@Composable
private fun GroupsCard(people: NativePeopleState, actions: NativeAccountManager) {
    val busy = people.busy
    SectionCard(stringResource(R.string.groups_title)) {
        Text(stringResource(R.string.groups_intro), color = Tone.muted)
        if (people.data.groups.isEmpty()) Text(stringResource(R.string.groups_empty), color = Tone.muted)
        people.data.groups.forEach { group ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(group.name, fontWeight = FontWeight.SemiBold)
                    Text(pluralStringResource(R.plurals.group_members, group.memberIds.size, group.memberIds.size),
                        style = MaterialTheme.typography.bodySmall, color = Tone.muted)
                }
                val rename = stringResource(R.string.group_rename_named, group.name)
                val delete = stringResource(R.string.group_delete_named, group.name)
                TextButton({ people.renaming = group; people.renameText = group.name }, Modifier.semantics { contentDescription = rename },
                    enabled = !busy) { Text(stringResource(R.string.group_rename)) }
                TextButton({ people.confirmDeleteGroup = group }, Modifier.semantics { contentDescription = delete }, enabled = !busy) {
                    Text(stringResource(R.string.delete), color = Tone.danger)
                }
            }
        }
        OutlinedTextField(people.newGroupName, { people.newGroupName = it.take(150) }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.group_new_name)) }, placeholder = { Text(stringResource(R.string.group_placeholder)) },
            singleLine = true, enabled = !busy)
        OutlinedButton(actions::addGroup, enabled = !busy) { Text(stringResource(R.string.group_add)) }
    }
}

@Composable
private fun PeopleDialogs(state: NativeState, actions: NativeAccountManager) {
    val people = state.people
    people.resetFor?.let { person ->
        AlertDialog(onDismissRequest = { if (!people.busy) { people.resetFor = null; people.resetPassword = "" } },
            title = { Text(stringResource(R.string.person_reset_title, person.username)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.person_reset_warning, person.username))
                    SecretField(people.resetPassword, { people.resetPassword = it }, stringResource(R.string.person_password), !people.busy)
                    ProblemText(people.problem)
                }
            },
            confirmButton = { TextButton(actions::resetPassword, enabled = !people.busy) { Text(stringResource(R.string.person_set_password)) } },
            dismissButton = { TextButton({ people.resetFor = null; people.resetPassword = "" }, enabled = !people.busy) { Text(stringResource(R.string.cancel)) } })
    }
    people.confirmActive?.let { person ->
        AlertDialog(onDismissRequest = { people.confirmActive = null },
            title = { Text(stringResource(if (person.isActive) R.string.person_turn_off_title else R.string.person_turn_on_title, person.username)) },
            text = { Text(stringResource(if (person.isActive) R.string.person_turn_off_help else R.string.person_turn_on_help, person.username)) },
            confirmButton = { TextButton(actions::setActive) {
                Text(stringResource(if (person.isActive) R.string.person_turn_off else R.string.person_turn_on),
                    color = if (person.isActive) Tone.danger else Tone.accent)
            } },
            dismissButton = { TextButton({ people.confirmActive = null }) { Text(stringResource(R.string.cancel)) } })
    }
    people.membersOf?.let { person ->
        AlertDialog(onDismissRequest = { people.membersOf = null },
            title = { Text(stringResource(R.string.person_groups_title, person.username)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    people.data.groups.forEach { group ->
                        val member = group.id in person.groups
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(member, enabled = !people.busy, role = Role.Checkbox) { actions.setMembership(person, group, it) },
                            verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(member, onCheckedChange = null, enabled = !people.busy)
                            Text(group.name, Modifier.padding(start = 12.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton({ people.membersOf = null }) { Text(stringResource(R.string.done)) } })
    }
    people.renaming?.let { group ->
        AlertDialog(onDismissRequest = { if (!people.busy) people.renaming = null },
            title = { Text(stringResource(R.string.group_rename_title, group.name)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(people.renameText, { people.renameText = it.take(150) }, Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.group_name)) }, singleLine = true, enabled = !people.busy)
                    ProblemText(people.problem)
                }
            },
            confirmButton = { TextButton(actions::renameGroup, enabled = !people.busy) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton({ people.renaming = null }, enabled = !people.busy) { Text(stringResource(R.string.cancel)) } })
    }
    people.confirmDeleteGroup?.let { group ->
        AlertDialog(onDismissRequest = { people.confirmDeleteGroup = null },
            title = { Text(stringResource(R.string.group_delete_title, group.name)) },
            text = { Text(stringResource(R.string.group_delete_help)) },
            confirmButton = { TextButton(actions::deleteGroup) { Text(stringResource(R.string.delete), color = Tone.danger) } },
            dismissButton = { TextButton({ people.confirmDeleteGroup = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

// ---- Backups and jobs ----

@Composable
private fun backupStatus(status: String): String = when (status) {
    "pending" -> stringResource(R.string.backup_status_pending)
    "running" -> stringResource(R.string.backup_status_running)
    "complete" -> stringResource(R.string.backup_status_complete)
    "failed" -> stringResource(R.string.backup_status_failed)
    "cancelled" -> stringResource(R.string.backup_status_cancelled)
    else -> status
}

@Composable
private fun backupTrigger(trigger: String): String = when (trigger) {
    "manual" -> stringResource(R.string.backup_trigger_manual)
    "schedule", "scheduled" -> stringResource(R.string.backup_trigger_schedule)
    "retry" -> stringResource(R.string.backup_trigger_retry)
    else -> trigger
}

@Composable
private fun waitingText(job: NativeWaitingJob): String {
    val since = nativeShortTime(job.since)
    return when (job.state) {
        "processing" -> stringResource(R.string.job_processing_since, since)
        "stalled" -> stringResource(R.string.job_stalled_since, since)
        "waiting_for_worker" -> stringResource(R.string.job_waiting_worker)
        "waiting_for_queue" -> stringResource(R.string.job_waiting_queue)
        else -> stringResource(R.string.job_queued_since, since)
    }
}

/** Backups (admins, direct sign-in) and this person's background jobs. Restore stays in the web app or CLI. */
@Composable
internal fun WorkScreen(state: NativeState, actions: NativeAccountManager) {
    val work = state.work
    BackHandler { if (!work.busy) actions.close() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        AccountHeader(R.string.work_title, R.string.work_intro, actions::close, !work.busy) { if (!work.loading) actions.loadWork() }
        if (work.loading && !work.loaded) Text(stringResource(R.string.loading))
        Feedback(work.error, work.notice)
        BackupsCard(state, actions)
        if (actions.access.backups) BrowseCopiesCard(work, actions)
        JobsCard(work, actions)
    }
}

@Composable
private fun BackupsCard(state: NativeState, actions: NativeAccountManager) {
    val work = state.work
    SectionCard(stringResource(R.string.backups_title)) {
        if (!actions.access.backups) {
            Text(stringResource(if (state.usingToken) R.string.account_sign_in_directly else R.string.backups_admin_only), color = Tone.muted)
            return@SectionCard
        }
        Feedback(work.backupsError)
        val backups = work.backups ?: return@SectionCard
        if (backups.schedule.isNotBlank()) Text(stringResource(R.string.backups_schedule, backups.schedule))
        val last = backups.lastComplete
        Text(if (last == null) stringResource(R.string.backups_none) else stringResource(R.string.backups_last, nativeShortTime(last.createdAt)),
            fontWeight = FontWeight.SemiBold)
        val active = backups.active
        Button(actions::backUpNow, enabled = !work.busy && active == null) {
            Text(stringResource(if (active == null) R.string.backups_now else R.string.backups_running))
        }
        Text(stringResource(R.string.backups_restore_note), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
        backups.runs.forEach { run ->
            Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("${backupStatus(run.status)} · ${backupTrigger(run.trigger)} · ${nativeShortTime(run.createdAt)}",
                    color = if (run.status == "failed") Tone.danger else Tone.ink)
                if (run.snapshotName.isNotBlank()) Text(run.snapshotName, style = MaterialTheme.typography.bodySmall, color = Tone.muted)
                if (run.error.isNotBlank()) Text(run.error, style = MaterialTheme.typography.bodySmall, color = Tone.danger)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (run.canRetry) TextButton({ actions.backupAction(run, "retry") }, enabled = !work.busy) { Text(stringResource(R.string.retry)) }
                    if (run.canCancel) TextButton({ actions.backupAction(run, "cancel") }, enabled = !work.busy) { Text(stringResource(R.string.cancel)) }
                }
            }
        }
    }
}

/** Browse copies (admins): a separate readable copy on the server, grouped by year and tag. */
@Composable
private fun BrowseCopiesCard(work: NativeWorkState, actions: NativeAccountManager) {
    SectionCard(stringResource(R.string.browse_title)) {
        Text(stringResource(R.string.browse_intro), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
        Feedback(work.browseError)
        val runs = work.browse ?: return@SectionCard
        val active = nativeBrowseActive(runs)
        Button(actions::buildBrowseCopy, Modifier.heightIn(min = 48.dp), enabled = !work.busy && !active) {
            Text(stringResource(if (active) R.string.browse_building else R.string.browse_build))
        }
        if (runs.isEmpty()) Text(stringResource(R.string.browse_none), color = Tone.muted)
        runs.forEach { run ->
            Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(if (run.folder.isNotBlank()) pluralStringResource(R.plurals.browse_ready, run.documentCount, run.documentCount)
                    else stringResource(R.string.browse_copy_on, nativeShortTime(run.createdAt)), fontWeight = FontWeight.SemiBold)
                Text("${backupStatus(run.status)} · ${nativeShortTime(run.createdAt)}",
                    color = if (run.status == "failed") Tone.danger else Tone.muted, style = MaterialTheme.typography.bodySmall)
                if (run.folder.isNotBlank()) Text(stringResource(R.string.browse_folder, run.folder),
                    style = MaterialTheme.typography.bodySmall, color = Tone.muted)
                if (run.error.isNotBlank()) Text(run.error, style = MaterialTheme.typography.bodySmall, color = Tone.danger)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (run.canCancel) {
                        val label = stringResource(R.string.browse_cancel_label, nativeShortTime(run.createdAt))
                        TextButton({ actions.browseAction(run, "cancel") }, Modifier.heightIn(min = 48.dp)
                            .semantics { contentDescription = label }, enabled = !work.busy) { Text(stringResource(R.string.cancel)) }
                    }
                    if (run.canRetry && !active) {
                        val label = stringResource(R.string.browse_retry_label, nativeShortTime(run.createdAt))
                        TextButton({ actions.browseAction(run, "retry") }, Modifier.heightIn(min = 48.dp)
                            .semantics { contentDescription = label }, enabled = !work.busy) { Text(stringResource(R.string.retry)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun JobsCard(work: NativeWorkState, actions: NativeAccountManager) {
    SectionCard(stringResource(R.string.jobs_title)) {
        Feedback(work.jobsError)
        val jobs = work.jobs ?: return@SectionCard
        when (jobs.problem) {
            "worker_not_running" -> Explanation(stringResource(R.string.jobs_problem_worker))
            "queue_unavailable" -> Explanation(stringResource(R.string.jobs_problem_queue))
        }
        if (jobs.empty) Text(stringResource(R.string.jobs_empty), color = Tone.muted)
        if (jobs.waiting.isNotEmpty()) {
            Text(stringResource(R.string.jobs_waiting, jobs.waitingTotal), fontWeight = FontWeight.SemiBold)
            jobs.waiting.forEach { job ->
                JobRow(job.title, waitingText(job)) {
                    if (job.canRetry) TextButton({ actions.retryDocument(job.id, job.title) }, enabled = !work.busy) { Text(stringResource(R.string.retry)) }
                    if (job.canCancel) TextButton({ actions.cancelDocument(job.id, job.title) }, enabled = !work.busy) { Text(stringResource(R.string.cancel)) }
                }
            }
        }
        if (jobs.failed.isNotEmpty()) {
            Text(stringResource(R.string.jobs_failed, jobs.failedTotal), fontWeight = FontWeight.SemiBold)
            jobs.failed.forEach { job ->
                JobRow(job.title, job.error.ifBlank { stringResource(R.string.jobs_processing_failed) }) {
                    TextButton({ actions.retryDocument(job.id, job.title) }, enabled = !work.busy) { Text(stringResource(R.string.jobs_retry_ocr)) }
                }
            }
        }
        if (jobs.purges.isNotEmpty()) {
            Text(stringResource(R.string.jobs_purges), fontWeight = FontWeight.SemiBold)
            jobs.purges.forEach { job ->
                val label = stringResource(when (job.status) {
                    "failed" -> R.string.jobs_purge_failed
                    "running" -> R.string.jobs_purge_running
                    else -> R.string.jobs_purge_waiting
                })
                JobRow(label, listOf(job.error, nativeShortTime(job.at)).filter { it.isNotBlank() }.joinToString(" · ")) {
                    if (job.canRetry) TextButton({ actions.retryPurge(job.id) }, enabled = !work.busy) { Text(stringResource(R.string.retry)) }
                }
            }
        }
        jobs.training?.let { training ->
            Text(stringResource(R.string.jobs_learning), fontWeight = FontWeight.SemiBold)
            val label = stringResource(when (training.status) {
                "failed" -> R.string.jobs_learning_failed
                "training" -> R.string.jobs_learning_now
                else -> R.string.jobs_learning_waiting
            })
            JobRow(label, listOf(training.error, nativeShortTime(training.at)).filter { it.isNotBlank() }.joinToString(" · ")) {
                if (training.canRetry) TextButton(actions::retryTraining, enabled = !work.busy) { Text(stringResource(R.string.retry)) }
            }
        }
        if (jobs.workflowFailures.isNotEmpty()) {
            Text(stringResource(R.string.jobs_workflows), fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.jobs_workflows_hint), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
            jobs.workflowFailures.forEach { failure ->
                JobRow("${failure.workflow} · ${failure.documentTitle}",
                    listOf(failure.detail, nativeShortTime(failure.at)).filter { it.isNotBlank() }.joinToString(" · ")) {}
            }
        }
    }
}

@Composable
private fun JobRow(title: String, detail: String, buttons: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title.ifBlank { "—" })
        if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, color = Tone.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { buttons() }
    }
}
