package com.fersaiyan.cyanbridge.ui.recordings

import android.content.Context
import android.net.Uri
import com.fersaiyan.cyanbridge.shared.recordings.SyncedMediaItem
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import org.json.JSONObject

internal object RecognitionApiClient {
    private const val MAX_UPLOAD_BYTES = 10 * 1024 * 1024

    fun normalizeBaseUrl(value: String): String {
        val normalized = value.trim().trimEnd('/')
        val url = try {
            URL(normalized)
        } catch (_: Exception) {
            throw IllegalArgumentException("Enter a valid laptop address, such as http://192.168.1.25:8001.")
        }
        val host = url.host.trim('[', ']').lowercase()
        if (url.protocol !in setOf("http", "https") || host.isBlank() ||
            host == "localhost" || host.startsWith("127.") || host == "::1" || host == "0.0.0.0" ||
            url.path.isNotEmpty() && url.path != "/" ||
            url.query != null || url.ref != null || url.userInfo != null ||
            url.port !in -1..65535
        ) {
            throw IllegalArgumentException("Use an http:// or https:// laptop address with its port, for example http://192.168.1.25:8001.")
        }
        return normalized
    }

    fun recognize(
        context: Context,
        item: SyncedMediaItem,
        baseUrl: String,
        patientId: String,
    ): String {
        if (item.isVideo) throw IOException("Only synced photos can be recognized.")

        val uri = Uri.parse(item.contentUriString)
        val imageBytes = context.contentResolver.openInputStream(uri)?.use(::readImage)
            ?: throw IOException("Could not open the synced photo.")
        val mimeType = context.contentResolver.getType(uri)?.takeIf { it.startsWith("image/") }
            ?: mimeTypeFor(item.displayName)
        val boundary = "CyanBridge-${UUID.randomUUID()}"
        val safeName = item.displayName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "photo.jpg" }
        val prefix = (
            "--$boundary\r\n" +
                "Content-Disposition: form-data; name=\"file\"; filename=\"$safeName\"\r\n" +
                "Content-Type: $mimeType\r\n\r\n"
            ).toByteArray(Charsets.UTF_8)
        val suffix = "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)
        val requestUrl = buildRequestUrl(baseUrl, patientId)

        val connection = URL(requestUrl).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 10_000
            connection.readTimeout = 180_000
            connection.doOutput = true
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            connection.setFixedLengthStreamingMode(prefix.size.toLong() + imageBytes.size + suffix.size)
            connection.outputStream.use { output ->
                output.write(prefix)
                output.write(imageBytes)
                output.write(suffix)
            }

            val status = connection.responseCode
            val responseBody = (if (status in 200..299) connection.inputStream else connection.errorStream)
                ?.use { it.readBytes().toString(Charsets.UTF_8) }
                .orEmpty()
            if (status !in 200..299) {
                val detail = runCatching { JSONObject(responseBody).optString("detail") }
                    .getOrNull()
                    ?.takeIf(String::isNotBlank)
                    ?: responseBody.takeIf(String::isNotBlank)
                    ?: "HTTP $status"
                throw IOException("Recognition server returned HTTP $status: $detail")
            }
            return try {
                JSONObject(responseBody).toString(2)
            } catch (error: Exception) {
                throw IOException("The recognition server returned an invalid response.", error)
            }
        } finally {
            connection.disconnect()
        }
    }

    internal fun buildRequestUrl(baseUrl: String, patientId: String): String {
        val base = normalizeBaseUrl(baseUrl)
        val query = patientId.takeIf(String::isNotBlank)?.let {
            "?patient_id=${URLEncoder.encode(it, Charsets.UTF_8.name())}"
        }.orEmpty()
        return "$base/recognize$query"
    }

    private fun readImage(input: java.io.InputStream): ByteArray {
        val buffer = ByteArray(16 * 1024)
        val output = ByteArrayOutputStream()
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > MAX_UPLOAD_BYTES) {
                throw IOException("The selected photo is larger than the recognition server's 10 MB limit.")
            }
            output.write(buffer, 0, count)
        }
        if (output.size() == 0) throw IOException("The selected photo is empty.")
        return output.toByteArray()
    }

    private fun mimeTypeFor(fileName: String): String = when {
        fileName.endsWith(".png", ignoreCase = true) -> "image/png"
        fileName.endsWith(".webp", ignoreCase = true) -> "image/webp"
        else -> "image/jpeg"
    }
}
