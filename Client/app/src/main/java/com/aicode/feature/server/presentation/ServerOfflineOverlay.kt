package com.aicode.feature.server.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Covers the chat input bar while the server is unreachable. Same size and shape as
 * the input bar, so the user sees that typing is disabled. Reconnect checks the server.
 */
@Composable
fun ServerOfflineOverlay(
    status: ServerStatus,
    onReconnect: () -> Unit,
    onChangeServer: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var showHelp by remember { mutableStateOf(false) }
    var reconnecting by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(status) {
        if (status != ServerStatus.CHECKING) reconnecting = false
    }
    val visible = status == ServerStatus.OFFLINE ||
        status == ServerStatus.NOT_CONFIGURED ||
        (status == ServerStatus.CHECKING && reconnecting)
    if (!visible) return
    val checking = status == ServerStatus.CHECKING

    Surface(
        modifier = modifier.fillMaxSize(),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 3.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (checking) "Connecting to the server..." else "Server offline",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { showHelp = true }) {
                Text("Why?")
            }
            Button(
                onClick = {
                    reconnecting = true
                    onReconnect()
                },
                enabled = !checking
            ) {
                Text(if (checking) "Wait" else "Reconnect")
            }
        }
    }

    if (showHelp) {
        AlertDialog(
            onDismissRequest = { showHelp = false },
            title = { Text("The input is disabled") },
            text = {
                Text(
                    if (status == ServerStatus.NOT_CONFIGURED) {
                        "The app is not connected to a server. Open the app settings and connect it, then try again."
                    } else {
                        "The AI agent runs on your server, not on this phone. The app cannot reach the server now, " +
                            "so new messages cannot be sent. Tasks that already started keep running on the server. " +
                            "When the server is reachable again, tap Reconnect."
                    }
                )
            },
            dismissButton = {
                TextButton(onClick = {
                    showHelp = false
                    onChangeServer()
                }) { Text("Change server") }
            },
            confirmButton = {
                TextButton(onClick = { showHelp = false }) { Text("OK") }
            }
        )
    }
}
