package com.fersaiyan.cyanbridge.ui.recordings

import com.fersaiyan.cyanbridge.ui.nav.NavScreen
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Size
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.fersaiyan.cyanbridge.ui.nav.viewModels
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.fersaiyan.cyanbridge.R
import com.fersaiyan.cyanbridge.media.SyncedMediaFolder
import com.fersaiyan.cyanbridge.shared.recordings.SyncedMediaItem
import com.fersaiyan.cyanbridge.shared.ui.recordings.SyncedMediaGalleryScreen
import com.fersaiyan.cyanbridge.shared.ui.recordings.SyncedMediaGalleryViewModel
import com.fersaiyan.cyanbridge.shared.ui.recordings.SyncedMediaSource
import com.fersaiyan.cyanbridge.ui.showToast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SyncedMediaGalleryDestination : NavScreen() {
    private val viewModel by viewModels<SyncedMediaGalleryViewModel> {
        viewModelFactory { initializer { SyncedMediaGalleryViewModel(MediaStoreSyncedMedia(applicationContext)) } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch { viewModel.messages.collect { showToast(it) } }
        setContent {
            SyncedMediaGalleryScreen(
                mediaItems = viewModel.items,
                isLoading = viewModel.isLoading,
                folderHint = getString(R.string.synced_media_folder_hint, SyncedMediaFolder.relativePath),
                loadThumbnail = ::loadThumbnail,
                onNavigateBack = ::finish,
                onRefresh = viewModel::refresh,
                onOpenMedia = ::openMediaItem,
                onShareItems = ::shareMediaItems,
                onDeleteItems = viewModel::delete,
                onRecognizeItem = ::recognizeSyncedPhoto,
            )
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.refresh()
    }

    override fun onStop() {
        viewModel.stopLoading()
        super.onStop()
    }

    private suspend fun loadThumbnail(contentUriString: String): ImageBitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                contentResolver.loadThumbnail(android.net.Uri.parse(contentUriString), Size(420, 420), null)
            }.getOrNull()?.asImageBitmap()
        }
    }

    private fun openMediaItem(item: SyncedMediaItem) {
        val uri = android.net.Uri.parse(item.contentUriString)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, if (item.isVideo) "video/*" else "image/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(intent) }
            .onFailure { Toast.makeText(this, getString(R.string.synced_media_open_failed), Toast.LENGTH_SHORT).show() }
    }

    private fun shareMediaItems(items: List<SyncedMediaItem>) {
        if (items.isEmpty()) return
        val uris = items.map { android.net.Uri.parse(it.contentUriString) }
        val sendIntent = if (uris.size == 1) {
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uris[0], if (uris[0].lastPathSegment?.endsWith(".mp4") == true) "video/*" else "image/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                setType("image/* video/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        runCatching { startActivity(Intent.createChooser(sendIntent, null)) }
            .onFailure { Toast.makeText(this, "Failed to share items", Toast.LENGTH_SHORT).show() }
    }

    private fun recognizeSyncedPhoto(item: SyncedMediaItem) {
        val preferences = getSharedPreferences("recognition_api", MODE_PRIVATE)
        val fields = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val horizontalPadding = (24 * resources.displayMetrics.density).toInt()
            setPadding(horizontalPadding, 0, horizontalPadding, 0)
        }
        val serverInput = android.widget.EditText(this).apply {
            hint = "http://192.168.1.25:8001"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            setText(preferences.getString("base_url", "").orEmpty())
        }
        val patientInput = android.widget.EditText(this).apply {
            hint = "Patient ID (optional, e.g. P001)"
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
        }
        fields.addView(serverInput)
        fields.addView(
            patientInput,
            android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = (8 * resources.displayMetrics.density).toInt()
            },
        )

        val dialog = AlertDialog.Builder(this)
            .setTitle("Recognize synced photo")
            .setMessage(
                "Enter your laptop's API address. Keep the phone and laptop on the same Wi-Fi network. " +
                    "Leave Patient ID blank for the usual celebrity/object recognition.",
            )
            .setView(fields)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Recognize", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val baseUrl = try {
                    RecognitionApiClient.normalizeBaseUrl(serverInput.text.toString())
                } catch (error: IllegalArgumentException) {
                    serverInput.error = error.message
                    return@setOnClickListener
                }
                preferences.edit().putString("base_url", baseUrl).apply()
                dialog.dismiss()
                submitPhotoForRecognition(item, baseUrl, patientInput.text.toString().trim())
            }
        }
        dialog.show()
    }

    private fun submitPhotoForRecognition(item: SyncedMediaItem, baseUrl: String, patientId: String) {
        val progress = AlertDialog.Builder(this)
            .setTitle("Recognizing photo")
            .setView(android.widget.ProgressBar(this).apply {
                isIndeterminate = true
                val padding = (24 * resources.displayMetrics.density).toInt()
                setPadding(padding, padding, padding, padding)
            })
            .setCancelable(false)
            .create()
        progress.show()

        lifecycleScope.launch {
            try {
                val response = withContext(Dispatchers.IO) {
                    RecognitionApiClient.recognize(this@SyncedMediaGalleryDestination, item, baseUrl, patientId)
                }
                progress.dismiss()
                showRecognitionResponse(response)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                progress.dismiss()
                throw cancelled
            } catch (error: Exception) {
                progress.dismiss()
                AlertDialog.Builder(this@SyncedMediaGalleryDestination)
                    .setTitle("Recognition failed")
                    .setMessage(
                        "${error.message ?: "Could not recognize this photo."}\n\n" +
                            "Check that the laptop API is running with --host 0.0.0.0 --port 8001, " +
                            "both devices are on the same network, and Windows Firewall allows port 8001.",
                    )
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }

    private fun showRecognitionResponse(response: String) {
        val result = org.json.JSONObject(response)
        val type = result.optString("type", "unknown")
        val details = result.optJSONObject(type)
            ?: result.optJSONObject("patient")
            ?: result.optJSONObject("celebrity")
            ?: result.optJSONObject("object")
        val summary = buildString {
            append("Type: ").append(type)
            if (details != null) {
                val name = details.optString("name")
                val status = details.optString("status")
                if (name.isNotBlank()) append("\nResult: ").append(name)
                if (status.isNotBlank()) append("\nStatus: ").append(status)
                if (details.has("score")) append("\nScore: ").append(details.optDouble("score"))
            }
        }
        val responseView = android.widget.TextView(this).apply {
            text = "$summary\n\n${result.toString(2)}"
            textSize = 13f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
            val padding = (20 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
        }
        val scrollView = android.widget.ScrollView(this).apply { addView(responseView) }
        AlertDialog.Builder(this)
            .setTitle("Recognition result")
            .setView(scrollView)
            .setPositiveButton("Done", null)
            .show()
    }
}

/** The synced folder in MediaStore. */
private class MediaStoreSyncedMedia(private val context: Context) : SyncedMediaSource {
    override suspend fun list(): List<SyncedMediaItem> = withContext(Dispatchers.IO) { SyncedMediaQuery.query(context) }

    override suspend fun delete(items: List<SyncedMediaItem>): List<SyncedMediaItem> = withContext(Dispatchers.IO) {
        items.filter { item ->
            runCatching { context.contentResolver.delete(android.net.Uri.parse(item.contentUriString), null, null) > 0 }
                .getOrDefault(false)
        }
    }
}
