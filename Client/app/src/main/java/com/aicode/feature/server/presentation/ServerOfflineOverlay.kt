package com.aicode.feature.server.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Covers the chat input bar while the server is unreachable.
 *
 * It uses [BoxScope.matchParentSize], so the overlay takes exactly the box size of the
 * input bar instead of asking for more height. The chat layout never grows upwards.
 */
@Composable
fun BoxScope.ServerOfflineOverlay(
    status: ServerStatus,
    onReconnect: () -> Unit,
    onChangeServer: () -> Unit = {}
) {
    var showHelp by remember { mutableStateOf(false) }
    var reconnecting by remember { mutableStateOf(false) }
    LaunchedEffect(status) {
        if (status != ServerStatus.CHECKING) reconnecting = false
    }
    val visible = status == ServerStatus.OFFLINE ||
        status == ServerStatus.NOT_CONFIGURED ||
        (status == ServerStatus.CHECKING && reconnecting)
    if (!visible) return
    val checking = status == ServerStatus.CHECKING

    Surface(
        // matchParentSize: does not measure larger than the input bar underneath.
        modifier = Modifier.matchParentSize(),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 3.dp
    ) {
        Row(
            modifier = Modifier
                .matchParentSize()
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = when (status) {
                    ServerStatus.NOT_CONFIGURED -> "Server not set up"
                    else -> if (checking) "Checking the server..." else "Server offline"
                },
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                maxLines = 1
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
                            "so new messages cannot be sent. A task that already started keeps running on the server. " +
                            "Tap Reconnect to check again. The answer arrives when the server is back."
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
