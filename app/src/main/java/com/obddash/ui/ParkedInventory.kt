package com.obddash.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.obddash.ConnState
import com.obddash.UiState
import com.obddash.obd.ParkedModule
import com.obddash.obd.Pid
import com.obddash.obd.SocketResult
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun SocketResult.date() = file.name.removePrefix("Socket_").substringBeforeLast("-").replace('_', ' ')

@Composable
internal fun ParkedInventoryCard(s: UiState, scan: (String) -> Unit, open: (File) -> Unit) {
    var label by rememberSaveable { mutableStateOf("") }
    var confirm by rememberSaveable { mutableStateOf(false) }
    var history by remember { mutableStateOf(emptyList<SocketResult>()) }
    LaunchedEffect(s.faultReports) {
        history = withContext(Dispatchers.IO) {
            s.faultReports.mapNotNull { runCatching { SocketResult.read(it) }.getOrNull() }
        }
    }
    val latest = remember(history) { history.sortedByDescending { it.file.name }.distinctBy { it.label.lowercase(Locale.ROOT) } }
    val moving = s.conn == ConnState.Connected && (s.values[Pid.SPEED] ?: 0f) > 0f
    val enabled = !s.demo && !moving && !s.scanningFaults && !s.codes.loading &&
        s.conn != ConnState.Connecting && (s.conn == ConnState.Connected || s.lastAddress != null)
    DashCard {
        Text("Parked module scan", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(value = label, onValueChange = { label = it.filterNot(Char::isISOControl).take(40) },
            label = { Text("OBD socket label") }, placeholder = { Text("e.g. Front or Rear") }, singleLine = true)
        if (latest.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState())) {
            latest.forEach { saved -> TextButton(onClick = { label = saved.label }) { Text(saved.label) } }
        }
        if (moving) Text("Stop and park before scanning.")
        TextButton(enabled = enabled && label.isNotBlank(), onClick = { confirm = true }) { Text("Scan this socket") }
        if (s.parkedScanNote.isNotBlank()) Text(s.parkedScanNote)
        if (latest.isNotEmpty()) {
            Text("Latest result per socket", style = MaterialTheme.typography.titleSmall)
            Column(Modifier.horizontalScroll(rememberScrollState())) {
                Row {
                    Text("Module", Modifier.width(76.dp))
                    latest.forEach { Text(it.label, Modifier.width(144.dp)) }
                }
                ParkedModule.entries.forEach { module ->
                    Row {
                        Text(module.label, Modifier.width(76.dp))
                        latest.forEach { Text(it.modules[module.label] ?: "Untested", Modifier.width(144.dp).padding(end = 10.dp), style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            }
            history.forEach { saved ->
                TextButton(onClick = { open(saved.file) }) { Text("${saved.label} · ${saved.date()}") }
            }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Parked at $label?") },
        text = { Text("Select Park and leave the ignition on. This checks six module addresses using the current socket.") },
        confirmButton = { TextButton(enabled = enabled, onClick = { confirm = false; scan(label) }) { Text("Parked · start scan") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
}
