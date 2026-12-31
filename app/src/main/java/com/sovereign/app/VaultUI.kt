package com.sovereign.app

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class VaultEntryUi(
    val id: String = "",
    val name: String,
    val url: String = "",
    val username: String = "",
    val password: String = "",
    val notes: String = "",
    val updatedLabel: String = ""
)

data class VaultPasskeyUi(
    val id: String,
    val rpId: String,
    val rpName: String,
    val userDisplayName: String,
    val credentialId: String,
    val createdLabel: String,
    val lastUsedLabel: String
)

@Composable
fun vaultTextFieldColors(): TextFieldColors {
    val theme = currentTheme()
    return OutlinedTextFieldDefaults.colors(
        focusedTextColor = theme.bodyText,
        unfocusedTextColor = theme.bodyText,
        disabledTextColor = theme.bodyText.copy(alpha = 0.5f),
        errorTextColor = theme.bodyText,
        focusedContainerColor = Color.Transparent,
        unfocusedContainerColor = Color.Transparent,
        disabledContainerColor = Color.Transparent,
        errorContainerColor = Color.Transparent,
        cursorColor = theme.accent,
        errorCursorColor = theme.accent,
        focusedBorderColor = theme.accent,
        unfocusedBorderColor = theme.bodyText.copy(alpha = 0.4f),
        disabledBorderColor = theme.bodyText.copy(alpha = 0.2f),
        errorBorderColor = Color(0xFFEF5350),
        focusedLabelColor = theme.accent,
        unfocusedLabelColor = theme.bodyText.copy(alpha = 0.7f),
        disabledLabelColor = theme.bodyText.copy(alpha = 0.4f),
        errorLabelColor = Color(0xFFEF5350),
        focusedPlaceholderColor = theme.bodyText.copy(alpha = 0.5f),
        unfocusedPlaceholderColor = theme.bodyText.copy(alpha = 0.5f)
    )
}

@Composable
fun VaultLockScreen(
    accent: Color = currentTheme().accent,
    isNewVault: Boolean,
    error: String? = null,
    showBiometricOption: Boolean,
    onUnlock: (String) -> Unit,
    onBiometricUnlock: () -> Unit,
    onForgotPassword: () -> Unit,
    onResetVault: () -> Unit
) {
    var masterPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    var showResetDialog by remember { mutableStateOf(false) }

    val displayError = error ?: localError

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        // January door (First Footing): nine knocks in two groups — four, a breath, five.
        Text(text = stringResource(R.string.str_14), fontSize = 48.sp, modifier = Modifier.januaryFirstFooting())
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = if (isNewVault) tr(R.string.vu_create_sovereign_vault) else tr(R.string.vu_unlock_sovereign_vault),
            color = currentTheme().headingText,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = if (isNewVault) tr(R.string.vu_set_a_master_password_of_at, PassphrasePolicy.MIN_LENGTH) else tr(R.string.vu_enter_your_master_password_to_unlock),
            color = currentTheme().mutedText,
            fontSize = 14.sp
        )
        Spacer(modifier = Modifier.height(24.dp))

        OutlinedTextField(
            value = masterPassword,
            onValueChange = {
                masterPassword = it
                localError = null
            },
            label = { Text(stringResource(R.string.master_password)) },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            textStyle = androidx.compose.ui.text.TextStyle(color = currentTheme().bodyText),
            colors = vaultTextFieldColors()
        )

        if (isNewVault) {
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(
                value = confirmPassword,
                onValueChange = {
                    confirmPassword = it
                    localError = null
                },
                label = { Text(stringResource(R.string.confirm_master_password)) },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                textStyle = androidx.compose.ui.text.TextStyle(color = currentTheme().bodyText),
                colors = vaultTextFieldColors()
            )
        }

        if (!displayError.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = displayError, color = Color(0xFFF87171), fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }

        Spacer(modifier = Modifier.height(24.dp))

        Button(
            onClick = {
                if (isNewVault) {
                    val weak = PassphrasePolicy.problem(masterPassword)
                    if (weak != null) localError = weak
                    else if (masterPassword != confirmPassword) localError = tr(R.string.vu_passwords_do_not_match)
                    else onUnlock(masterPassword)
                } else {
                    if (masterPassword.isEmpty()) localError = tr(R.string.vu_password_cannot_be_empty)
                    else onUnlock(masterPassword)
                }
            },
            modifier = Modifier.fillMaxWidth().height(48.dp),
            colors = ButtonDefaults.buttonColors(containerColor = currentTheme().accent, contentColor = currentTheme().buttonText),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(text = if (isNewVault) tr(R.string.vu_create_vault) else tr(R.string.vu_unlock_vault), fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }

        if (!isNewVault && showBiometricOption) {
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = onBiometricUnlock,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = currentTheme().cardFill, contentColor = currentTheme().bodyText),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(stringResource(R.string.unlock_with_biometrics), fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }

        if (!isNewVault) {
            Spacer(modifier = Modifier.height(16.dp))
            TextButton(onClick = onForgotPassword) {
                Text(stringResource(R.string.forgot_password), color = currentTheme().accent)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.if_you_forget_your_master_password_and_have_no_r),
                color = currentTheme().mutedText, fontSize = 11.sp, textAlign = TextAlign.Center
            )
            TextButton(onClick = { showResetDialog = true }) {
                Text(stringResource(R.string.reset_vault), color = currentTheme().mutedText)
            }

            if (showResetDialog) {
                AlertDialog(
                    onDismissRequest = { showResetDialog = false },
                    title = { Text(stringResource(R.string.reset_vault_2), color = currentTheme().headingText) },
                    text = { Text(stringResource(R.string.this_permanently_deletes_every_entry_in_this_vau), color = currentTheme().bodyText) },
                    containerColor = currentTheme().opaqueCardFill(),
                    confirmButton = {
                        TextButton(onClick = {
                            showResetDialog = false
                            onResetVault()
                        }) { Text(stringResource(R.string.permanently_delete), color = Color(0xFFF87171)) }
                    },
                    dismissButton = {
                        TextButton(onClick = { showResetDialog = false }) { Text(stringResource(R.string.cancel), color = currentTheme().bodyText) }
                    }
                )
            }
        }
    }
}

@Composable
fun VaultListScreen(
    entries: List<VaultEntryUi>,
    accent: Color = currentTheme().accent,
    onLock: () -> Unit = {},
    onAddEntry: () -> Unit = {},
    onImportCsv: () -> Unit = {},
    onSettings: () -> Unit = {},
    onPasskeys: () -> Unit = {},
    passkeyCount: Int = 0,
    onCodes: () -> Unit = {},
    totpCount: Int = 0,
    onCards: () -> Unit = {},
    cardCount: Int = 0,
    onSecurityKeys: () -> Unit = {},
    securityKeyCount: Int = 0,
    onEntryClick: (VaultEntryUi) -> Unit = {},
    onCopyUsername: (String) -> Unit = {},
    onCopyPassword: (String) -> Unit = {}
) {
    var searchQuery by remember { mutableStateOf("") }
    val filteredEntries = entries.filter {
        searchQuery.isBlank() ||
                it.name.contains(searchQuery, ignoreCase = true) ||
                it.username.contains(searchQuery, ignoreCase = true) ||
                it.url.contains(searchQuery, ignoreCase = true)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(top = 12.dp, start = 16.dp, end = 16.dp, bottom = 16.dp)
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.password_vault),
                color = currentTheme().headingText,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier.weight(1f)
            )
            FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onSettings,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = currentTheme().cardFill,
                        contentColor = currentTheme().bodyText
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.height(36.dp)
                ) {
                    FitText(stringResource(R.string.settings), fontSize = 12.sp, maxLines = 1, softWrap = false)
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = onLock,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = currentTheme().cardFill,
                        contentColor = currentTheme().bodyText
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.height(36.dp)
                ) {
                    FitText(stringResource(R.string.logout), fontSize = 12.sp, color = Color(0xFFF87171), maxLines = 1, softWrap = false)
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text(stringResource(R.string.search_entries), color = currentTheme().mutedText, fontSize = 13.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            textStyle = androidx.compose.ui.text.TextStyle(color = currentTheme().bodyText),
            colors = vaultTextFieldColors()
        )

        Spacer(modifier = Modifier.height(16.dp))

        Button(
            onClick = onAddEntry,
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = currentTheme().accent,
                contentColor = currentTheme().buttonText
            ),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(stringResource(R.string.add_entry), fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }

        Spacer(modifier = Modifier.height(12.dp))

        Button(
            onClick = onImportCsv,
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = currentTheme().cardFill,
                contentColor = currentTheme().bodyText
            ),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(stringResource(R.string.import_from_csv), fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }

        Spacer(modifier = Modifier.height(12.dp))

        Button(
            onClick = onPasskeys,
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = currentTheme().cardFill,
                contentColor = currentTheme().bodyText
            ),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(
                text = if (passkeyCount > 0) tr(R.string.auto_passkeys, passkeyCount) else tr(R.string.passkeys),
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Button(
            onClick = onCodes,
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = currentTheme().cardFill,
                contentColor = currentTheme().bodyText
            ),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(
                text = if (totpCount > 0) tr(R.string.vu_2fa_codes, totpCount) else tr(R.string.s_2fa_codes),
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Button(
            onClick = onCards,
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = currentTheme().cardFill,
                contentColor = currentTheme().bodyText
            ),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(
                text = if (cardCount > 0) tr(R.string.auto_cards, cardCount) else tr(R.string.cards),
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Button(
            onClick = onSecurityKeys,
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = currentTheme().cardFill,
                contentColor = currentTheme().bodyText
            ),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(
                text = if (securityKeyCount > 0) tr(R.string.vu_security_keys, securityKeyCount) else tr(R.string.security_keys),
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        if (filteredEntries.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (searchQuery.isBlank()) tr(R.string.vu_no_entries_in_vault_yet) else tr(R.string.vu_no_matching_entries),
                    color = currentTheme().mutedText,
                    fontSize = 14.sp
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
            ) {
                filteredEntries.forEach { entry ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clickable { onEntryClick(entry) },
                        colors = CardDefaults.cardColors(containerColor = currentTheme().cardFill)
                    ) {
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            itemVerticalAlignment = Alignment.CenterVertically, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entry.name,
                                    color = currentTheme().bodyText,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                if (entry.username.isNotBlank()) {
                                    Text(
                                        text = entry.username,
                                        color = currentTheme().mutedText,
                                        fontSize = 13.sp
                                    )
                                }
                                if (entry.updatedLabel.isNotBlank()) {
                                    Text(
                                        text = stringResource(R.string.fmt_updated_label, entry.updatedLabel),
                                        color = currentTheme().mutedText,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                            FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (entry.username.isNotBlank()) {
                                    TextButton(onClick = { onCopyUsername(entry.username) }) {
                                        Text(stringResource(R.string.user), fontSize = 12.sp, color = currentTheme().accent)
                                    }
                                }
                                if (entry.password.isNotBlank()) {
                                    TextButton(onClick = { onCopyPassword(entry.password) }) {
                                        Text(stringResource(R.string.pass), fontSize = 12.sp, color = currentTheme().accent)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun VaultPasskeysScreen(
    passkeys: List<VaultPasskeyUi>,
    accent: Color = currentTheme().accent,
    onBack: () -> Unit,
    onDelete: (String) -> Unit
) {
    var items by remember(passkeys) { mutableStateOf(passkeys) }
    var selected by remember { mutableStateOf<VaultPasskeyUi?>(null) }
    var confirmDelete by remember { mutableStateOf<VaultPasskeyUi?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Text(
            stringResource(R.string.back),
            color = currentTheme().accent,
            fontSize = 14.sp,
            modifier = Modifier.clickable { onBack() }
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            stringResource(R.string.passkeys),
            color = currentTheme().headingText,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            stringResource(R.string.stored_encrypted_in_your_vault_the_private_key_i),
            color = currentTheme().mutedText,
            fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(16.dp))

        if (items.isEmpty()) {
            Text(
                stringResource(R.string.no_passkeys_yet_passkeys_you_create_with_soverei),
                color = currentTheme().mutedText,
                fontSize = 13.sp
            )
        }

        items.forEach { pk ->
            val title = pk.rpName.ifBlank { pk.rpId }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(currentTheme().cardFill)
                    .clickable { selected = pk }
                    .padding(14.dp)
            ) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    FitText(
                        title,
                        color = currentTheme().headingText,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        pk.createdLabel,
                        color = currentTheme().mutedText,
                        fontSize = 11.sp
                    )
                }
                if (pk.userDisplayName.isNotBlank()) {
                    FitText(
                        pk.userDisplayName,
                        color = currentTheme().bodyText,
                        fontSize = 12.sp,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                FitText(
                    pk.rpId,
                    color = currentTheme().mutedText,
                    fontSize = 11.sp,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }

    selected?.let { pk ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(pk.rpName.ifBlank { pk.rpId }, color = currentTheme().headingText) },
            text = {
                Column {
                    Text(stringResource(R.string.fmt_site_label, pk.rpId), color = currentTheme().bodyText, fontSize = 13.sp)
                    if (pk.userDisplayName.isNotBlank()) {
                        Text(stringResource(R.string.fmt_account_label, pk.userDisplayName), color = currentTheme().bodyText, fontSize = 13.sp)
                    }
                    Text(stringResource(R.string.fmt_created_label, pk.createdLabel), color = currentTheme().bodyText, fontSize = 13.sp)
                    Text(stringResource(R.string.fmt_last_used_label, pk.lastUsedLabel), color = currentTheme().bodyText, fontSize = 13.sp)
                    FitText(
                        stringResource(R.string.fmt_credential_id, pk.credentialId.take(24)),
                        color = currentTheme().mutedText,
                        fontSize = 11.sp,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            },
            containerColor = currentTheme().opaqueCardFill(),
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = pk
                    selected = null
                }) { Text(stringResource(R.string.delete), color = Color(0xFFEF4444)) }
            },
            dismissButton = {
                TextButton(onClick = { selected = null }) { Text(stringResource(R.string.close), color = currentTheme().bodyText) }
            }
        )
    }

    confirmDelete?.let { pk ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(stringResource(R.string.delete_this_passkey), color = currentTheme().headingText) },
            text = {
                Text(
                    stringResource(R.string.fmt_passkey_delete_warn, pk.rpId),
                    color = currentTheme().bodyText,
                    fontSize = 13.sp
                )
            },
            containerColor = currentTheme().opaqueCardFill(),
            confirmButton = {
                TextButton(onClick = {
                    onDelete(pk.id)
                    items = items.filterNot { it.id == pk.id }
                    confirmDelete = null
                }) { Text(stringResource(R.string.delete), color = Color(0xFFEF4444)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text(stringResource(R.string.cancel), color = currentTheme().bodyText) }
            }
        )
    }
}

@Composable
fun VaultEditorScreen(
    entry: VaultEntryUi = VaultEntryUi(name = ""),
    accent: Color = currentTheme().accent,
    onSave: (VaultEntryUi) -> Unit = {},
    onDelete: (String) -> Unit = {},
    onBack: () -> Unit = {},
    onRevealRequest: ((() -> Unit) -> Unit)? = null
) {
    var name by remember { mutableStateOf(entry.name) }
    var url by remember { mutableStateOf(entry.url) }
    var username by remember { mutableStateOf(entry.username) }
    var password by remember { mutableStateOf(entry.password) }
    var notes by remember { mutableStateOf(entry.notes) }
    var passwordVisible by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(onClick = onBack) {
                Text(stringResource(R.string.back), color = currentTheme().accent, fontSize = 14.sp)
            }
            Text(
                text = if (entry.id.isBlank()) tr(R.string.vu_new_entry) else tr(R.string.vu_edit_entry),
                color = currentTheme().headingText,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            TextButton(
                onClick = {
                    if (name.isNotBlank()) {
                        onSave(
                            entry.copy(
                                name = name,
                                url = url,
                                username = username,
                                password = password,
                                notes = notes
                            )
                        )
                    }
                }
            ) {
                Text(stringResource(R.string.save), color = currentTheme().accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text(stringResource(R.string.title_name)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = vaultTextFieldColors()
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text(stringResource(R.string.website_url)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = vaultTextFieldColors()
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text(stringResource(R.string.username_email)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = vaultTextFieldColors()
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text(stringResource(R.string.password)) },
            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
            singleLine = true,
            trailingIcon = {
                TextButton(onClick = {
                    if (passwordVisible) {
                        passwordVisible = false
                    } else if (onRevealRequest != null) {
                        // Revealing a stored secret needs a fresh
                        // re-auth check (Security & Privacy section).
                        onRevealRequest { passwordVisible = true }
                    } else {
                        passwordVisible = true
                    }
                }) {
                    Text(if (passwordVisible) tr(R.string.vu_hide) else tr(R.string.vu_show), color = currentTheme().accent, fontSize = 12.sp)
                }
            },
            modifier = Modifier.fillMaxWidth(),
            colors = vaultTextFieldColors()
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = notes,
            onValueChange = { notes = it },
            label = { Text(stringResource(R.string.notes)) },
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp),
            colors = vaultTextFieldColors()
        )

        // Type it on a computer over USB: only with root and a phone that can be a keyboard.
        var usbCan by remember { mutableStateOf(false) }
        var usbOpen by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { usbCan = UsbKeyboard.available() }
        if (usbCan && entry.id.isNotBlank() && (username.isNotEmpty() || password.isNotEmpty())) {
            Spacer(modifier = Modifier.height(16.dp))
            Button(
                // The same fresh check as showing the password.
                onClick = { if (onRevealRequest != null) onRevealRequest { usbOpen = true } else usbOpen = true },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = currentTheme().accent, contentColor = currentTheme().buttonText),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(tr(R.string.auto_usb_button), fontWeight = FontWeight.Bold)
            }
        }
        if (usbOpen) UsbTypeDialog(username, password) { usbOpen = false }

        if (entry.id.isNotBlank()) {
            Spacer(modifier = Modifier.height(24.dp))
            Button(
                onClick = { onDelete(entry.id) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = currentTheme().cardFill,
                    contentColor = Color(0xFFF87171)
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(stringResource(R.string.delete_entry), fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun VaultSettingsScreen(
    accent: Color = currentTheme().accent,
    hasBiometricsEnabled: Boolean,
    onToggleBiometrics: (Boolean) -> Unit,
    hasRecoveryPhrase: Boolean,
    onSetupRecovery: () -> Unit,
    onExportBackup: () -> Unit,
    onRestoreBackup: () -> Unit,
    autoBackupStatus: String,
    autoBackupEnabled: Boolean = false,
    autoBackupFolderName: String? = null,
    autoBackupPassphraseSet: Boolean = false,
    autoBackupBaseName: String = VaultBackupNames.DEFAULT_BASE,
    autoBackupLastText: String? = null,
    autoBackupError: String? = null,
    onToggleAutoBackup: (Boolean) -> Unit = {},
    onPickAutoBackupFolder: () -> Unit = {},
    onSetAutoBackupPassphrase: () -> Unit = {},
    onEditAutoBackupName: () -> Unit = {},
    onBack: () -> Unit,
    onRunPasskeySelfTest: () -> Unit = {},
    passkeySelfTestReport: String? = null,
    onRunPickerTest: () -> Unit = {},
    pickerTestReport: String? = null,
    isDecoySession: Boolean = false,
    autoLockMode: Int = VaultSecurity.DEFAULT_MODE,
    onCycleAutoLock: () -> Unit = {},
    wipeEnabled: Boolean = false,
    onToggleWipe: (Boolean) -> Unit = {},
    decoySet: Boolean = false,
    onSetDecoy: () -> Unit = {},
    onChangeDecoy: () -> Unit = {},
    onRemoveDecoy: () -> Unit = {},
    onDeleteVaultRequest: () -> Unit = {},
    onDeleteDecoyRequest: () -> Unit = {}
) {
    var showWipeWarning by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack) {
                Text(stringResource(R.string.back), color = currentTheme().accent, fontSize = 14.sp)
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.vault_settings),
                color = currentTheme().headingText,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = currentTheme().cardFill)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(stringResource(R.string.vault_security), color = currentTheme().accent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(16.dp))

                if (!isDecoySession) {
                // Row 1: Biometrics
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.biometric_unlock), color = currentTheme().bodyText, fontSize = 16.sp)
                    Switch(
                        checked = hasBiometricsEnabled,
                        onCheckedChange = onToggleBiometrics,
                        colors = SwitchDefaults.colors(checkedThumbColor = currentTheme().accent, checkedTrackColor = currentTheme().accent.copy(alpha = 0.5f))
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Row 2: Recovery Phrase
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSetupRecovery() }
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.recovery_phrase), color = currentTheme().bodyText, fontSize = 16.sp)
                    Text(
                        text = if (hasRecoveryPhrase) tr(R.string.set_2) else tr(R.string.vu_not_set),
                        color = if (hasRecoveryPhrase) Color(0xFF4ADE80) else currentTheme().mutedText,
                        fontSize = 14.sp,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))
                }

                // Row 3: Backup
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.backup), color = currentTheme().bodyText, fontSize = 16.sp)
                    FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onExportBackup, colors = ButtonDefaults.buttonColors(containerColor = currentTheme().cardFill, contentColor = currentTheme().bodyText)) {
                            Text(stringResource(R.string.export))
                        }
                        if (!isDecoySession) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(onClick = onRestoreBackup, colors = ButtonDefaults.buttonColors(containerColor = currentTheme().cardFill, contentColor = currentTheme().bodyText)) {
                                Text(stringResource(R.string.restore))
                            }
                        }
                    }
                }

                Text(
                    text = stringResource(R.string.the_backup_file_holds_your_entries_passkeys_2fa),
                    color = currentTheme().mutedText, fontSize = 12.sp
                )

                Spacer(modifier = Modifier.height(16.dp))

                // Row 4: Auto-backup status
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.auto_backup_status), color = currentTheme().bodyText, fontSize = 16.sp)
                    Text(
                        text = autoBackupStatus,
                        color = currentTheme().mutedText,
                        fontSize = 14.sp,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Security & Privacy section (approved 2026-12-06). Shown on
        // both sides; rows that belong to the real vault alone (wipe,
        // decoy management) are gated inside, so the decoy side never
        // shows a trace of the real vault.
        run {
            Spacer(modifier = Modifier.height(24.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = currentTheme().cardFill)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.security_privacy), color = currentTheme().accent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(16.dp))

                    // Auto-lock timer
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onCycleAutoLock() }
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.auto_lock), color = currentTheme().bodyText, fontSize = 16.sp)
                            Text(
                                stringResource(R.string.locks_after_this_long_with_no_activity_tap_to_ch),
                                color = currentTheme().mutedText, fontSize = 12.sp
                            )
                        }
                        Text(
                            text = VaultSecurity.autoLockLabel(autoLockMode),
                            color = currentTheme().accent,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Re-auth for sensitive actions (always on)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.fresh_check_for_secrets), color = currentTheme().bodyText, fontSize = 16.sp)
                            Text(
                                stringResource(R.string.revealing_a_password_or_exporting_a_backup_asks),
                                color = currentTheme().mutedText, fontSize = 12.sp
                            )
                        }
                        Text(stringResource(R.string.on), color = Color(0xFF4ADE80), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Screenshot & recents shield (always on)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.screenshot_shield), color = currentTheme().bodyText, fontSize = 16.sp)
                            Text(
                                stringResource(R.string.vault_screens_can_t_be_screenshotted_or_recorded),
                                color = currentTheme().mutedText, fontSize = 12.sp
                            )
                        }
                        Text(stringResource(R.string.on), color = Color(0xFF4ADE80), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Automatic backup — this store only: its own
                    // folder, its own passphrase, its own files. The
                    // other store's setup is separate and nothing here
                    // reads or touches it. Shown on both sides.
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.automatic_backup), color = currentTheme().bodyText, fontSize = 16.sp)
                            Text(
                                stringResource(R.string.after_every_change_an_encrypted_backup_of_this_v),
                                color = currentTheme().mutedText, fontSize = 12.sp
                            )
                        }
                        Switch(
                            checked = autoBackupEnabled,
                            onCheckedChange = onToggleAutoBackup,
                            colors = SwitchDefaults.colors(checkedThumbColor = currentTheme().accent, checkedTrackColor = currentTheme().accent.copy(alpha = 0.5f))
                        )
                    }

                    if (autoBackupEnabled) {
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { onPickAutoBackupFolder() }.padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.backup_folder), color = currentTheme().bodyText, fontSize = 16.sp)
                                Text(
                                    stringResource(R.string.if_this_folder_syncs_to_a_cloud_account_this_bac),
                                    color = currentTheme().mutedText, fontSize = 12.sp
                                )
                            }
                            Text(
                                text = autoBackupFolderName ?: tr(R.string.vu_not_chosen),
                                color = if (autoBackupFolderName != null) currentTheme().accent else Color(0xFFF87171),
                                fontSize = 14.sp, fontWeight = FontWeight.Medium
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.backup_passphrase_2), color = currentTheme().bodyText, fontSize = 16.sp)
                                Text(
                                    stringResource(R.string.stored_only_inside_this_vault_s_encrypted_data),
                                    color = currentTheme().mutedText, fontSize = 12.sp
                                )
                            }
                            TextButton(onClick = onSetAutoBackupPassphrase) {
                                Text(
                                    if (autoBackupPassphraseSet) tr(R.string.change) else tr(R.string.set),
                                    color = currentTheme().accent, fontSize = 14.sp, fontWeight = FontWeight.Medium
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { onEditAutoBackupName() }.padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.backup_file_name_2), color = currentTheme().bodyText, fontSize = 16.sp)
                                Text(
                                    stringResource(R.string.new_backups_are_named_with_this_plus_the_date_an),
                                    color = currentTheme().mutedText, fontSize = 12.sp
                                )
                            }
                            Text(
                                text = autoBackupBaseName,
                                color = currentTheme().accent,
                                fontSize = 14.sp, fontWeight = FontWeight.Medium
                            )
                        }

                        Text(
                            text = if (autoBackupLastText != null) tr(R.string.auto_last_backup, autoBackupLastText) else tr(R.string.auto_last_backup_not_yet),
                            color = currentTheme().mutedText, fontSize = 12.sp
                        )
                        if (autoBackupError != null) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(autoBackupError, color = Color(0xFFF87171), fontSize = 12.sp)
                        }
                    }

                    if (!isDecoySession) {
                    Spacer(modifier = Modifier.height(8.dp))

                    // Failed-attempt wipe
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.wipe_after_10_wrong_passwords), color = currentTheme().bodyText, fontSize = 16.sp)
                            Text(
                                stringResource(R.string.ten_wrong_unlock_tries_in_a_row_erase_this_vault),
                                color = currentTheme().mutedText, fontSize = 12.sp
                            )
                        }
                        Switch(
                            checked = wipeEnabled,
                            onCheckedChange = { wantOn ->
                                if (wantOn) showWipeWarning = true else onToggleWipe(false)
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = currentTheme().accent, checkedTrackColor = currentTheme().accent.copy(alpha = 0.5f))
                        )
                    }
                    }

                    if (!isDecoySession) {
                    Spacer(modifier = Modifier.height(8.dp))

                    // Decoy PIN
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.decoy_pin), color = currentTheme().bodyText, fontSize = 16.sp)
                            Text(
                                stringResource(R.string.decoy_pin_opens_a_separate_vault),
                                color = currentTheme().mutedText, fontSize = 12.sp
                            )
                        }
                        if (!decoySet) {
                            TextButton(onClick = onSetDecoy) {
                                Text(stringResource(R.string.set), color = currentTheme().accent, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            }
                        } else {
                            Text(stringResource(R.string.set_2), color = Color(0xFF4ADE80), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    if (decoySet) {
                        FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = onChangeDecoy) {
                                Text(stringResource(R.string.change_decoy_pin_2), color = currentTheme().accent, fontSize = 13.sp)
                            }
                            TextButton(onClick = onRemoveDecoy) {
                                Text(stringResource(R.string.remove), color = Color(0xFFF87171), fontSize = 13.sp)
                            }
                        }
                    }
                    }

                    if (isDecoySession) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.vault_pin), color = currentTheme().bodyText, fontSize = 16.sp)
                                Text(
                                    stringResource(R.string.change_the_pin_that_opens_this_vault),
                                    color = currentTheme().mutedText, fontSize = 12.sp
                                )
                            }
                            TextButton(onClick = onChangeDecoy) {
                                Text(stringResource(R.string.change), color = currentTheme().accent, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // Offline proof line — a fact about this build, not a promise.
                    Text(
                        text = stringResource(R.string.this_vault_never_touches_the_network_everything),
                        color = currentTheme().mutedText, fontSize = 12.sp
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    // Danger zone — same card, per the founder's call:
                    // one card holds all of it. Deletes the vault you
                    // are in; the host confirms with its own password.
                    Text(stringResource(R.string.danger_zone), color = Color(0xFFF87171), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.deleting_the_vault_erases_every_login_passkey_an),
                        color = currentTheme().mutedText, fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        onClick = if (isDecoySession) onDeleteDecoyRequest else onDeleteVaultRequest,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB91C1C), contentColor = Color.White)
                    ) {
                        Text(stringResource(R.string.delete_vault), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (showWipeWarning) {
                AlertDialog(
                    onDismissRequest = { showWipeWarning = false },
                    title = { Text(stringResource(R.string.turn_on_wipe), color = currentTheme().headingText) },
                    text = {
                        Text(
                            stringResource(R.string.if_someone_enters_the_wrong_password_10_times_in),
                            color = currentTheme().bodyText
                        )
                    },
                    containerColor = currentTheme().opaqueCardFill(),
                    confirmButton = {
                        TextButton(onClick = {
                            showWipeWarning = false
                            onToggleWipe(true)
                        }) { Text(stringResource(R.string.turn_on_wipe_2), color = Color(0xFFF87171)) }
                    },
                    dismissButton = {
                        TextButton(onClick = { showWipeWarning = false }) { Text(stringResource(R.string.cancel), color = currentTheme().bodyText) }
                    }
                )
            }
        }


        // Passkey self-test (PasskeySelfTest.kt) — removable hook.
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.passkey_self_test),
            color = accent,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.creates_a_throwaway_passkey_for_a_fake_site_stor),
            color = currentTheme().bodyText,
            fontSize = 13.sp,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = onRunPasskeySelfTest,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF2A2A35),
                contentColor = Color.White
            ),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(text = stringResource(R.string.run_self_test), color = accent, fontWeight = FontWeight.Bold)
        }
        if (passkeySelfTestReport != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = passkeySelfTestReport,
                color = currentTheme().bodyText,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier.fillMaxWidth()
            )
        }

        // System picker test (PasskeyPickerTest.kt) — removable hook.
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.system_picker_test),
            color = accent,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.asks_android_credential_manager_itself_for_a_pas),
            color = currentTheme().bodyText,
            fontSize = 13.sp,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = onRunPickerTest,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF2A2A35),
                contentColor = Color.White
            ),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(text = stringResource(R.string.run_picker_test), color = accent, fontWeight = FontWeight.Bold)
        }
        if (pickerTestReport != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = pickerTestReport,
                color = currentTheme().bodyText,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
fun RecoveryPhraseScreen(
    words: List<String>,
    onBack: () -> Unit,
    onConfirm: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(24.dp)
    ) {
        TextButton(onClick = onBack) {
            Text(stringResource(R.string.back), color = Color(0xFFF97316), fontSize = 16.sp)
        }

        Text(
            text = stringResource(R.string.recovery_phrase_2),
            color = Color(0xFFF97316),
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = tr(R.string.vam_write_down_these_24_words_in),
            color = Color(0xFFBDBDBD),
            fontSize = 14.sp
        )

        Spacer(modifier = Modifier.height(24.dp))

        Row(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                for (i in 0 until 12) {
                    Text(
                        text = "${i + 1}. ${words.getOrElse(i) { "" }}",
                        color = Color.White,
                        fontSize = 16.sp,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                for (i in 12 until 24) {
                    Text(
                        text = "${i + 1}. ${words.getOrElse(i) { "" }}",
                        color = Color.White,
                        fontSize = 16.sp,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        Button(
            onClick = onConfirm,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFFF97316),
                contentColor = Color.Black
            )
        ) {
            Text(stringResource(R.string.i_have_saved_this_phrase), fontSize = 16.sp)
        }
    }
}

@Composable
fun VaultRecoverySetupScreen(
    phrase: List<String>,
    accent: Color = currentTheme().accent,
    onConfirmComplete: () -> Unit,
    onBack: () -> Unit
) {
    var step by remember { mutableStateOf(1) }
    val testIndices = remember { phrase.indices.shuffled().take(3).sorted() }
    val inputs = remember { mutableStateMapOf<Int, String>() }
    var error by remember { mutableStateOf<String?>(null) }

    if (step == 1) {
        RecoveryPhraseScreen(
            words = phrase,
            onBack = onBack,
            onConfirm = { step = 2 }
        )
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { step = 1 }) {
                    Text(stringResource(R.string.back), color = currentTheme().accent, fontSize = 14.sp)
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.confirm_phrase),
                    color = currentTheme().headingText,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(stringResource(R.string.confirm_you_saved_the_phrase_by_entering_the_fol), color = currentTheme().mutedText)
            Spacer(modifier = Modifier.height(16.dp))

            testIndices.forEach { index ->
                OutlinedTextField(
                    value = inputs[index] ?: "",
                    onValueChange = {
                        inputs[index] = it.trim()
                        error = null
                    },
                    label = { Text(stringResource(R.string.fmt_word_n, index + 1)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = androidx.compose.ui.text.TextStyle(color = Color.White),
                    colors = vaultTextFieldColors()
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            if (error != null) {
                Text(error!!, color = Color(0xFFF87171), fontSize = 14.sp)
                Spacer(modifier = Modifier.height(8.dp))
            }

            Spacer(modifier = Modifier.height(16.dp))
            Button(
                onClick = {
                    val allMatch = testIndices.all { index ->
                        inputs[index].equals(phrase[index], ignoreCase = true)
                    }
                    if (allMatch) {
                        onConfirmComplete()
                    } else {
                        error = tr(R.string.vu_one_or_more_words_are_incorrect)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = currentTheme().accent, contentColor = currentTheme().buttonText)
            ) {
                Text(stringResource(R.string.confirm))
            }
        }
    }
}

@Composable
fun VaultRecoveryEntryScreen(
    accent: Color = currentTheme().accent,
    error: String?,
    backoffRemainingSeconds: Int = 0,
    extraRequired: Boolean = false,
    onRestore: (List<String>, String, String?) -> Unit,
    onBack: () -> Unit
) {
    var phraseInput by remember { mutableStateOf("") }
    var extraWord by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    val displayError = error ?: localError

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack) {
                Text(stringResource(R.string.back), color = currentTheme().accent, fontSize = 14.sp)
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.recover_vault),
                color = currentTheme().headingText,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text(stringResource(R.string.enter_your_24_word_recovery_phrase_separated_by), color = currentTheme().mutedText)
        Spacer(modifier = Modifier.height(8.dp))

        OutlinedTextField(
            value = phraseInput,
            onValueChange = {
                phraseInput = it
                localError = null
            },
            modifier = Modifier.fillMaxWidth().height(120.dp),
            colors = vaultTextFieldColors()
        )

        if (extraRequired) {
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                stringResource(R.string.this_vault_s_recovery_also_needs_the_25th_word_s),
                color = currentTheme().mutedText
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = extraWord,
                onValueChange = {
                    extraWord = it
                    localError = null
                },
                label = { Text(stringResource(R.string.s_25th_word)) },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = vaultTextFieldColors()
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
        OutlinedTextField(
            value = newPassword,
            onValueChange = {
                newPassword = it
                localError = null
            },
            label = { Text(stringResource(R.string.new_master_password)) },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = vaultTextFieldColors()
        )

        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = confirmPassword,
            onValueChange = {
                confirmPassword = it
                localError = null
            },
            label = { Text(stringResource(R.string.confirm_new_password)) },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = vaultTextFieldColors()
        )

        if (displayError != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(displayError, color = Color(0xFFF87171), fontSize = 14.sp)
        }

        Spacer(modifier = Modifier.height(16.dp))
        Button(
            onClick = {
                val words = phraseInput.trim().split("\\s+".toRegex())
                if (words.size != 24) {
                    localError = tr(R.string.vu_please_enter_exactly_24_words)
                } else if (extraRequired && extraWord.isBlank()) {
                    localError = tr(R.string.vu_enter_your_25th_word)
                } else if (PassphrasePolicy.problem(newPassword) != null) {
                    localError = PassphrasePolicy.problem(newPassword)
                } else if (newPassword != confirmPassword) {
                    localError = tr(R.string.vu_passwords_do_not_match)
                } else {
                    onRestore(words, newPassword, if (extraRequired) extraWord else null)
                }
            },
            modifier = Modifier.fillMaxWidth().height(48.dp),
            enabled = backoffRemainingSeconds <= 0,
            colors = ButtonDefaults.buttonColors(containerColor = currentTheme().accent, contentColor = currentTheme().buttonText)
        ) {
            if (backoffRemainingSeconds > 0) {
                Text(stringResource(R.string.fmt_try_again_in, backoffRemainingSeconds), fontSize = 16.sp, fontWeight = FontWeight.Bold)
            } else {
                Text(stringResource(R.string.recover_vault), fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

// ============================================================================
// 2FA Codes (TOTP / HOTP) — Vault 2FA generator UI.
// Codes are generated on-device from seeds stored in the encrypted vault
// payload (see SovereignVault + TotpEngine). Manual setup-key entry only;
// the seed is never shown again after saving and never leaves the vault.
// ============================================================================

private fun totpAlgorithmOf(name: String): TotpAlgorithm {
    return try {
        TotpAlgorithm.valueOf(name.uppercase())
    } catch (e: Exception) {
        TotpAlgorithm.SHA1
    }
}

private fun formatTotpCode(code: String): String {
    if (code.length <= 4) return code
    val split = (code.length + 1) / 2
    return code.substring(0, split) + " " + code.substring(split)
}

@Composable
fun VaultCodesScreen(
    totps: List<VaultTotp>,
    accent: Color = currentTheme().accent,
    onBack: () -> Unit,
    onAddTotp: () -> Unit,
    onScanQr: () -> Unit,
    onImportPhoto: () -> Unit,
    onEditTotp: (String) -> Unit,
    onCopyCode: (String) -> Unit,
    onDelete: (String) -> Unit,
    onAdvanceHotp: (VaultTotp) -> Unit
) {
    var items by remember(totps) { mutableStateOf(totps) }
    var confirmDelete by remember { mutableStateOf<VaultTotp?>(null) }
    var nowSeconds by remember { mutableStateOf(System.currentTimeMillis() / 1000L) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(1000L)
            nowSeconds = System.currentTimeMillis() / 1000L
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Text(
            stringResource(R.string.back),
            color = currentTheme().accent,
            fontSize = 14.sp,
            modifier = Modifier.clickable { onBack() }
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            stringResource(R.string.s_2fa_codes),
            color = currentTheme().headingText,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            stringResource(R.string.one_time_codes_generated_on_this_device_setup_ke),
            color = currentTheme().mutedText,
            fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(16.dp))

        Button(
            onClick = onScanQr,
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = currentTheme().accent,
                contentColor = currentTheme().buttonText
            ),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(stringResource(R.string.scan_qr_code), fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }

        Spacer(modifier = Modifier.height(12.dp))

        Button(
            onClick = onImportPhoto,
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = currentTheme().cardFill,
                contentColor = currentTheme().bodyText
            ),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(stringResource(R.string.import_from_photo), fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }

        Spacer(modifier = Modifier.height(12.dp))

        Button(
            onClick = onAddTotp,
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = currentTheme().cardFill,
                contentColor = currentTheme().bodyText
            ),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(stringResource(R.string.enter_key_manually_advanced), fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }

        Spacer(modifier = Modifier.height(16.dp))

        if (items.isEmpty()) {
            Text(
                stringResource(R.string.no_codes_yet_scan_the_qr_code_an_account_shows_w),
                color = currentTheme().mutedText,
                fontSize = 13.sp
            )
        }

        items.forEach { tp ->
            val label = listOf(tp.issuer, tp.accountName).filter { it.isNotBlank() }
                .joinToString(" · ").ifBlank { tr(R.string.vu_unnamed_code) }
            val secretBytes = Base32.decode(tp.secret)
            val code: String? = if (secretBytes == null) {
                null
            } else if (tp.type == "HOTP") {
                Totp.hotp(secretBytes, tp.counter, tp.digits, totpAlgorithmOf(tp.algorithm))
            } else {
                Totp.totp(secretBytes, nowSeconds, tp.period, tp.digits, totpAlgorithmOf(tp.algorithm))
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(currentTheme().cardFill)
                    .padding(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FitText(
                        label,
                        color = currentTheme().headingText,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = if (tp.type == "HOTP") "Counter ${tp.counter}" else "${Totp.secondsRemaining(nowSeconds, tp.period)}s",
                        color = currentTheme().mutedText,
                        fontSize = 11.sp
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                if (code != null) {
                    Text(
                        formatTotpCode(code),
                        color = currentTheme().bodyText,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold
                    )
                } else {
                    Text(
                        stringResource(R.string.invalid_setup_key_edit_this_code_and_re_enter_th),
                        color = Color(0xFFEF4444),
                        fontSize = 13.sp
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (code != null) {
                        TextButton(onClick = { onCopyCode(code) }) {
                            Text(stringResource(R.string.copy), fontSize = 12.sp, color = currentTheme().accent)
                        }
                    }
                    if (tp.type == "HOTP" && code != null) {
                        TextButton(onClick = {
                            val advanced = tp.copy(counter = tp.counter + 1)
                            items = items.map { if (it.id == tp.id) advanced else it }
                            onAdvanceHotp(tp)
                        }) {
                            Text(stringResource(R.string.use_next), fontSize = 12.sp, color = currentTheme().accent)
                        }
                    }
                    TextButton(onClick = { onEditTotp(tp.id) }) {
                        Text(stringResource(R.string.edit), fontSize = 12.sp, color = currentTheme().accent)
                    }
                    TextButton(onClick = { confirmDelete = tp }) {
                        Text(stringResource(R.string.delete), fontSize = 12.sp, color = Color(0xFFEF4444))
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }

    confirmDelete?.let { tp ->
        val label = listOf(tp.issuer, tp.accountName).filter { it.isNotBlank() }
            .joinToString(" · ").ifBlank { tr(R.string.vu_this_code) }
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(stringResource(R.string.delete_this_code), color = currentTheme().headingText) },
            text = {
                Text(
                    stringResource(R.string.fmt_totp_delete_warn, label),
                    color = currentTheme().bodyText,
                    fontSize = 13.sp
                )
            },
            containerColor = currentTheme().opaqueCardFill(),
            confirmButton = {
                TextButton(onClick = {
                    onDelete(tp.id)
                    items = items.filterNot { it.id == tp.id }
                    confirmDelete = null
                }) { Text(stringResource(R.string.delete), color = Color(0xFFEF4444)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text(stringResource(R.string.cancel), color = currentTheme().bodyText) }
            }
        )
    }
}

@Composable
fun VaultTotpEditorScreen(
    existing: VaultTotp? = null,
    accent: Color = currentTheme().accent,
    onSave: (VaultTotp) -> Unit = {},
    onDelete: (String) -> Unit = {},
    onBack: () -> Unit = {}
) {
    var issuer by remember { mutableStateOf(existing?.issuer ?: "") }
    var accountName by remember { mutableStateOf(existing?.accountName ?: "") }
    var secret by remember { mutableStateOf(existing?.secret ?: "") }
    var secretVisible by remember { mutableStateOf(false) }
    var type by remember { mutableStateOf(existing?.type ?: "TOTP") }
    var algorithm by remember { mutableStateOf(existing?.algorithm ?: "SHA1") }
    var digits by remember { mutableStateOf(existing?.digits ?: 6) }
    var periodText by remember { mutableStateOf((existing?.period ?: 30).toString()) }
    var counterText by remember { mutableStateOf((existing?.counter ?: 0L).toString()) }
    var localError by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(onClick = onBack) {
                Text(stringResource(R.string.back), color = currentTheme().accent, fontSize = 14.sp)
            }
            Text(
                text = if (existing == null || existing.id.isBlank()) tr(R.string.auto_new_code) else tr(R.string.auto_edit_code),
                color = currentTheme().headingText,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            TextButton(
                onClick = {
                    val decoded = Base32.decode(secret)
                    val period = periodText.toIntOrNull() ?: -1
                    val counter = counterText.toLongOrNull() ?: -1L
                    localError = when {
                        accountName.isBlank() -> tr(R.string.vu_account_name_is_required)
                        secret.isBlank() -> tr(R.string.vu_setup_key_is_required)
                        decoded == null || decoded.isEmpty() -> tr(R.string.auto_that_setup_key_is_not_valid_base32)
                        type == "TOTP" && (period < 5 || period > 300) -> tr(R.string.auto_period_must_be_between_5_and_300_seconds)
                        type == "HOTP" && counter < 0L -> tr(R.string.auto_counter_must_be_0_or_higher)
                        else -> null
                    }
                    if (localError == null) {
                        val base = existing
                        val toSave = if (base != null && base.id.isNotBlank()) {
                            base.copy(
                                issuer = issuer.trim(),
                                accountName = accountName.trim(),
                                secret = secret.trim(),
                                type = type,
                                algorithm = algorithm,
                                digits = digits,
                                period = period,
                                counter = counter
                            )
                        } else {
                            VaultTotp(
                                issuer = issuer.trim(),
                                accountName = accountName.trim(),
                                secret = secret.trim(),
                                type = type,
                                algorithm = algorithm,
                                digits = digits,
                                period = period,
                                counter = counter
                            )
                        }
                        onSave(toSave)
                    }
                }
            ) {
                Text(stringResource(R.string.save), color = currentTheme().accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        OutlinedTextField(
            value = issuer,
            onValueChange = { issuer = it },
            label = { Text(stringResource(R.string.issuer_e_g_google)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = vaultTextFieldColors()
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = accountName,
            onValueChange = { accountName = it },
            label = { Text(stringResource(R.string.account_name)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = vaultTextFieldColors()
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = secret,
            onValueChange = { secret = it },
            label = { Text(stringResource(R.string.setup_key_base32)) },
            visualTransformation = if (secretVisible) VisualTransformation.None else PasswordVisualTransformation(),
            singleLine = true,
            trailingIcon = {
                TextButton(onClick = { secretVisible = !secretVisible }) {
                    Text(if (secretVisible) tr(R.string.vu_hide) else tr(R.string.vu_show), color = currentTheme().accent, fontSize = 12.sp)
                }
            },
            modifier = Modifier.fillMaxWidth(),
            colors = vaultTextFieldColors()
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            stringResource(R.string.the_setup_key_is_the_long_string_of_letters_and),
            color = currentTheme().mutedText,
            fontSize = 11.sp
        )

        Spacer(modifier = Modifier.height(16.dp))

        Text(stringResource(R.string.type), color = currentTheme().mutedText, fontSize = 12.sp)
        Spacer(modifier = Modifier.height(6.dp))
        Row {
            listOf("TOTP", "HOTP").forEach { t ->
                Button(
                    onClick = { type = t },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (type == t) currentTheme().accent else currentTheme().cardFill,
                        contentColor = if (type == t) currentTheme().buttonText else currentTheme().bodyText
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.height(36.dp)
                ) {
                    Text(t, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.width(8.dp))
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(stringResource(R.string.algorithm), color = currentTheme().mutedText, fontSize = 12.sp)
        Spacer(modifier = Modifier.height(6.dp))
        Row {
            listOf("SHA1", "SHA256", "SHA512").forEach { a ->
                Button(
                    onClick = { algorithm = a },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (algorithm == a) currentTheme().accent else currentTheme().cardFill,
                        contentColor = if (algorithm == a) currentTheme().buttonText else currentTheme().bodyText
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.height(36.dp)
                ) {
                    Text(a, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.width(8.dp))
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(stringResource(R.string.digits), color = currentTheme().mutedText, fontSize = 12.sp)
        Spacer(modifier = Modifier.height(6.dp))
        Row {
            listOf(6, 7, 8).forEach { d ->
                Button(
                    onClick = { digits = d },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (digits == d) currentTheme().accent else currentTheme().cardFill,
                        contentColor = if (digits == d) currentTheme().buttonText else currentTheme().bodyText
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.height(36.dp)
                ) {
                    Text(d.toString(), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.width(8.dp))
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        if (type == "TOTP") {
            OutlinedTextField(
                value = periodText,
                onValueChange = { periodText = it.filter { ch -> ch.isDigit() } },
                label = { Text(stringResource(R.string.period_seconds)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = vaultTextFieldColors()
            )
        } else {
            OutlinedTextField(
                value = counterText,
                onValueChange = { counterText = it.filter { ch -> ch.isDigit() } },
                label = { Text(stringResource(R.string.counter)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = vaultTextFieldColors()
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                stringResource(R.string.counter_based_codes_advance_every_time_you_use_o),
                color = currentTheme().mutedText,
                fontSize = 11.sp
            )
        }

        if (!localError.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(text = localError!!, color = Color(0xFFF87171), fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }

        if (existing != null && existing.id.isNotBlank()) {
            Spacer(modifier = Modifier.height(24.dp))
            Button(
                onClick = { onDelete(existing.id) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = currentTheme().cardFill,
                    contentColor = Color(0xFFF87171)
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(stringResource(R.string.delete_code), fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun VaultCardsScreen(
    cards: List<VaultCard>,
    accent: Color = currentTheme().accent,
    onBack: () -> Unit,
    onAddCard: () -> Unit,
    onEditCard: (String) -> Unit,
    onCopyNumber: (VaultCard) -> Unit,
    onDelete: (String) -> Unit,
    onRevealRequest: ((() -> Unit) -> Unit)? = null
) {
    var items by remember(cards) { mutableStateOf(cards) }
    var selected by remember { mutableStateOf<VaultCard?>(null) }
    var confirmDelete by remember { mutableStateOf<VaultCard?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Text(
            stringResource(R.string.back),
            color = currentTheme().accent,
            fontSize = 14.sp,
            modifier = Modifier.clickable { onBack() }
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            stringResource(R.string.cards),
            color = currentTheme().headingText,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            stringResource(R.string.your_cards_stored_encrypted_in_your_vault_for_sa),
            color = currentTheme().mutedText,
            fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(16.dp))

        Button(
            onClick = onAddCard,
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = currentTheme().accent,
                contentColor = currentTheme().buttonText
            ),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(stringResource(R.string.add_card), fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }

        Spacer(modifier = Modifier.height(16.dp))

        if (items.isEmpty()) {
            Text(
                stringResource(R.string.no_cards_yet_add_one_and_its_number_stays_encryp),
                color = currentTheme().mutedText,
                fontSize = 13.sp
            )
        }

        items.forEach { card ->
            val brand = CardRules.brandOf(card.number)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(currentTheme().cardFill)
                    .clickable { selected = card }
                    .padding(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FitText(
                        card.label.ifBlank { brand.label },
                        color = currentTheme().headingText,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        brand.label,
                        color = currentTheme().mutedText,
                        fontSize = 11.sp
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        CardRules.masked(card.number),
                        color = currentTheme().bodyText,
                        fontSize = 14.sp
                    )
                    if (card.expiry.isNotBlank()) {
                        Text(
                            stringResource(R.string.fmt_exp_label, card.expiry),
                            color = currentTheme().mutedText,
                            fontSize = 11.sp
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }

    selected?.let { card ->
        val brand = CardRules.brandOf(card.number)
        var revealed by remember(card.id) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(card.label.ifBlank { brand.label }, color = currentTheme().headingText) },
            text = {
                Column {
                    Text(stringResource(R.string.fmt_brand_label, brand.label), color = currentTheme().bodyText, fontSize = 13.sp)
                    if (card.cardholderName.isNotBlank()) {
                        Text(stringResource(R.string.fmt_name_on_card, card.cardholderName), color = currentTheme().bodyText, fontSize = 13.sp)
                    }
                    Text(
                        stringResource(R.string.fmt_number_label, if (revealed) CardRules.grouped(card.number) else CardRules.masked(card.number)),
                        color = currentTheme().bodyText,
                        fontSize = 13.sp
                    )
                    if (card.expiry.isNotBlank()) {
                        Text(stringResource(R.string.fmt_expires_label, card.expiry), color = currentTheme().bodyText, fontSize = 13.sp)
                    }
                    if (revealed && card.cvv.isNotBlank()) {
                        Text(stringResource(R.string.fmt_cvv_label, card.cvv), color = currentTheme().bodyText, fontSize = 13.sp)
                    }
                    if (card.note.isNotBlank()) {
                        Text(stringResource(R.string.fmt_note_label, card.note), color = currentTheme().bodyText, fontSize = 13.sp)
                    }
                    if (!revealed) {
                        Spacer(modifier = Modifier.height(8.dp))
                        TextButton(onClick = {
                            if (onRevealRequest != null) {
                                // Seeing the full number or CVV is
                                // revealing a stored secret: fresh
                                // re-auth first, like a saved password.
                                onRevealRequest { revealed = true }
                            } else {
                                revealed = true
                            }
                        }) {
                            Text(stringResource(R.string.show_number_cvv), color = currentTheme().accent, fontSize = 13.sp)
                        }
                    }
                }
            },
            containerColor = currentTheme().opaqueCardFill(),
            confirmButton = {
                TextButton(onClick = {
                    selected = null
                    onEditCard(card.id)
                }) { Text(stringResource(R.string.edit), color = currentTheme().accent) }
            },
            dismissButton = {
                FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { onCopyNumber(card) }) {
                        Text(stringResource(R.string.copy_number), color = currentTheme().accent)
                    }
                    TextButton(onClick = {
                        confirmDelete = card
                        selected = null
                    }) { Text(stringResource(R.string.delete), color = Color(0xFFEF4444)) }
                    TextButton(onClick = { selected = null }) { Text(stringResource(R.string.close), color = currentTheme().bodyText) }
                }
            }
        )
    }

    confirmDelete?.let { card ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(stringResource(R.string.delete_this_card), color = currentTheme().headingText) },
            text = {
                Text(
                    tr(R.string.vu_card_removed, card.label.ifBlank { tr(R.string.vu_this_card) }, CardRules.masked(card.number)),
                    color = currentTheme().bodyText,
                    fontSize = 13.sp
                )
            },
            containerColor = currentTheme().opaqueCardFill(),
            confirmButton = {
                TextButton(onClick = {
                    onDelete(card.id)
                    items = items.filterNot { it.id == card.id }
                    confirmDelete = null
                }) { Text(stringResource(R.string.delete), color = Color(0xFFEF4444)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text(stringResource(R.string.cancel), color = currentTheme().bodyText) }
            }
        )
    }
}

@Composable
fun VaultCardEditorScreen(
    existing: VaultCard? = null,
    accent: Color = currentTheme().accent,
    onSave: (VaultCard) -> Unit = {},
    onDelete: (String) -> Unit = {},
    onBack: () -> Unit = {}
) {
    var label by remember { mutableStateOf(existing?.label ?: "") }
    var cardholderName by remember { mutableStateOf(existing?.cardholderName ?: "") }
    var number by remember { mutableStateOf(existing?.number ?: "") }
    var expiry by remember { mutableStateOf(existing?.expiry ?: "") }
    var cvv by remember { mutableStateOf(existing?.cvv ?: "") }
    var note by remember { mutableStateOf(existing?.note ?: "") }
    var localError by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(onClick = onBack) {
                Text(stringResource(R.string.back), color = currentTheme().accent, fontSize = 14.sp)
            }
            Text(
                text = if (existing == null || existing.id.isBlank()) tr(R.string.auto_new_card) else tr(R.string.auto_edit_card),
                color = currentTheme().headingText,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            TextButton(
                onClick = {
                    val cal = java.util.Calendar.getInstance()
                    val digits = CardRules.digitsOnly(number)
                    localError = when {
                        label.isBlank() -> tr(R.string.vu_give_the_card_a_label)
                        else -> CardRules.numberProblem(number)
                            ?: CardRules.expiryProblem(
                                expiry,
                                cal.get(java.util.Calendar.YEAR),
                                cal.get(java.util.Calendar.MONTH) + 1
                            )
                            ?: if (cvv.isNotBlank() && (cvv.length < 3 || cvv.length > 4)) {
                                tr(R.string.vu_cvv_is_3_or_4_digits)
                            } else null
                    }
                    if (localError == null) {
                        val base = existing
                        val toSave = if (base != null && base.id.isNotBlank()) {
                            base.copy(
                                label = label.trim(),
                                cardholderName = cardholderName.trim(),
                                number = digits,
                                expiry = expiry,
                                cvv = cvv,
                                note = note.trim(),
                                updatedAt = System.currentTimeMillis()
                            )
                        } else {
                            VaultCard(
                                label = label.trim(),
                                cardholderName = cardholderName.trim(),
                                number = digits,
                                expiry = expiry,
                                cvv = cvv,
                                note = note.trim()
                            )
                        }
                        onSave(toSave)
                    }
                }
            ) {
                Text(stringResource(R.string.save), color = currentTheme().accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        OutlinedTextField(
            value = label,
            onValueChange = { label = it },
            label = { Text(stringResource(R.string.label_e_g_bank_debit)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = vaultTextFieldColors()
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = cardholderName,
            onValueChange = { cardholderName = it },
            label = { Text(stringResource(R.string.name_on_card)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = vaultTextFieldColors()
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = number,
            onValueChange = { number = it.filter { ch -> ch.isDigit() || ch == ' ' }.take(23) },
            label = { Text(stringResource(R.string.card_number)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = vaultTextFieldColors()
        )

        if (number.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                tr(R.string.vu_detected, CardRules.brandOf(number).label),
                color = currentTheme().mutedText,
                fontSize = 11.sp
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = expiry,
                onValueChange = { expiry = CardRules.formatExpiryInput(it) },
                label = { Text(stringResource(R.string.expiry_mm_yy)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
                colors = vaultTextFieldColors()
            )
            Spacer(modifier = Modifier.width(12.dp))
            OutlinedTextField(
                value = cvv,
                onValueChange = { cvv = it.filter { ch -> ch.isDigit() }.take(4) },
                label = { Text(stringResource(R.string.cvv_optional)) },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.weight(1f),
                colors = vaultTextFieldColors()
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            label = { Text(stringResource(R.string.note_optional)) },
            modifier = Modifier
                .fillMaxWidth()
                .height(80.dp),
            colors = vaultTextFieldColors()
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            stringResource(R.string.stored_encrypted_in_your_vault_for_safekeeping_a),
            color = currentTheme().mutedText,
            fontSize = 11.sp
        )

        if (!localError.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(text = localError!!, color = Color(0xFFF87171), fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }

        if (existing != null && existing.id.isNotBlank()) {
            Spacer(modifier = Modifier.height(24.dp))
            Button(
                onClick = { confirmDelete = true },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = currentTheme().cardFill,
                    contentColor = Color(0xFFF87171)
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(stringResource(R.string.delete_card), fontWeight = FontWeight.Bold)
            }
        }
    }

    if (confirmDelete && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.delete_this_card), color = currentTheme().headingText) },
            text = {
                Text(
                    tr(R.string.vu_card_removed, existing.label.ifBlank { tr(R.string.vu_this_card) }, CardRules.masked(existing.number)),
                    color = currentTheme().bodyText,
                    fontSize = 13.sp
                )
            },
            containerColor = currentTheme().opaqueCardFill(),
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete(existing.id)
                }) { Text(stringResource(R.string.delete), color = Color(0xFFEF4444)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel), color = currentTheme().bodyText) }
            }
        )
    }
}

// ---------------------------------------------------------------------------
// Security Keys: a recovery record for a physical key (YubiKey, etc.). It never
// holds the key's non-exportable secrets — it holds what gets you back in if the
// key is lost: the accounts it protects and each service's backup codes. The
// recovery codes are a stored secret, reveal-gated behind re-auth like a password.
// ---------------------------------------------------------------------------

@Composable
fun VaultSecurityKeysScreen(
    keys: List<VaultSecurityKey>,
    accent: Color = currentTheme().accent,
    onBack: () -> Unit,
    onAddKey: () -> Unit,
    onEditKey: (String) -> Unit,
    onDelete: (String) -> Unit,
    onRevealRequest: ((() -> Unit) -> Unit)? = null
) {
    var items by remember(keys) { mutableStateOf(keys) }
    var selected by remember { mutableStateOf<VaultSecurityKey?>(null) }
    var confirmDelete by remember { mutableStateOf<VaultSecurityKey?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Text(
            stringResource(R.string.back),
            color = currentTheme().accent,
            fontSize = 14.sp,
            modifier = Modifier.clickable { onBack() }
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            stringResource(R.string.security_keys),
            color = currentTheme().headingText,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            stringResource(R.string.a_recovery_record_for_your_physical_keys_yubikey),
            color = currentTheme().mutedText,
            fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(16.dp))

        Button(
            onClick = onAddKey,
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = currentTheme().accent,
                contentColor = currentTheme().buttonText
            ),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(stringResource(R.string.add_security_key), fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }

        Spacer(modifier = Modifier.height(16.dp))

        if (items.isEmpty()) {
            Text(
                stringResource(R.string.no_security_keys_yet_add_one_to_record_which_acc),
                color = currentTheme().mutedText,
                fontSize = 13.sp
            )
        }

        items.forEach { key ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(currentTheme().cardFill)
                    .clickable { selected = key }
                    .padding(14.dp)
            ) {
                FitText(
                    key.label.ifBlank { tr(R.string.vu_security_key) },
                    color = currentTheme().headingText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                if (key.serial.isNotBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(stringResource(R.string.fmt_serial_plain, key.serial), color = currentTheme().mutedText, fontSize = 11.sp)
                }
                val accountLines = key.accounts.lines().filter { it.isNotBlank() }
                if (accountLines.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        if (accountLines.size == 1) accountLines.first()
                        else "${accountLines.size} accounts",
                        color = currentTheme().bodyText,
                        fontSize = 13.sp
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }

    selected?.let { key ->
        var revealed by remember(key.id) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { selected = null; revealed = false },
            title = { Text(key.label.ifBlank { tr(R.string.vu_security_key) }, color = currentTheme().headingText) },
            text = {
                Column {
                    if (key.serial.isNotBlank()) {
                        Text(stringResource(R.string.fmt_serial_label, key.serial), color = currentTheme().bodyText, fontSize = 13.sp)
                    }
                    if (key.accounts.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(stringResource(R.string.accounts_it_protects), color = currentTheme().mutedText, fontSize = 12.sp)
                        Text(key.accounts, color = currentTheme().bodyText, fontSize = 13.sp)
                    }
                    if (key.note.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(stringResource(R.string.fmt_note_label, key.note), color = currentTheme().bodyText, fontSize = 13.sp)
                    }
                    if (key.recoveryCodes.isNotBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        if (revealed) {
                            Text(stringResource(R.string.recovery_backup_codes), color = currentTheme().mutedText, fontSize = 12.sp)
                            Text(key.recoveryCodes, color = currentTheme().bodyText, fontSize = 13.sp)
                        } else {
                            TextButton(onClick = {
                                // Backup codes are a stored secret: fresh re-auth
                                // first, exactly like a saved password.
                                if (onRevealRequest != null) {
                                    onRevealRequest { revealed = true }
                                } else {
                                    revealed = true
                                }
                            }) {
                                Text(stringResource(R.string.show_recovery_codes), color = currentTheme().accent, fontSize = 13.sp)
                            }
                        }
                    }
                }
            },
            containerColor = currentTheme().opaqueCardFill(),
            confirmButton = {
                TextButton(onClick = {
                    selected = null
                    revealed = false
                    onEditKey(key.id)
                }) { Text(stringResource(R.string.edit), color = currentTheme().accent) }
            },
            dismissButton = {
                FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        confirmDelete = key
                        selected = null
                        revealed = false
                    }) { Text(stringResource(R.string.delete), color = Color(0xFFEF4444)) }
                    TextButton(onClick = { selected = null; revealed = false }) {
                        Text(stringResource(R.string.close), color = currentTheme().bodyText)
                    }
                }
            }
        )
    }

    confirmDelete?.let { key ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(stringResource(R.string.delete_this_security_key_record), color = currentTheme().headingText) },
            text = {
                Text(
                    tr(R.string.vu_record_removed, key.label.ifBlank { tr(R.string.vu_this_record) }),
                    color = currentTheme().bodyText,
                    fontSize = 13.sp
                )
            },
            containerColor = currentTheme().opaqueCardFill(),
            confirmButton = {
                TextButton(onClick = {
                    onDelete(key.id)
                    items = items.filterNot { it.id == key.id }
                    confirmDelete = null
                }) { Text(stringResource(R.string.delete), color = Color(0xFFEF4444)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text(stringResource(R.string.cancel), color = currentTheme().bodyText) }
            }
        )
    }
}

@Composable
fun VaultSecurityKeyEditorScreen(
    existing: VaultSecurityKey? = null,
    accent: Color = currentTheme().accent,
    onSave: (VaultSecurityKey) -> Unit = {},
    onDelete: (String) -> Unit = {},
    onBack: () -> Unit = {}
) {
    var label by remember { mutableStateOf(existing?.label ?: "") }
    var serial by remember { mutableStateOf(existing?.serial ?: "") }
    var accounts by remember { mutableStateOf(existing?.accounts ?: "") }
    var recoveryCodes by remember { mutableStateOf(existing?.recoveryCodes ?: "") }
    var note by remember { mutableStateOf(existing?.note ?: "") }
    var localError by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(onClick = onBack) {
                Text(stringResource(R.string.back), color = currentTheme().accent, fontSize = 14.sp)
            }
            Text(
                text = if (existing == null || existing.id.isBlank()) tr(R.string.auto_new_security_key) else tr(R.string.auto_edit_security_key),
                color = currentTheme().headingText,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            TextButton(
                onClick = {
                    localError = if (label.isBlank()) tr(R.string.vu_give_the_key_a_label) else null
                    if (localError == null) {
                        val base = existing
                        val toSave = if (base != null && base.id.isNotBlank()) {
                            base.copy(
                                label = label.trim(),
                                serial = serial.trim(),
                                accounts = accounts.trim(),
                                recoveryCodes = recoveryCodes.trim(),
                                note = note.trim(),
                                updatedAt = System.currentTimeMillis()
                            )
                        } else {
                            VaultSecurityKey(
                                label = label.trim(),
                                serial = serial.trim(),
                                accounts = accounts.trim(),
                                recoveryCodes = recoveryCodes.trim(),
                                note = note.trim()
                            )
                        }
                        onSave(toSave)
                    }
                }
            ) {
                Text(stringResource(R.string.save), color = currentTheme().accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        OutlinedTextField(
            value = label,
            onValueChange = { label = it },
            label = { Text(stringResource(R.string.label_e_g_yubikey_5c_nfc_blue)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = vaultTextFieldColors()
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = serial,
            onValueChange = { serial = it },
            label = { Text(stringResource(R.string.serial_optional)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = vaultTextFieldColors()
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = accounts,
            onValueChange = { accounts = it },
            label = { Text(stringResource(R.string.accounts_this_key_protects_one_per_line)) },
            modifier = Modifier
                .fillMaxWidth()
                .height(100.dp),
            colors = vaultTextFieldColors()
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = recoveryCodes,
            onValueChange = { recoveryCodes = it },
            label = { Text(stringResource(R.string.recovery_backup_codes_2)) },
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp),
            colors = vaultTextFieldColors()
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            stringResource(R.string.paste_the_one_time_backup_codes_each_service_gav),
            color = currentTheme().mutedText,
            fontSize = 11.sp
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            label = { Text(stringResource(R.string.note_optional)) },
            modifier = Modifier
                .fillMaxWidth()
                .height(80.dp),
            colors = vaultTextFieldColors()
        )

        if (!localError.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(text = localError!!, color = Color(0xFFF87171), fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }

        if (existing != null && existing.id.isNotBlank()) {
            Spacer(modifier = Modifier.height(24.dp))
            Button(
                onClick = { confirmDelete = true },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = currentTheme().cardFill,
                    contentColor = Color(0xFFF87171)
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(stringResource(R.string.delete_security_key), fontWeight = FontWeight.Bold)
            }
        }
    }

    if (confirmDelete && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.delete_this_security_key_record), color = currentTheme().headingText) },
            text = {
                Text(
                    tr(R.string.vu_record_removed, existing.label.ifBlank { tr(R.string.vu_this_record) }),
                    color = currentTheme().bodyText,
                    fontSize = 13.sp
                )
            },
            containerColor = currentTheme().opaqueCardFill(),
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete(existing.id)
                }) { Text(stringResource(R.string.delete), color = Color(0xFFEF4444)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel), color = currentTheme().bodyText) }
            }
        )
    }
}

// ---------------------------------------------------------------------------
// Recovery phrase enrollment: generate (recommended) or choose your own words.
// ---------------------------------------------------------------------------

/**
 * Entry point for recovery enrollment. Two paths: "Generate for me" reuses
 * [VaultRecoverySetupScreen] unchanged; "Choose my own words" shows the
 * one-time warning (the founder's wording) and then opens
 * [VaultRecoveryChooseScreen]. The chosen path reports its phrase kind so
 * enrollment can record it in the vault metadata. Both paths then pass
 * through [VaultRecoveryExtraWordStep], where the optional 25th word is
 * set (or skipped) before enrollment fires.
 */
@Composable
fun VaultRecoverySetupRoot(
    accent: Color = currentTheme().accent,
    onConfirmComplete: (List<String>, String, String?) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var path by remember { mutableStateOf(0) } // 0 = choose a path, 1 = generate, 2 = choose own
    var showWarning by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Pair<List<String>, String>?>(null) }

    when {
        pending != null -> {
            val (phrase, kind) = pending!!
            VaultRecoveryExtraWordStep(
                accent = accent,
                onDone = { extra -> onConfirmComplete(phrase, kind, extra) },
                onBack = { pending = null }
            )
        }
        path == 1 -> {
            val phrase = remember { SovereignVault.generateRecoveryPhrase(context) }
            VaultRecoverySetupScreen(
                phrase = phrase,
                accent = accent,
                onConfirmComplete = { pending = phrase to RecoveryPhraseRules.KIND_BIP39 },
                onBack = { path = 0 }
            )
        }
        path == 2 -> {
            VaultRecoveryChooseScreen(
                wordList = remember { SovereignVault.recoveryWordList(context) },
                accent = accent,
                onComplete = { phrase, kind -> pending = phrase to kind },
                onBack = { path = 0 }
            )
        }
        else -> {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(24.dp)
            ) {
                TextButton(onClick = onBack) {
                    Text(stringResource(R.string.back), color = Color(0xFFF97316), fontSize = 16.sp)
                }

                Text(
                    text = stringResource(R.string.recovery_phrase_2),
                    color = Color(0xFFF97316),
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = stringResource(R.string.a_recovery_phrase_is_the_only_way_back_into_your),
                    color = Color(0xFFBDBDBD),
                    fontSize = 14.sp
                )

                Spacer(modifier = Modifier.height(28.dp))

                Button(
                    onClick = { path = 1 },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accent,
                        contentColor = currentTheme().buttonText
                    )
                ) {
                    Text(stringResource(R.string.generate_for_me), fontSize = 16.sp)
                }
                Text(
                    text = stringResource(R.string.recommended_24_random_words_random_is_the_strong),
                    color = currentTheme().mutedText,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 6.dp)
                )

                Spacer(modifier = Modifier.height(20.dp))

                OutlinedButton(
                    onClick = { showWarning = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.choose_my_own_words), fontSize = 16.sp, color = accent)
                }
                Text(
                    text = stringResource(R.string.pick_from_the_word_list_or_type_your_own_24_word),
                    color = currentTheme().mutedText,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        }
    }

    if (showWarning) {
        AlertDialog(
            onDismissRequest = { showWarning = false },
            title = { Text(stringResource(R.string.choose_your_own_words), color = currentTheme().headingText) },
            text = {
                Text(
                    stringResource(R.string.words_you_pick_are_easier_to_guess_than_random_o),
                    color = currentTheme().bodyText
                )
            },
            containerColor = currentTheme().opaqueCardFill(),
            confirmButton = {
                TextButton(onClick = {
                    showWarning = false
                    path = 2
                }) { Text(stringResource(R.string.choose_my_words), color = accent) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showWarning = false
                    path = 1
                }) { Text(stringResource(R.string.generate_instead), color = currentTheme().bodyText) }
            }
        )
    }
}

@Composable
private fun RecoverySlotCell(
    index: Int,
    word: String,
    isActive: Boolean,
    accent: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(if (isActive) accent.copy(alpha = 0.18f) else Color.Transparent)
            .clickable { onClick() }
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "${index + 1}.",
            color = currentTheme().mutedText,
            fontSize = 13.sp,
            modifier = Modifier.width(26.dp)
        )
        Text(
            text = word.ifEmpty { "————" },
            color = if (word.isEmpty()) currentTheme().mutedText else Color.White,
            fontSize = 15.sp,
            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Optional last step of recovery enrollment: a 25th word — one extra
 * secret, typed password-style and confirmed, that recovery will require
 * alongside the 24 words. Skippable; skipping enrolls the phrase alone,
 * exactly as before this step existed. The word is never stored — it
 * only feeds the recovery key derivation at enrollment and recovery.
 */
@Composable
fun VaultRecoveryExtraWordStep(
    accent: Color = currentTheme().accent,
    onDone: (String?) -> Unit,
    onBack: () -> Unit
) {
    var word by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(24.dp)
            .verticalScroll(rememberScrollState())
    ) {
        TextButton(onClick = onBack) {
            Text(stringResource(R.string.back), color = Color(0xFFF97316), fontSize = 16.sp)
        }

        Text(
            text = stringResource(R.string.add_a_25th_word_optional),
            color = Color(0xFFF97316),
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = stringResource(R.string.one_extra_word_of_your_own_on_top_of_the_24_reco),
            color = Color(0xFFBDBDBD),
            fontSize = 14.sp
        )

        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = stringResource(R.string.recovery_will_need_this_word_as_well_as_your_phr),
            color = currentTheme().bodyText,
            fontSize = 14.sp
        )

        Spacer(modifier = Modifier.height(24.dp))

        OutlinedTextField(
            value = word,
            onValueChange = {
                word = it
                error = null
            },
            label = { Text(stringResource(R.string.s_25th_word)) },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            textStyle = androidx.compose.ui.text.TextStyle(color = Color.White),
            colors = vaultTextFieldColors()
        )

        Spacer(modifier = Modifier.height(8.dp))

        OutlinedTextField(
            value = confirm,
            onValueChange = {
                confirm = it
                error = null
            },
            label = { Text(stringResource(R.string.confirm_25th_word)) },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            textStyle = androidx.compose.ui.text.TextStyle(color = Color.White),
            colors = vaultTextFieldColors()
        )

        if (error != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(error!!, color = Color(0xFFF87171), fontSize = 14.sp)
        }

        Spacer(modifier = Modifier.height(24.dp))

        Button(
            onClick = {
                when {
                    !RecoveryPhraseRules.hasExtra(word) ->
                        error = tr(R.string.vu_type_the_word_first_or_skip)
                    word.trim() != confirm.trim() ->
                        error = tr(R.string.vu_the_two_don_t_match_type)
                    else -> onDone(word)
                }
            },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = accent,
                contentColor = currentTheme().buttonText
            )
        ) {
            Text(stringResource(R.string.set_25th_word), fontSize = 16.sp)
        }

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedButton(
            onClick = { onDone(null) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(R.string.skip_no_extra_word), fontSize = 16.sp, color = accent)
        }
    }
}

/**
 * Choose-your-own-words enrollment. Two input modes over the same 24 slots:
 *
 *  - Pick from list (primary): tap a word from the app's wordlist. The last
 *    slot only offers the words that complete the phrase's checksum, so a
 *    picked phrase is always a valid list phrase.
 *  - Type instead (secondary): type each word freely — wordlist suggestions
 *    appear while typing, but ANY word can be set. Typed phrases accept any
 *    24 words (the founder's explicit call); their recovery key is derived
 *    from the phrase material itself (see RecoveryPhraseRules).
 *
 * Either way, the phrase must be re-entered in full, in order, before it
 * enrolls — the same confirmation discipline as the generated path.
 */
@Composable
fun VaultRecoveryChooseScreen(
    wordList: List<String>,
    accent: Color = currentTheme().accent,
    onComplete: (List<String>, String) -> Unit,
    onBack: () -> Unit
) {
    var phase by remember { mutableStateOf(1) } // 1 = enter, 2 = re-enter to confirm
    val slots = remember { mutableStateListOf<String>().apply { repeat(24) { add("") } } }
    val verifySlots = remember { mutableStateListOf<String>().apply { repeat(24) { add("") } } }
    var active by remember { mutableStateOf(0) }
    var typeMode by remember { mutableStateOf(false) }
    var chosenKind by remember { mutableStateOf(RecoveryPhraseRules.KIND_BIP39) }
    var query by remember { mutableStateOf("") }
    var typed by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    val current = if (phase == 1) slots else verifySlots

    fun selectSlot(i: Int) {
        active = i
        query = ""
        typed = current[i]
        error = null
    }

    fun commit(word: String) {
        val w = word.trim().lowercase()
        if (w.isEmpty()) return
        current[active] = w
        error = null
        val next = (active + 1 until 24).firstOrNull { current[it].isEmpty() }
            ?: (0 until 24).firstOrNull { current[it].isEmpty() }
            ?: minOf(active + 1, 23)
        selectSlot(next)
    }

    val first23 = (0 until 23).map { current[it] }
    val finalOptions = remember(first23, typeMode) {
        if (!typeMode && first23.all { it.isNotEmpty() }) {
            RecoveryPhraseRules.validFinalWords(wordList, first23)
        } else {
            emptyList()
        }
    }
    val baseCandidates = if (active == 23 && finalOptions.isNotEmpty()) finalOptions else wordList
    val shownWords: List<String> = if (typeMode) {
        val t = typed.trim().lowercase()
        if (t.isEmpty()) emptyList() else wordList.filter { it.startsWith(t) }.take(10)
    } else {
        val q = query.trim().lowercase()
        if (q.isEmpty()) baseCandidates else baseCandidates.filter { it.startsWith(q) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack) {
                Text(stringResource(R.string.back), color = accent, fontSize = 14.sp)
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (phase == 1) tr(R.string.auto_choose_your_words) else tr(R.string.auto_confirm_your_words),
                color = currentTheme().headingText,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Text(
            text = if (phase == 1) {
                tr(R.string.vu_fill_all_24_slots_in_order)
            } else {
                tr(R.string.vu_enter_the_same_24_words_again)
            },
            color = currentTheme().mutedText,
            fontSize = 13.sp
        )

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { typeMode = false; query = "" },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (!typeMode) accent else currentTheme().opaqueCardFill(),
                    contentColor = if (!typeMode) currentTheme().buttonText else currentTheme().bodyText
                )
            ) {
                Text(stringResource(R.string.pick_from_list), fontSize = 14.sp)
            }
            Button(
                onClick = { typeMode = true; typed = current[active] },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (typeMode) accent else currentTheme().opaqueCardFill(),
                    contentColor = if (typeMode) currentTheme().buttonText else currentTheme().bodyText
                )
            ) {
                Text(stringResource(R.string.type_instead), fontSize = 14.sp)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        LazyColumn(modifier = Modifier.weight(1f)) {
            item {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        for (i in 0 until 12) {
                            RecoverySlotCell(
                                index = i,
                                word = current[i],
                                isActive = active == i,
                                accent = accent,
                                onClick = { selectSlot(i) }
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        for (i in 12 until 24) {
                            RecoverySlotCell(
                                index = i,
                                word = current[i],
                                isActive = active == i,
                                accent = accent,
                                onClick = { selectSlot(i) }
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }

            item {
                if (typeMode) {
                    OutlinedTextField(
                        value = typed,
                        onValueChange = { typed = it },
                        label = { Text(stringResource(R.string.fmt_word_n, active + 1)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = androidx.compose.ui.text.TextStyle(color = Color.White),
                        colors = vaultTextFieldColors()
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Button(
                        onClick = { commit(typed) },
                        enabled = typed.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = accent,
                            contentColor = currentTheme().buttonText
                        )
                    ) {
                        Text(stringResource(R.string.fmt_set_word_n, active + 1), fontSize = 14.sp)
                    }
                    Text(
                        text = stringResource(R.string.word_list_suggestions_appear_below_as_you_type_t),
                        color = currentTheme().mutedText,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                } else {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text(stringResource(R.string.fmt_search_words_slot, active + 1)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = androidx.compose.ui.text.TextStyle(color = Color.White),
                        colors = vaultTextFieldColors()
                    )
                    Text(
                        text = if (active == 23 && finalOptions.isNotEmpty()) {
                            tr(R.string.vu_the_last_word_completes_the_phrase)
                        } else if (active == 23) {
                            tr(R.string.vu_fill_the_other_words_first_the)
                        } else {
                            tr(R.string.vu_tap_a_word_below_to_put, active + 1)
                        },
                        color = currentTheme().mutedText,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            items(shownWords, key = { it }) { word ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { commit(word) }
                        .padding(horizontal = 4.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(word, color = Color.White, fontSize = 16.sp)
                }
            }
        }

        if (error != null) {
            Text(error!!, color = Color(0xFFF87171), fontSize = 14.sp)
            Spacer(modifier = Modifier.height(8.dp))
        }

        Button(
            onClick = {
                if (phase == 1) {
                    val phrase = slots.toList()
                    val problem = if (typeMode) {
                        RecoveryPhraseRules.typedPhraseProblem(phrase)
                    } else {
                        RecoveryPhraseRules.listPhraseProblem(wordList, phrase)
                    }
                    if (problem != null) {
                        error = problem
                    } else {
                        chosenKind = if (typeMode) {
                            RecoveryPhraseRules.KIND_TYPED
                        } else {
                            RecoveryPhraseRules.KIND_BIP39
                        }
                        phase = 2
                        active = 0
                        query = ""
                        typed = ""
                        error = null
                    }
                } else {
                    val first = RecoveryPhraseRules.normalize(slots.toList())
                    val second = RecoveryPhraseRules.normalize(verifySlots.toList())
                    when {
                        second.size != 24 -> error = tr(R.string.auto_enter_all_24_words)
                        first == second -> onComplete(first, chosenKind)
                        else -> error = tr(R.string.vu_those_don_t_match_the_words)
                    }
                }
            },
            enabled = current.all { it.isNotEmpty() },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = accent,
                contentColor = currentTheme().buttonText
            )
        ) {
            Text(if (phase == 1) tr(R.string.cg_continue) else tr(R.string.auto_confirm_phrase), fontSize = 16.sp)
        }

        if (phase == 2) {
            TextButton(
                onClick = {
                    phase = 1
                    active = 0
                    query = ""
                    typed = slots[0]
                    error = null
                },
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) {
                Text(stringResource(R.string.back_to_my_words), color = accent, fontSize = 14.sp)
            }
        }
    }
}
