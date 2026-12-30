package com.pixoapp.android.data.model

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.pixoapp.android.data.NetworkStatus
import com.pixoapp.android.R
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

enum class ModelKind(
    val labelRes: Int,
    private val arabicPromptPrefix: String,
    private val englishPromptPrefix: String,
) {
    PLACE(
        R.string.model_kind_place,
        "أنشئ مجسماً ثلاثي الأبعاد لمشهد مكان مصغر، بتفاصيل واضحة وملائم للعرض في لعبة أو فيلم.",
        "Create a detailed miniature 3D environment suitable for display in a game or film.",
    ),
    OBJECT(
        R.string.model_kind_object,
        "أنشئ مجسماً ثلاثي الأبعاد واضحاً ومفصلاً للعنصر التالي.",
        "Create a clear, detailed 3D model of the following object.",
    ),
    SPIRIT(
        R.string.model_kind_spirit,
        "أنشئ شخصية خيالية شفافة/طيفية بأسلوب فني آمن، دون ادعاء أنها كائن حقيقي.",
        "Create a fictional translucent or spectral character in a safe artistic style, without presenting it as real.",
    ),
    ;

    fun prompt(description: String, languageTag: String): String {
        val english = languageTag.startsWith("en")
        val prefix = if (english) englishPromptPrefix else arabicPromptPrefix
        val label = if (english) "Description:" else "الوصف:"
        return "$prefix $label ${description.trim()}"
    }
}

class MeshyRepository(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = EncryptedSharedPreferences.create(
        appContext,
        "pixo_meshy",
        MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    fun saveApiKey(apiKey: String) {
        preferences.edit().putString(API_KEY, apiKey.trim()).apply()
    }

    fun loadApiKey(): String = preferences.getString(API_KEY, "").orEmpty()

    suspend fun generateModel(
        kind: ModelKind,
        description: String,
        onStatus: (String) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        if (!NetworkStatus.isConnected(appContext)) {
            throw IOException(appContext.getString(R.string.meshy_offline))
        }
        val apiKey = loadApiKey()
        if (apiKey.isBlank()) throw IllegalArgumentException(appContext.getString(R.string.meshy_key_required))
        if (description.isBlank()) throw IllegalArgumentException(appContext.getString(R.string.meshy_description_required))
        val languageTag = appContext.resources.configuration.locale?.language ?: "ar"
        val prompt = kind.prompt(description, languageTag)
        if (prompt.length > MAX_PROMPT_LENGTH) {
            throw IllegalArgumentException(appContext.getString(R.string.meshy_description_too_long, MAX_PROMPT_LENGTH))
        }

        onStatus(appContext.getString(R.string.meshy_sending))
        val taskResponse = request(
            url = "$API_ROOT/text-to-3d",
            method = "POST",
            apiKey = apiKey,
            body = JSONObject()
                .put("mode", "preview")
                .put("prompt", prompt)
                .put("art_style", "realistic")
                .put("should_remesh", false)
                .put("enable_pbr", true)
                .toString(),
        )
        val taskId = JSONObject(taskResponse).optString("result")
        if (!TASK_ID_PATTERN.matches(taskId)) {
            throw IOException(appContext.getString(R.string.meshy_task_id_invalid))
        }

        repeat(MAX_POLL_ATTEMPTS) {
            delay(POLL_INTERVAL_MS)
            val task = JSONObject(
                request("$API_ROOT/text-to-3d/$taskId", "GET", apiKey, body = null),
            )
            val status = task.optString("status").uppercase()
            when (status) {
                "SUCCEEDED" -> {
                    val modelUrl = task.optJSONObject("model_urls")?.optString("glb").orEmpty()
                    if (modelUrl.isBlank()) throw IOException(appContext.getString(R.string.meshy_model_url_missing))
                    onStatus(appContext.getString(R.string.meshy_download_start))
                    return@withContext downloadModel(modelUrl)
                }
                "FAILED", "EXPIRED" -> {
                    val details = task.optString("task_error")
                    throw IOException(
                        details.ifBlank { appContext.getString(R.string.meshy_model_failed, status) },
                    )
                }
                else -> onStatus(appContext.getString(R.string.meshy_generating))
            }
        }
        throw IOException(appContext.getString(R.string.meshy_timeout))
    }

    private fun request(url: String, method: String, apiKey: String, body: String?): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = false
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Accept", "application/json")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.use {
                it.readLimitedText(if (code in 200..299) MAX_RESPONSE_BYTES else MAX_ERROR_BYTES)
            }.orEmpty()
            if (code in 200..299) {
                val contentType = connection.contentType?.substringBefore(';')?.trim()?.lowercase()
                if (contentType != "application/json") {
                    throw IOException(appContext.getString(R.string.meshy_response_type))
                }
            }
            if (code !in 200..299) {
                throw IOException(appContext.getString(R.string.meshy_request_failed, code, response.take(MAX_ERROR_CHARS)))
            }
            return response
        } finally {
            connection.disconnect()
        }
    }

    private fun java.io.InputStream.readLimitedText(maxBytes: Int): String {
        val buffer = ByteArray(8 * 1024)
        val output = ByteArrayOutputStream()
        var totalBytes = 0
        while (true) {
            val remaining = maxBytes + 1 - totalBytes
            if (remaining <= 0) throw IOException(appContext.getString(R.string.meshy_response_too_large))
            val bytesRead = read(buffer, 0, minOf(buffer.size, remaining))
            if (bytesRead == -1) break
            output.write(buffer, 0, bytesRead)
            totalBytes += bytesRead
            if (totalBytes > maxBytes) throw IOException(appContext.getString(R.string.meshy_response_too_large))
        }
        return output.toByteArray().toString(Charsets.UTF_8)
    }

    private fun downloadModel(modelUrl: String): File {
        val connection = openModelConnection(modelUrl)
        val destination = File(
            File(appContext.filesDir, "pixo_3d_models").apply {
                if (!exists() && !mkdirs()) throw IOException(appContext.getString(R.string.meshy_models_dir_error))
            },
            "meshy-${System.currentTimeMillis()}.glb",
        )
        val temporary = File(destination.parentFile, "${destination.name}.tmp")
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException(appContext.getString(R.string.meshy_download_failed, code))
            val contentLength = connection.contentLength
            if (contentLength > ThreeDModelRepository.MAX_MODEL_BYTES) {
                throw IOException(appContext.getString(R.string.meshy_model_too_large))
            }
            connection.inputStream.use { input ->
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > ThreeDModelRepository.MAX_MODEL_BYTES) {
                            throw IOException(appContext.getString(R.string.meshy_model_too_large))
                        }
                        output.write(buffer, 0, read)
                    }
                }
            }
            ThreeDModelRepository(appContext).ensureValidGlb(temporary)
            if (temporary.length() == 0L || !temporary.renameTo(destination)) {
                throw IOException(appContext.getString(R.string.meshy_model_save_failed))
            }
            return destination
        } finally {
            connection.disconnect()
            temporary.delete()
        }
    }

    private fun openModelConnection(modelUrl: String): HttpURLConnection {
        var url = parseSafeModelUrl(modelUrl)
        repeat(MAX_DOWNLOAD_REDIRECTS + 1) {
            val connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
            }
            val code = connection.responseCode
            if (code in REDIRECT_CODES) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) {
                    throw IOException(appContext.getString(R.string.meshy_redirect_missing))
                }
                url = try {
                    parseSafeModelUrl(URL(url, location).toExternalForm())
                } catch (error: Exception) {
                    throw IOException(appContext.getString(R.string.meshy_redirect_unsafe), error)
                }
            } else {
                return connection
            }
        }
        throw IOException(appContext.getString(R.string.meshy_redirect_limit))
    }

    private fun parseSafeModelUrl(value: String): URL {
        val uri = try {
            java.net.URI(value)
        } catch (error: Exception) {
            throw IOException(appContext.getString(R.string.meshy_url_invalid), error)
        }
        if (
            !uri.scheme.equals("https", ignoreCase = true) ||
            uri.host.isNullOrBlank() ||
            uri.userInfo != null ||
            uri.fragment != null ||
            (uri.port != -1 && uri.port != 443)
        ) {
            throw IOException(appContext.getString(R.string.meshy_redirect_unsafe))
        }
        return try {
            uri.toURL()
        } catch (error: Exception) {
            throw IOException(appContext.getString(R.string.meshy_url_invalid), error)
        }
    }

    companion object {
        private const val API_ROOT = "https://api.meshy.ai/openapi/v2"
        private const val API_KEY = "api_key"
        private const val MAX_PROMPT_LENGTH = 600
        private const val MAX_POLL_ATTEMPTS = 120
        private const val POLL_INTERVAL_MS = 10_000L
        private const val CONNECT_TIMEOUT_MS = 30_000
        private const val READ_TIMEOUT_MS = 60_000
        private const val MAX_ERROR_CHARS = 1_000
        private const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
        private const val MAX_ERROR_BYTES = 16 * 1024
        private val TASK_ID_PATTERN = Regex("^[A-Za-z0-9_-]{1,128}$")
        private const val MAX_DOWNLOAD_REDIRECTS = 3
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    }
}
