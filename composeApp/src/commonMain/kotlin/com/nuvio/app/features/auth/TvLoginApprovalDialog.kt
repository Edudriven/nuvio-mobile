package com.nuvio.app.features.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.auth.TvLoginApprovalState
import com.nuvio.app.core.ui.NuvioLoadingIndicator

@Composable
internal fun TvLoginApprovalDialog(
    state: TvLoginApprovalState,
    onApprove: () -> Unit,
    onDismiss: () -> Unit,
) {
    when (state) {
        TvLoginApprovalState.Idle -> Unit

        is TvLoginApprovalState.Pending -> {
            AlertDialog(
                onDismissRequest = { if (!state.isApproving) onDismiss() },
                shape = RoundedCornerShape(20.dp),
                title = {
                    Text(
                        text = if (state.requiresSignIn) "Sign in to link TV" else "Approve TV Sign-In",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                text = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = when {
                                state.requiresSignIn -> "Sign in with your email and password first, then you can approve this TV."
                                state.deviceName != null -> "Allow \"${state.deviceName}\" to sign in to your Nuvio account?"
                                else -> "Allow this TV to sign in to your Nuvio account?"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = state.code,
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                letterSpacing = 4.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (state.isLoadingInfo || state.isApproving) {
                            Spacer(modifier = Modifier.height(2.dp))
                            NuvioLoadingIndicator(modifier = Modifier.size(22.dp))
                        }
                        state.errorMessage?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                },
                confirmButton = {
                    if (state.requiresSignIn) {
                        Button(onClick = onDismiss) {
                            Text("OK")
                        }
                    } else {
                        Button(
                            onClick = onApprove,
                            enabled = !state.isApproving && !state.isLoadingInfo,
                        ) {
                            Text(if (state.isApproving) "Approving…" else "Approve")
                        }
                    }
                },
                dismissButton = {
                    if (!state.requiresSignIn) {
                        TextButton(
                            onClick = onDismiss,
                            enabled = !state.isApproving,
                        ) {
                            Text("Cancel")
                        }
                    }
                },
            )
        }

        is TvLoginApprovalState.Approved -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                shape = RoundedCornerShape(20.dp),
                title = {
                    Text(
                        text = "TV Approved",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                text = {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                        )
                    }
                },
                confirmButton = {
                    Button(onClick = onDismiss) {
                        Text("Done")
                    }
                },
            )
        }
    }
}
