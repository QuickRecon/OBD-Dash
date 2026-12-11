package com.obddash.ui

import android.app.Activity
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.IntentSender
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import com.obddash.UiState

@RequiresApi(31)
@Suppress("DEPRECATION")
@Composable
internal fun HeadUnitSetup(s: UiState) {
    val context = LocalContext.current
    if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP)) {
        Text("This phone does not support waking apps on stereo connection.")
        return
    }
    val manager = remember { context.getSystemService(CompanionDeviceManager::class.java) }
    var address by remember { mutableStateOf(manager.associations.firstOrNull()) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var busy by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    fun observe() {
        val selected = manager.associations.firstOrNull()
        address = selected
        error = if (selected == null) null else runCatching {
            manager.startObservingDevicePresence(selected)
        }.exceptionOrNull()?.let { "Could not enable stereo wake-up. ${it.localizedMessage}" }
    }
    LaunchedEffect(Unit) { observe() }
    val approval = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        busy = false
        choosing = false
        if (it.resultCode == Activity.RESULT_OK) observe()
    }
    val fail: (String?) -> Unit = {
        busy = false
        error = it ?: "Could not link the stereo. Turn it on and try again."
    }

    if (s.lastAddress == null) Text("Connect to your OBD adapter once so it is saved for automatic logging.", style = MaterialTheme.typography.bodySmall)
    val linked = address
    if (linked != null) {
        val name = s.pairedDevices.firstOrNull { it.address == linked }?.name ?: linked
        Text(if (s.suspendOutsideAuto) "Stereo wake-up · $name" else "Linked stereo · $name (automatic start off)")
        TextButton(onClick = {
            runCatching { manager.disassociate(linked) }
                .onSuccess { address = null; error = null }
                .onFailure { fail(it.localizedMessage) }
        }) { Text("Unlink stereo") }
    } else if (s.suspendOutsideAuto) {
        Text("Link the car stereo once so Android can wake OBD Dash. Logging begins when Android Auto connects.",
            style = MaterialTheme.typography.bodySmall)
        TextButton(enabled = !busy, onClick = { choosing = !choosing; error = null }) {
            Text(if (choosing) "Cancel stereo selection" else "Link car stereo")
        }
        if (choosing) {
            val devices = s.pairedDevices.filter { it.address != s.lastAddress }
            if (devices.isEmpty()) Text("Pair your car stereo in Android Bluetooth settings first.")
            for (device in devices) {
                TextButton(enabled = !busy, onClick = {
                    val request = AssociationRequest.Builder().setSingleDevice(true)
                        .addDeviceFilter(BluetoothDeviceFilter.Builder().setAddress(device.address).build()).build()
                    busy = true
                    runCatching {
                        manager.associate(request, object : CompanionDeviceManager.Callback() {
                            override fun onDeviceFound(chooserLauncher: IntentSender) {
                                runCatching { approval.launch(IntentSenderRequest.Builder(chooserLauncher).build()) }
                                    .onFailure { fail(it.localizedMessage) }
                            }
                            override fun onFailure(message: CharSequence?) = fail(message?.toString())
                        }, null)
                    }.onFailure { fail(it.localizedMessage) }
                }) { Text(device.name) }
            }
        }
    }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}
