package com.nuvio.app.features.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.auth.InviteCodeItem
import com.nuvio.app.core.auth.InviteRepository
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioStatusModal
import com.nuvio.app.core.ui.NuvioSurfaceCard
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.rememberPlatformTextSharer
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_cancel
import nuvio.composeapp.generated.resources.auth_account_deletion_failed
import nuvio.composeapp.generated.resources.compose_settings_page_account
import nuvio.composeapp.generated.resources.settings_account_delete_account
import nuvio.composeapp.generated.resources.settings_account_delete_account_description
import nuvio.composeapp.generated.resources.settings_account_delete_confirm_message
import nuvio.composeapp.generated.resources.settings_account_delete_confirm_title
import nuvio.composeapp.generated.resources.settings_account_email
import nuvio.composeapp.generated.resources.settings_account_not_signed_in
import nuvio.composeapp.generated.resources.settings_account_sign_out
import nuvio.composeapp.generated.resources.settings_account_sign_out_confirm_message
import nuvio.composeapp.generated.resources.settings_account_sign_out_confirm_title
import nuvio.composeapp.generated.resources.settings_account_status
import nuvio.composeapp.generated.resources.settings_account_status_anonymous
import nuvio.composeapp.generated.resources.settings_account_status_signed_in
import org.jetbrains.compose.resources.stringResource

internal fun LazyListScope.accountSettingsContent(
    isTablet: Boolean,
) {
    item {
        AccountSettingsBody(isTablet = isTablet)
    }
}

@Composable
private fun AccountSettingsBody(
    isTablet: Boolean,
) {
    val authState by AuthRepository.state.collectAsStateWithLifecycle()
    val isAdmin by InviteRepository.isAdmin.collectAsStateWithLifecycle()
    val invites by InviteRepository.invites.collectAsStateWithLifecycle()
    val invitesLoading by InviteRepository.isLoading.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val shareText = rememberPlatformTextSharer()
    val scope = rememberCoroutineScope()
    val tokens = MaterialTheme.nuvio

    var showSignOutConfirm by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var isDeletingAccount by remember { mutableStateOf(false) }
    var deleteErrorMessage by remember { mutableStateOf<String?>(null) }

    var showChangePasswordDialog by remember { mutableStateOf(false) }
    var newPassword by remember { mutableStateOf("") }
    var confirmNewPassword by remember { mutableStateOf("") }
    var newPasswordVisible by remember { mutableStateOf(false) }
    var confirmNewPasswordVisible by remember { mutableStateOf(false) }
    var changePasswordError by remember { mutableStateOf<String?>(null) }
    var isChangingPassword by remember { mutableStateOf(false) }

    var showGenerateInviteDialog by remember { mutableStateOf(false) }
    var inviteNote by remember { mutableStateOf("") }
    var inviteMaxUses by remember { mutableStateOf("1") }
    var inviteError by remember { mutableStateOf<String?>(null) }
    var newlyCreatedInvite by remember { mutableStateOf<InviteCodeItem?>(null) }
    val revealedInviteIds = remember { mutableStateMapOf<String, Boolean>() }

    val deleteAccountFallbackMessage = stringResource(Res.string.auth_account_deletion_failed)
    val canDeleteAccount = AppFeaturePolicy.accountDeletionEnabled && authState is AuthState.Authenticated
    val isFullAccount = (authState as? AuthState.Authenticated)?.isAnonymous == false

    LaunchedEffect(authState) {
        if ((authState as? AuthState.Authenticated)?.isAnonymous == false) {
            val admin = InviteRepository.refreshAdminStatus()
            if (admin) {
                InviteRepository.loadInvites().onFailure { e ->
                    inviteError = e.message
                }
            }
        }
    }

    LaunchedEffect(isFullAccount, isAdmin) {
        if (isFullAccount && isAdmin && invites.isEmpty()) {
            InviteRepository.loadInvites().onFailure { e ->
                inviteError = e.message
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // Account Overview Section
        NuvioSurfaceCard {
            AccountSectionHeader(
                icon = Icons.Rounded.Person,
                title = stringResource(Res.string.compose_settings_page_account),
                subtitle = "Manage your sign-in details and session.",
            )
            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(color = tokens.colors.borderSubtle)
            Spacer(modifier = Modifier.height(14.dp))

            when (val state = authState) {
                is AuthState.Authenticated -> {
                    val statusLabel = if (state.isAnonymous) {
                        stringResource(Res.string.settings_account_status_anonymous)
                    } else {
                        stringResource(Res.string.settings_account_status_signed_in)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(Res.string.settings_account_status),
                            style = MaterialTheme.typography.bodyLarge,
                            color = tokens.colors.textSecondary,
                        )
                        StatusChip(
                            text = statusLabel,
                            containerColor = if (state.isAnonymous) {
                                tokens.colors.warning.copy(alpha = 0.16f)
                            } else {
                                tokens.colors.success.copy(alpha = 0.16f)
                            },
                            contentColor = if (state.isAnonymous) {
                                tokens.colors.warning
                            } else {
                                tokens.colors.success
                            },
                        )
                    }
                    state.email?.takeUnless { state.isAnonymous }?.let { email ->
                        Spacer(modifier = Modifier.height(10.dp))
                        AccountInfoRow(
                            label = stringResource(Res.string.settings_account_email),
                            value = email,
                        )
                    }
                }
                else -> {
                    Text(
                        text = stringResource(Res.string.settings_account_not_signed_in),
                        style = MaterialTheme.typography.bodyLarge,
                        color = tokens.colors.textMuted,
                    )
                }
            }
        }

        // Security / Password Section
        if (isFullAccount) {
            NuvioSurfaceCard {
                AccountSectionHeader(
                    icon = Icons.Rounded.Lock,
                    title = "Security",
                    subtitle = "Update your account password anytime.",
                )
                Spacer(modifier = Modifier.height(14.dp))
                OutlinedButton(
                    onClick = {
                        newPassword = ""
                        confirmNewPassword = ""
                        newPasswordVisible = false
                        confirmNewPasswordVisible = false
                        changePasswordError = null
                        showChangePasswordDialog = true
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = tokens.shapes.button,
                    border = BorderStroke(1.dp, tokens.colors.borderDefault),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Change Password")
                }
            }
        }

        // Sign Out (subtle red, placed before Invite Codes)
        OutlinedButton(
            onClick = { showSignOutConfirm = true },
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            shape = tokens.shapes.button,
            border = BorderStroke(1.dp, tokens.colors.danger.copy(alpha = 0.28f)),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = tokens.colors.danger.copy(alpha = 0.08f),
                contentColor = tokens.colors.danger,
            ),
        ) {
            Text(
                text = stringResource(Res.string.settings_account_sign_out),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
            )
        }

        // Dedicated Invite Codes Section (Admin)
        if (isFullAccount && isAdmin) {
            InviteCodesSection(
                invites = invites,
                isLoading = invitesLoading,
                errorMessage = inviteError,
                revealedIds = revealedInviteIds,
                onToggleReveal = { id ->
                    revealedInviteIds[id] = !(revealedInviteIds[id] ?: false)
                },
                onRefresh = {
                    inviteError = null
                    scope.launch {
                        InviteRepository.loadInvites().onFailure { e ->
                            inviteError = e.message ?: "Failed to load invite codes"
                        }
                    }
                },
                onGenerateClick = {
                    inviteError = null
                    inviteNote = ""
                    inviteMaxUses = "1"
                    newlyCreatedInvite = null
                    showGenerateInviteDialog = true
                },
                onCopyCode = { code ->
                    clipboard.setText(AnnotatedString(code))
                    NuvioToastController.show("Invite code copied")
                },
                onShareCode = { code ->
                    shareText(
                        InviteRepository.buildInviteShareMessage(code),
                        "Nuvio Invite Code",
                    )
                },
                onRevokeCode = { id ->
                    inviteError = null
                    scope.launch {
                        InviteRepository.revokeInvite(id).onSuccess {
                            NuvioToastController.show("Invite code revoked")
                        }.onFailure { e ->
                            inviteError = e.message ?: "Failed to revoke invite code"
                        }
                    }
                },
            )
        }

        if (canDeleteAccount) {
            DeleteAccountCard(
                errorMessage = deleteErrorMessage,
                onDeleteClick = {
                    deleteErrorMessage = null
                    showDeleteConfirm = true
                },
            )
        }
    }

    // Change Password Dialog with visibility toggles and live match indicator
    if (showChangePasswordDialog) {
        val passwordsEntered = newPassword.isNotEmpty() || confirmNewPassword.isNotEmpty()
        val passwordsMatch = newPassword.isNotEmpty() && newPassword == confirmNewPassword
        val showMatchFeedback = confirmNewPassword.isNotEmpty()

        AlertDialog(
            onDismissRequest = { if (!isChangingPassword) showChangePasswordDialog = false },
            title = { Text("Change Password") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = newPassword,
                        onValueChange = {
                            newPassword = it
                            changePasswordError = null
                        },
                        singleLine = true,
                        label = { Text("New password (8+ chars)") },
                        visualTransformation = if (newPasswordVisible) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            IconButton(onClick = { newPasswordVisible = !newPasswordVisible }) {
                                Icon(
                                    imageVector = if (newPasswordVisible) {
                                        Icons.Rounded.VisibilityOff
                                    } else {
                                        Icons.Rounded.Visibility
                                    },
                                    contentDescription = if (newPasswordVisible) "Hide password" else "Show password",
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = confirmNewPassword,
                        onValueChange = {
                            confirmNewPassword = it
                            changePasswordError = null
                        },
                        singleLine = true,
                        label = { Text("Confirm new password") },
                        isError = showMatchFeedback && !passwordsMatch,
                        visualTransformation = if (confirmNewPasswordVisible) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            IconButton(onClick = { confirmNewPasswordVisible = !confirmNewPasswordVisible }) {
                                Icon(
                                    imageVector = if (confirmNewPasswordVisible) {
                                        Icons.Rounded.VisibilityOff
                                    } else {
                                        Icons.Rounded.Visibility
                                    },
                                    contentDescription = if (confirmNewPasswordVisible) "Hide password" else "Show password",
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (showMatchFeedback) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = if (passwordsMatch) {
                                    Icons.Rounded.CheckCircle
                                } else {
                                    Icons.Rounded.ErrorOutline
                                },
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = if (passwordsMatch) tokens.colors.success else tokens.colors.danger,
                            )
                            Text(
                                text = if (passwordsMatch) "Passwords match" else "Passwords do not match",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (passwordsMatch) tokens.colors.success else tokens.colors.danger,
                            )
                        }
                    } else if (passwordsEntered && newPassword.length < 8) {
                        Text(
                            text = "Use at least 8 characters.",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.colors.textMuted,
                        )
                    }
                    changePasswordError?.let { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !isChangingPassword && newPassword.length >= 8 && passwordsMatch,
                    onClick = {
                        if (newPassword.length < 8) {
                            changePasswordError = "Password must be at least 8 characters."
                            return@TextButton
                        }
                        if (newPassword != confirmNewPassword) {
                            changePasswordError = "Passwords do not match."
                            return@TextButton
                        }
                        isChangingPassword = true
                        scope.launch {
                            val result = AuthRepository.changePassword(newPassword)
                            isChangingPassword = false
                            if (result.isSuccess) {
                                showChangePasswordDialog = false
                                NuvioToastController.show("Password updated")
                            } else {
                                changePasswordError = result.exceptionOrNull()?.message ?: "Failed to update password."
                            }
                        }
                    },
                ) {
                    Text(if (isChangingPassword) "Saving..." else "Update")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isChangingPassword,
                    onClick = { showChangePasswordDialog = false },
                ) {
                    Text(stringResource(Res.string.action_cancel))
                }
            },
        )
    }

    // Generate Invite Code Dialog (shows ONLY the newly generated code once created)
    if (showGenerateInviteDialog) {
        val created = newlyCreatedInvite
        AlertDialog(
            onDismissRequest = { if (!invitesLoading) showGenerateInviteDialog = false },
            title = {
                Text(if (created == null) "Generate Invite Code" else "New Invite Code Ready")
            },
            text = {
                if (created == null) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Create a new invite code valid for 7 days.",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.colors.textMuted,
                        )
                        OutlinedTextField(
                            value = inviteNote,
                            onValueChange = { inviteNote = it },
                            singleLine = true,
                            label = { Text("Note (e.g. Friend's name)") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = inviteMaxUses,
                            onValueChange = { inviteMaxUses = it.filter { ch -> ch.isDigit() }.take(3) },
                            singleLine = true,
                            label = { Text("Max uses") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        inviteError?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                } else {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "Share this code with the person you're inviting. It has also been copied to your clipboard.",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.colors.textSecondary,
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(tokens.colors.surfaceElevated)
                                .border(1.dp, tokens.colors.accent.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                                .padding(horizontal = 16.dp, vertical = 18.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = created.code,
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = tokens.colors.textPrimary,
                                textAlign = TextAlign.Center,
                            )
                        }
                        if (!created.note.isNullOrBlank()) {
                            Text(
                                text = "Note: ${created.note} • Max uses: ${created.maxUses}",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.colors.textMuted,
                            )
                        } else {
                            Text(
                                text = "Max uses: ${created.maxUses} • Expires in 7 days",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.colors.textMuted,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(created.code))
                                    NuvioToastController.show("Invite code copied")
                                },
                                modifier = Modifier.weight(1f),
                                shape = tokens.shapes.button,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Copy")
                            }
                            Button(
                                onClick = {
                                    shareText(
                                        InviteRepository.buildInviteShareMessage(created.code),
                                        "Nuvio Invite Code",
                                    )
                                },
                                modifier = Modifier.weight(1f),
                                shape = tokens.shapes.button,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Share,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Share")
                            }
                        }
                    }
                }
            },
            confirmButton = {
                if (created == null) {
                    TextButton(
                        enabled = !invitesLoading,
                        onClick = {
                            inviteError = null
                            val uses = inviteMaxUses.toIntOrNull() ?: 1
                            scope.launch {
                                val res = InviteRepository.createInvite(
                                    note = inviteNote,
                                    maxUses = uses,
                                    expiresInDays = 7,
                                )
                                res.onSuccess { newInvite ->
                                    inviteNote = ""
                                    newlyCreatedInvite = newInvite
                                    clipboard.setText(AnnotatedString(newInvite.code))
                                    NuvioToastController.show("Invite code created & copied")
                                }.onFailure { e ->
                                    inviteError = e.message ?: "Failed to create invite"
                                }
                            }
                        },
                    ) {
                        Text(if (invitesLoading) "Generating..." else "Generate")
                    }
                } else {
                    TextButton(onClick = { showGenerateInviteDialog = false }) {
                        Text("Done")
                    }
                }
            },
            dismissButton = {
                if (created == null) {
                    TextButton(
                        enabled = !invitesLoading,
                        onClick = { showGenerateInviteDialog = false },
                    ) {
                        Text(stringResource(Res.string.action_cancel))
                    }
                }
            },
        )
    }

    NuvioStatusModal(
        title = stringResource(Res.string.settings_account_sign_out_confirm_title),
        message = stringResource(Res.string.settings_account_sign_out_confirm_message),
        isVisible = showSignOutConfirm,
        confirmText = stringResource(Res.string.settings_account_sign_out),
        dismissText = stringResource(Res.string.action_cancel),
        onConfirm = {
            showSignOutConfirm = false
            scope.launch { AuthRepository.signOut() }
        },
        onDismiss = { showSignOutConfirm = false },
    )

    NuvioStatusModal(
        title = stringResource(Res.string.settings_account_delete_confirm_title),
        message = stringResource(Res.string.settings_account_delete_confirm_message),
        isVisible = showDeleteConfirm,
        isBusy = isDeletingAccount,
        destructive = true,
        confirmText = stringResource(Res.string.settings_account_delete_account),
        dismissText = stringResource(Res.string.action_cancel),
        onConfirm = {
            if (isDeletingAccount) return@NuvioStatusModal
            isDeletingAccount = true
            scope.launch {
                val result = AuthRepository.deleteAccount()
                isDeletingAccount = false
                showDeleteConfirm = false
                deleteErrorMessage = if (result.isSuccess) {
                    null
                } else {
                    AuthRepository.error.value
                        ?: result.exceptionOrNull()?.message
                        ?: deleteAccountFallbackMessage
                }
            }
        },
        onDismiss = {
            if (!isDeletingAccount) {
                showDeleteConfirm = false
            }
        },
    )
}

@Composable
private fun InviteCodesSection(
    invites: List<InviteCodeItem>,
    isLoading: Boolean,
    errorMessage: String?,
    revealedIds: Map<String, Boolean>,
    onToggleReveal: (String) -> Unit,
    onRefresh: () -> Unit,
    onGenerateClick: () -> Unit,
    onCopyCode: (String) -> Unit,
    onShareCode: (String) -> Unit,
    onRevokeCode: (String) -> Unit,
) {
    val tokens = MaterialTheme.nuvio

    NuvioSurfaceCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(tokens.colors.accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.VpnKey,
                    contentDescription = null,
                    tint = tokens.colors.accent,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Invite Codes",
                        style = MaterialTheme.typography.titleMedium,
                        color = tokens.colors.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (invites.isNotEmpty()) {
                        StatusChip(
                            text = "${invites.size}",
                            containerColor = tokens.colors.surfaceElevated,
                            contentColor = tokens.colors.textSecondary,
                        )
                    }
                }
                Text(
                    text = "Codes are hidden by default. Tap the eye icon to reveal.",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.colors.textMuted,
                )
            }
            IconButton(
                enabled = !isLoading,
                onClick = onRefresh,
            ) {
                if (isLoading) {
                    NuvioLoadingIndicator(size = 18.dp)
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Refresh invite codes",
                        tint = tokens.colors.textSecondary,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        OutlinedButton(
            onClick = onGenerateClick,
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            shape = tokens.shapes.button,
            border = BorderStroke(1.dp, tokens.colors.borderDefault),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = tokens.colors.surfaceElevated,
                contentColor = tokens.colors.textPrimary,
            ),
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Generate Invite Code",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
            )
        }

        errorMessage?.let { err ->
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = err,
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.danger,
            )
        }

        Spacer(modifier = Modifier.height(14.dp))
        HorizontalDivider(color = tokens.colors.borderSubtle)
        Spacer(modifier = Modifier.height(14.dp))

        if (invites.isEmpty()) {
            Text(
                text = if (isLoading) "Loading invite codes..." else "No invite codes yet. Generate one to invite someone.",
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.textMuted,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                invites.forEach { item ->
                    InviteCodeRowCard(
                        item = item,
                        revealed = revealedIds[item.id] == true,
                        onToggleReveal = { onToggleReveal(item.id) },
                        onCopy = { onCopyCode(item.code) },
                        onShare = { onShareCode(item.code) },
                        onRevoke = { onRevokeCode(item.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun InviteCodeRowCard(
    item: InviteCodeItem,
    revealed: Boolean,
    onToggleReveal: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onRevoke: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val isActive = !item.revoked && item.usesCount < item.maxUses
    val maskedCode = remember(item.code) {
        "•".repeat(item.code.length.coerceIn(8, 14))
    }
    val statusText = when {
        item.revoked -> "Revoked"
        item.usesCount >= item.maxUses -> "Used"
        else -> "Active"
    }
    val statusColor = when {
        item.revoked -> tokens.colors.danger
        item.usesCount >= item.maxUses -> tokens.colors.textMuted
        else -> tokens.colors.success
    }
    val details = buildList {
        item.note?.takeIf { it.isNotBlank() }?.let { add(it) }
        add("${item.usesCount}/${item.maxUses} used")
        item.usedBy?.takeIf { it.isNotBlank() }?.let { add("by $it") }
    }.joinToString(" • ")

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(tokens.colors.surfaceElevated)
            .border(1.dp, tokens.colors.borderSubtle, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = if (revealed) item.code else maskedCode,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                ),
                color = if (isActive) tokens.colors.textPrimary else tokens.colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.width(8.dp))
            StatusChip(
                text = statusText,
                containerColor = statusColor.copy(alpha = 0.16f),
                contentColor = statusColor,
            )
        }

        Text(
            text = details,
            style = MaterialTheme.typography.bodySmall,
            color = tokens.colors.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onToggleReveal,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = if (revealed) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = if (revealed) "Hide code" else "Show code",
                        tint = tokens.colors.textSecondary,
                        modifier = Modifier.size(19.dp),
                    )
                }
                if (!item.revoked) {
                    IconButton(
                        onClick = onCopy,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = "Copy invite code",
                            tint = tokens.colors.textSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(
                        onClick = onShare,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = "Share invite code",
                            tint = tokens.colors.textSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            if (isActive) {
                TextButton(
                    onClick = onRevoke,
                ) {
                    Text(
                        text = "Revoke",
                        color = tokens.colors.danger,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
private fun AccountSectionHeader(
    icon: ImageVector,
    title: String,
    subtitle: String,
) {
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(tokens.colors.surfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tokens.colors.textPrimary,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.textMuted,
            )
        }
    }
}

@Composable
private fun StatusChip(
    text: String,
    containerColor: Color,
    contentColor: Color,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(containerColor)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun DeleteAccountCard(
    errorMessage: String?,
    onDeleteClick: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio

    NuvioSurfaceCard {
        Text(
            text = stringResource(Res.string.settings_account_delete_account),
            style = MaterialTheme.typography.titleMedium,
            color = tokens.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(Res.string.settings_account_delete_account_description),
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.colors.textMuted,
        )
        errorMessage?.let { message ->
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.danger,
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        Button(
            onClick = onDeleteClick,
            modifier = Modifier
                .fillMaxWidth()
                .height(NuvioTokens.Space.s48 + NuvioTokens.Space.s4),
            shape = tokens.shapes.button,
            colors = ButtonDefaults.buttonColors(
                containerColor = tokens.colors.danger,
                contentColor = tokens.colors.textInverse,
            ),
        ) {
            Text(
                text = stringResource(Res.string.settings_account_delete_account),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun AccountInfoRow(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = valueColor,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
