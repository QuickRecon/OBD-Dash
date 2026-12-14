package com.obddash.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.obddash.ConnState
import com.obddash.UiState

@Composable
internal fun DiagScreen(s: UiState, onScan: () -> Unit, onParked: (String) -> Unit) {
    var report by remember { mutableStateOf<java.io.File?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ParkedInventoryCard(s, onParked) { report = it }
            DashCard {
                Text("Ranger fault reports", fontWeight = FontWeight.SemiBold)
                Text("Automatic scanning runs once after telemetry starts. Retry interrupted scans here.")
                TextButton(enabled = s.conn == ConnState.Connected && !s.demo && !s.codes.loading && !s.scanningFaults, onClick = onScan) {
                    Text("Scan PCM and TCM")
                }
                if (s.faultScanNote.isNotBlank()) Text(s.faultScanNote)
                s.connectionLogs.forEach { file ->
                    TextButton(onClick = { report = file }) { Text(file.nameWithoutExtension) }
                }
                s.faultReports.filterNot { it.name.startsWith("Socket_") }.forEach { file ->
                    TextButton(onClick = { report = file }) { Text(file.name.substringBeforeLast("-").removePrefix("Ranger_")) }
                }
            }
        }
    }
    report?.let { file ->
        val context = androidx.compose.ui.platform.LocalContext.current
        var body by remember(file) { mutableStateOf("Loading…") }
        LaunchedEffect(file) {
            body = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { file.readText() }.getOrElse { "Could not open report: ${it.localizedMessage}" }
            }
        }
        AlertDialog(onDismissRequest = { report = null }, title = { Text(if (file.name.startsWith("Socket_")) "Socket inventory" else if (file.name.startsWith("Connection_")) "Connection log" else "Fault report") },
            text = { androidx.compose.foundation.text.selection.SelectionContainer {
                Text(body, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall)
            } },
            dismissButton = { TextButton(onClick = {
                val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(android.content.Intent.EXTRA_STREAM, uri)
                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(android.content.Intent.createChooser(send, "Share fault report"))
            }) { Text("Share") } },
            confirmButton = { TextButton(onClick = { report = null }) { Text("Close") } })
    }

}
