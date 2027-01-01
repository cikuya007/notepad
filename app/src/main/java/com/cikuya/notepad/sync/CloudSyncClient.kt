package com.cikuya.notepad.sync

import com.cikuya.notepad.core.LineEnding
import com.cikuya.notepad.model.TextEncoding
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class CloudNoteSummary(
    val id: String,
    val title: String,
    val encoding: TextEncoding,
    val lineEnding: LineEnding,
    val updatedAt: Long,
    val charCount: Int
)

data class CloudNoteDetail(
    val id: String,
    val title: String,
    val content: String,
    val encoding: TextEncoding,
    val lineEnding: LineEnding,
    val updatedAt: Long
)

sealed class SyncResult<out T> {
    data class Success<T>(val data: T) : SyncResult<T>()
    data class Conflict(val remote: CloudNoteDetail) : SyncResult<Nothing>()
    data class Error(val message: String, val code: Int = -1) : SyncResult<Nothing>()
}

/**
 * Lightweight HTTPS-only REST client for the personal Cloudflare Worker sync backend.
 */
object CloudSyncClient {

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val MAX_RESPONSE_BYTES = 10 * 1024 * 1024

    private fun encodePathSegment(raw: String): String {
        return URLEncoder.encode(raw, "UTF-8").replace("+", "%20")
    }

    fun normalizeBaseUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return null
        val withScheme = if (trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
        return if (withScheme.startsWith("https://", ignoreCase = true)) {
            withScheme
        } else {
            null
        }
    }

    fun checkHealth(rawBaseUrl: String, syncKey: String): SyncResult<Long> {
        val baseUrl = normalizeBaseUrl(rawBaseUrl)
            ?: return SyncResult.Error("URL must use HTTPS (e.g. https://...workers.dev)")
        val response = executeRequest("GET", "$baseUrl/health", syncKey, null)
        return when (response) {
            is RawResponse.Ok -> runCatching {
                val obj = JSONObject(response.body)
                SyncResult.Success(obj.optLong("serverTime", System.currentTimeMillis()))
            }.getOrElse { SyncResult.Error("Invalid server response") }
            is RawResponse.Failure -> SyncResult.Error(response.message, response.code)
        }
    }

    fun listNotes(rawBaseUrl: String, syncKey: String): SyncResult<List<CloudNoteSummary>> {
        val baseUrl = normalizeBaseUrl(rawBaseUrl)
            ?: return SyncResult.Error("Invalid HTTPS URL")
        val response = executeRequest("GET", "$baseUrl/notes", syncKey, null)
        return when (response) {
            is RawResponse.Ok -> runCatching {
                SyncResult.Success(parseNoteListJson(response.body))
            }.getOrElse { SyncResult.Error("Invalid notes list response") }
            is RawResponse.Failure -> SyncResult.Error(response.message, response.code)
        }
    }

    fun getNote(rawBaseUrl: String, syncKey: String, noteId: String): SyncResult<CloudNoteDetail> {
        val baseUrl = normalizeBaseUrl(rawBaseUrl)
            ?: return SyncResult.Error("Invalid HTTPS URL")
        val encodedId = encodePathSegment(noteId)
        val response = executeRequest("GET", "$baseUrl/notes/$encodedId", syncKey, null)
        return when (response) {
            is RawResponse.Ok -> runCatching {
                SyncResult.Success(parseNoteDetailJson(JSONObject(response.body)))
            }.getOrElse { SyncResult.Error("Invalid note response") }
            is RawResponse.Failure -> SyncResult.Error(response.message, response.code)
        }
    }

    fun putNote(
        rawBaseUrl: String,
        syncKey: String,
        noteId: String,
        title: String,
        content: String,
        encoding: TextEncoding,
        lineEnding: LineEnding,
        updatedAt: Long,
        lastSyncedAt: Long,
        force: Boolean = false
    ): SyncResult<Long> {
        val baseUrl = normalizeBaseUrl(rawBaseUrl)
            ?: return SyncResult.Error("Invalid HTTPS URL")
        val encodedId = encodePathSegment(noteId)
        val body = JSONObject()
            .put("title", title)
            .put("content", content)
            .put("encoding", encoding.label)
            .put("lineEnding", lineEnding.label)
            .put("updatedAt", updatedAt)
            .put("lastSyncedAt", lastSyncedAt)
            .put("force", force)
            .toString()

        val response = executeRequest("PUT", "$baseUrl/notes/$encodedId", syncKey, body)
        return when (response) {
            is RawResponse.Ok -> runCatching {
                val obj = JSONObject(response.body)
                SyncResult.Success(obj.optLong("updatedAt", updatedAt))
            }.getOrElse { SyncResult.Error("Invalid save response") }
            is RawResponse.Failure -> {
                if (response.code == 409 && !response.rawBody.isNullOrBlank()) {
                    val remote = runCatching {
                        val obj = JSONObject(response.rawBody)
                        parseNoteDetailJson(obj.getJSONObject("remote"))
                    }.getOrNull()
                    if (remote != null) {
                        return SyncResult.Conflict(remote)
                    }
                }
                SyncResult.Error(response.message, response.code)
            }
        }
    }

    fun deleteNote(rawBaseUrl: String, syncKey: String, noteId: String): SyncResult<Unit> {
        val baseUrl = normalizeBaseUrl(rawBaseUrl)
            ?: return SyncResult.Error("Invalid HTTPS URL")
        val encodedId = encodePathSegment(noteId)
        val response = executeRequest("DELETE", "$baseUrl/notes/$encodedId", syncKey, null)
        return when (response) {
            is RawResponse.Ok -> SyncResult.Success(Unit)
            is RawResponse.Failure -> SyncResult.Error(response.message, response.code)
        }
    }

    internal fun parseNoteListJson(jsonText: String): List<CloudNoteSummary> {
        val root = JSONObject(jsonText)
        val arr = root.optJSONArray("notes") ?: return emptyList()
        return List(arr.length()) { i ->
            val obj = arr.getJSONObject(i)
            CloudNoteSummary(
                id = obj.getString("id"),
                title = obj.optString("title", "Untitled"),
                encoding = TextEncoding.fromLabel(obj.optString("encoding")),
                lineEnding = LineEnding.fromLabel(obj.optString("lineEnding")),
                updatedAt = obj.optLong("updatedAt", 0L),
                charCount = obj.optInt("charCount", 0)
            )
        }
    }

    internal fun parseNoteDetailJson(obj: JSONObject): CloudNoteDetail {
        return CloudNoteDetail(
            id = obj.getString("id"),
            title = obj.optString("title", "Untitled"),
            content = obj.optString("content", ""),
            encoding = TextEncoding.fromLabel(obj.optString("encoding")),
            lineEnding = LineEnding.fromLabel(obj.optString("lineEnding")),
            updatedAt = obj.optLong("updatedAt", 0L)
        )
    }

    private sealed class RawResponse {
        data class Ok(val body: String) : RawResponse()
        data class Failure(
            val code: Int,
            val message: String,
            val rawBody: String? = null
        ) : RawResponse()
    }

    private fun executeRequest(
        method: String,
        urlString: String,
        syncKey: String,
        jsonBody: String?
    ): RawResponse {
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(urlString)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                useCaches = false
                setRequestProperty("Authorization", "Bearer ${syncKey.trim()}")
                setRequestProperty("Accept", "application/json")
                if (jsonBody != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    val bytes = jsonBody.toByteArray(Charsets.UTF_8)
                    setFixedLengthStreamingMode(bytes.size)
                    outputStream.use { it.write(bytes) }
                }
            }

            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read == -1) break
                    total += read
                    if (total > MAX_RESPONSE_BYTES) {
                        throw IOException("Response exceeds maximum allowed size")
                    }
                    out.write(buf, 0, read)
                }
                out.toString("UTF-8")
            }.orEmpty()

            if (code in 200..299) {
                RawResponse.Ok(body)
            } else {
                val friendly = when (code) {
                    401 -> "Unauthorized: invalid Sync Key"
                    404 -> "Not found on server"
                    409 -> "Conflict detected"
                    else -> runCatching {
                        JSONObject(body).optString("error").ifBlank { "HTTP $code" }
                    }.getOrDefault("HTTP $code")
                }
                RawResponse.Failure(code = code, message = friendly, rawBody = body)
            }
        } catch (e: IOException) {
            RawResponse.Failure(-1, e.localizedMessage ?: "Network error")
        } catch (e: Exception) {
            RawResponse.Failure(-1, e.localizedMessage ?: "Unexpected error")
        } finally {
            connection?.disconnect()
        }
    }
}
