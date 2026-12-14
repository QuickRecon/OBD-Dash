package com.obddash.ui

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class CloudFile(val name: String, val uri: Uri, val size: Long?)
internal data class UploadStatus(val busy: Boolean = false, val message: String = "")

private fun InputStream.sha256(): String = use { input ->
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        digest.update(buffer, 0, count)
    }
    digest.digest().joinToString("") { "%02x".format(it) }
}

private class CloudFolder(private val resolver: ContentResolver, private val tree: Uri) {
    private val parentId = DocumentsContract.getTreeDocumentId(tree)
    private val parent = DocumentsContract.buildDocumentUriUsingTree(tree, parentId)
    private val files = mutableListOf<CloudFile>()
    private val hashes = mutableMapOf<Uri, String>()

    init {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val columns = arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_DOCUMENT_ID, Document.COLUMN_SIZE)
        val cursor = resolver.query(children, columns, null, null, null) ?: throw IOException("Cannot list folder")
        cursor.use {
            while (it.moveToNext()) {
                val name = it.getString(0) ?: continue
                if (name.endsWith(".csv", true) || name.endsWith(".txt", true)) {
                    files += CloudFile(name, DocumentsContract.buildDocumentUriUsingTree(tree, it.getString(1)),
                        if (it.isNull(2)) null else it.getLong(2))
                }
            }
            if (it.extras.getBoolean(DocumentsContract.EXTRA_LOADING)) throw IOException("Nextcloud is loading the folder. Retry shortly.")
            it.extras.getString(DocumentsContract.EXTRA_ERROR)?.let { error -> throw IOException(error) }
        }
    }

    private fun hash(uri: Uri) = resolver.openInputStream(uri)?.sha256() ?: throw IOException("Cannot read Nextcloud file")

    fun copy(file: File): Boolean {
        val digest = file.inputStream().sha256()
        for (entry in files) {
            if ((entry.size == null || entry.size == file.length()) &&
                hashes.getOrPut(entry.uri) { hash(entry.uri) } == digest) return false
        }
        val name = if (files.any { it.name == file.name }) "${file.nameWithoutExtension}-$digest.${file.extension}" else file.name
        val mime = if (file.extension == "txt") "text/plain" else "text/csv"
        val target = DocumentsContract.createDocument(resolver, parent, mime, name)
            ?: throw IOException("Nextcloud could not create $name")
        if (files.any { it.uri == target }) throw IOException("Nextcloud returned an existing file for $name")
        try {
            val output = resolver.openOutputStream(target, "w") ?: throw IOException("Cannot open $name")
            output.use { stream -> file.inputStream().use { it.copyTo(stream) } }
            if (hash(target) != digest) throw IOException("Nextcloud read-back differs for $name")
        } catch (failure: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, target) }
            throw failure
        }
        files += CloudFile(name, target, file.length())
        hashes[target] = digest
        return true
    }
}

internal class TripUploader(app: Application) : AndroidViewModel(app) {
    private val resolver = app.contentResolver
    private val prefs = app.getSharedPreferences("trip-upload", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(UploadStatus())
    val busy get() = state.value.busy
    val updates: kotlinx.coroutines.flow.StateFlow<UploadStatus> get() = state
    val folder: Uri? get() = prefs.getString("nextcloud-folder", null)?.let(Uri::parse)

    fun select(uri: Uri): Boolean {
        return try {
            require(uri.authority == "org.nextcloud.documents") { "Select Nextcloud in the folder picker's side menu." }
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            resolver.takePersistableUriPermission(uri, flags)
            val previous = folder
            prefs.edit().putString("nextcloud-folder", uri.toString()).apply()
            if (previous != null && previous != uri) runCatching { resolver.releasePersistableUriPermission(previous, flags) }
            true
        } catch (e: Exception) {
            state.value = UploadStatus(message = e.localizedMessage ?: "Folder permission unavailable")
            false
        }
    }

    fun upload(files: List<File>) {
        val uri = folder ?: return
        if (busy) return
        state.value = UploadStatus(true, "Checking Nextcloud folder…")
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val cloud = CloudFolder(resolver, uri)
                    var copied = 0
                    var skipped = 0
                    val failures = mutableListOf<String>()
                    files.forEachIndexed { index, file ->
                        state.value = UploadStatus(true, "Checking file ${index+1} of ${files.size}…")
                        try {
                            if (cloud.copy(file)) copied++ else skipped++
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { failures += "${file.name}: ${e.localizedMessage}" }
                    }
                    val summary = "$copied handed to Nextcloud · $skipped already present"
                    if (failures.isEmpty()) summary else "$summary · ${failures.size} failed. ${failures.first()}"
                }
                state.value = UploadStatus(message = result)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { state.value = UploadStatus(message = e.localizedMessage ?: "Upload failed. Retry or change folder.") }
        }
    }
}

@Composable
internal fun NextcloudTrips(files: () -> List<File>, hasTrips: Boolean) {
    val uploader: TripUploader = viewModel()
    val status by uploader.updates.collectAsState()
    val latestFiles by rememberUpdatedState(files)
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && uploader.select(uri)) uploader.upload(latestFiles())
    }
    Column {
        TextButton(enabled = hasTrips && !status.busy, onClick = {
            if (uploader.folder == null) pick.launch(null) else uploader.upload(files())
        }) { Text("Upload trips and diagnostics to Nextcloud") }
        if (uploader.folder != null) TextButton(enabled = !status.busy, onClick = { pick.launch(uploader.folder) }) {
            Text("Change Nextcloud folder")
        }
        if (status.message.isNotEmpty()) Text(status.message)
    }
}
