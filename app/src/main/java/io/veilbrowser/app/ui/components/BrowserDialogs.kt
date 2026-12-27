package io.veilbrowser.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.veilbrowser.app.model.PendingDownloadConfirm
import io.veilbrowser.app.model.PendingExternalIntent
import io.veilbrowser.app.privacy.AdBlockEngine
import io.veilbrowser.app.ui.theme.VeilAmber
import io.veilbrowser.app.ui.theme.VeilRose

/**
 * Full-screen HTTPS-Only interstitial displayed when an automatic HTTP->HTTPS upgrade fails.
 */
@Composable
fun HttpOnlyWarningOverlay(
    httpUrl: String,
    onGoBack: () -> Unit,
    onProceedForSession: () -> Unit,
    modifier: Modifier = Modifier
) {
    val host = AdBlockEngine.extractHost(httpUrl) ?: httpUrl
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.Start
    ) {
        Icon(
            imageVector = VeilIcons.Warning,
            contentDescription = null,
            tint = VeilAmber,
            modifier = Modifier.size(44.dp)
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "HTTPS-Only Mode Alert",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "A secure HTTPS connection to $host is not available. Continuing over plain HTTP exposes your browsing on this page to network eavesdropping or tampering.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(24.dp))
        Button(
            onClick = onGoBack,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Stay Safe (Go Back)")
        }
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedButton(
            onClick = onProceedForSession,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Continue to HTTP (This Session Only)", color = VeilAmber)
        }
    }
}

@Composable
fun ExternalIntentConfirmDialog(
    pending: PendingExternalIntent,
    onOpenExternalApp: () -> Unit,
    onOpenFallbackWeb: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(VeilIcons.Warning, contentDescription = null, tint = VeilAmber) },
        title = { Text("Open external app?") },
        text = {
            Column {
                Text(
                    text = "This page wants to leave Veil Browser and launch:",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = pending.displayTarget,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        confirmButton = {
            Button(onClick = onOpenExternalApp) {
                Text("Open App")
            }
        },
        dismissButton = {
            Row {
                if (onOpenFallbackWeb != null && !pending.fallbackWebUrl.isNullOrBlank()) {
                    TextButton(onClick = onOpenFallbackWeb) {
                        Text("Stay in Web")
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
            }
        }
    )
}

@Composable
fun DownloadConfirmDialog(
    pending: PendingDownloadConfirm,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = if (pending.isSensitiveFile) VeilIcons.Warning else VeilIcons.Download,
                contentDescription = null,
                tint = if (pending.isSensitiveFile) VeilRose else MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(if (pending.isSensitiveFile) "Potentially Dangerous File" else "Download File?")
        },
        text = {
            Column {
                Text(
                    text = pending.fileName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Destination: Downloads/Veil (${pending.mimeType})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (pending.isSensitiveFile) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Executable or package files (.apk, scripts, binaries) can harm your device. Only download from sources you strictly trust.",
                        style = MaterialTheme.typography.bodySmall,
                        color = VeilRose
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = if (pending.isSensitiveFile) {
                    ButtonDefaults.buttonColors(containerColor = VeilRose)
                } else {
                    ButtonDefaults.buttonColors()
                }
            ) {
                Text(if (pending.isSensitiveFile) "Download Anyway" else "Download")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
