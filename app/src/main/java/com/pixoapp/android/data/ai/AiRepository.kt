package com.pixoapp.android.data.ai

import android.content.Context
import com.pixoapp.android.BuildConfig
import com.pixoapp.android.data.NetworkStatus
import com.pixoapp.android.R
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

enum class AiProvider(val labelRes: Int) {
    GEMINI(R.string.ai_provider_gemini),
    OPENAI(R.string.ai_provider_openai),
    CUSTOM(R.string.ai_provider_custom),
}

data class AiResult(
    val text: String,
    val provider: AiProvider,
)

class AiRepository(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = EncryptedSharedPreferences.create(
        context.applicationContext,
        "pixo_ai",
        MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    fun saveConfig(provider: AiProvider, apiKey: String, customEndpoint: String) {
        preferences.edit()
            .putString("provider", provider.name)
            .putString("api_key_${provider.name}", apiKey.trim())
            .putString("custom_endpoint", customEndpoint.trim())
            .apply()
    }

    fun loadConfig(): Triple<AiProvider, String, String> {
        val providerName = preferences.getString("provider", AiProvider.GEMINI.name)
        val provider = AiProvider.entries.firstOrNull { it.name == providerName }
            ?: AiProvider.GEMINI
        val apiKey = preferences.getString("api_key_${provider.name}", "") ?: ""
        val endpoint = preferences.getString("custom_endpoint", "") ?: ""
        return Triple(provider, apiKey, endpoint)
    }

    fun loadApiKey(provider: AiProvider): String =
        preferences.getString("api_key_${provider.name}", "") ?: ""

    suspend fun generate(
        prompt: String,
        provider: AiProvider,
        apiKey: String,
        customEndpoint: String,
        tier: String = "Fast",
    ): AiResult =
        withContext(Dispatchers.IO) {
            if (!NetworkStatus.isConnected(appContext)) {
                throw IllegalStateException(appContext.getString(R.string.ai_repo_offline))
            }
            if (prompt.isBlank()) throw IllegalArgumentException(appContext.getString(R.string.ai_repo_prompt_required))
            if (prompt.length > MAX_PROMPT_LENGTH) throw IllegalArgumentException(appContext.getString(R.string.ai_repo_prompt_too_long))
            if (provider != AiProvider.CUSTOM && apiKey.isBlank()) {
                throw IllegalArgumentException(appContext.getString(R.string.ai_repo_key_required))
            }

            val (endpoint, method, body, headers) = when (provider) {
                AiProvider.GEMINI -> AiRequest(
                    "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent",
                    "POST",
                    JSONObject().put(
                        "contents",
                        JSONArray().put(
                            JSONObject().put(
                                "parts",
                                JSONArray().put(
                                    JSONObject().put("text", enhancedPrompt(prompt, tier)),
                                ),
                            ),
                        ),
                    ).toString(),
                    mapOf("x-goog-api-key" to apiKey),
                )
                AiProvider.OPENAI -> AiRequest(
                    "https://api.openai.com/v1/chat/completions",
                    "POST",
                    JSONObject()
                        .put("model", "gpt-4o-mini")
                        .put(
                            "messages",
                            JSONArray()
                                .put(
                                    JSONObject().put(
                                        "role",
                                        "system",
                                    ).put(
                                        "content",
                                        if (isEnglish()) {
                                            "You are a professional creative director for Pixo. Produce practical, structured, production-ready creative work. Respond entirely in English."
                                        } else {
                                            "أنت مخرج إبداعي محترف لتطبيق Pixo. أنشئ عملاً إبداعياً منظماً وقابلاً للتنفيذ والإنتاج، وأجب باللغة العربية."
                                        },
                                    ),
                                )
                                .put(
                                    JSONObject()
                                        .put("role", "user")
                                        .put("content", enhancedPrompt(prompt, tier)),
                                ),
                        )
                        .toString(),
                    mapOf("Authorization" to "Bearer $apiKey"),
                )
                AiProvider.CUSTOM -> {
                    if (customEndpoint.isBlank()) {
                        throw IllegalArgumentException(appContext.getString(R.string.ai_repo_endpoint_required))
                    }
                    val url = parseCustomEndpoint(customEndpoint)
                    AiRequest(
                        url.toExternalForm(),
                        "POST",
                        JSONObject()
                            .put("prompt", enhancedPrompt(prompt, tier))
                            .put("provider", "pixo-g-i")
                            .toString(),
                        if (apiKey.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer $apiKey"),
                    )
                }
            }

            val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 30_000
                readTimeout = 120_000
                doOutput = true
                instanceFollowRedirects = false
                setRequestProperty("Content-Type", "application/json")
                headers.forEach { (key, value) -> setRequestProperty(key, value) }
            }
            try {
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val response = stream?.use { input ->
                    val buffer = ByteArray(8 * 1024)
                    val output = ByteArrayOutputStream()
                    var totalBytes = 0
                    while (true) {
                        val remaining = MAX_RESPONSE_BYTES + 1 - totalBytes
                        if (remaining <= 0) {
                            throw IllegalStateException(appContext.getString(R.string.ai_repo_response_too_large))
                        }
                        val bytesRead = input.read(buffer, 0, minOf(buffer.size, remaining))
                        if (bytesRead == -1) break
                        output.write(buffer, 0, bytesRead)
                        totalBytes += bytesRead
                        if (totalBytes > MAX_RESPONSE_BYTES) {
                            throw IllegalStateException(appContext.getString(R.string.ai_repo_response_too_large))
                        }
                    }
                    output.toByteArray().toString(Charsets.UTF_8)
                }.orEmpty()
                if (code !in 200..299) {
                    throw IllegalStateException(appContext.getString(R.string.ai_repo_request_failed, code))
                }
                AiResult(parseResponse(provider, response), provider)
            } finally {
                connection.disconnect()
            }
        }

    private companion object {
        const val MAX_PROMPT_LENGTH = 20_000
        const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
    }

    private fun isEnglish(): Boolean =
        appContext.resources.configuration.locale?.language == "en"

    private fun enhancedPrompt(prompt: String, tier: String): String {
        val instruction = if (isEnglish()) {
            when {
                prompt.contains("بناء الشخصيات") ->
                    "Create a complete character profile: identity, background, motivations, traits, flaws, dramatic arc, relationships, clothing, colors, voice, and a consistent visual description for use across scenes."
                prompt.contains("وثائقي") ->
                    "Create a fact-checkable documentary outline: concept, editorial angle, research questions, chapter sequence, proposed interviews and shots. Require verification and never invent sources."
                prompt.contains("إعلان") ->
                    "Create a practical advertising concept with target audience, message, script, shots, and call to action."
                prompt.contains("بودكاست") ->
                    "Create a podcast episode plan with title, objective, audience, opening, segments, questions, transitions, and closing."
                prompt.contains("تعليم") ->
                    "Create a visual lesson for the intended level, with learning objectives, step-by-step explanation, examples, visual scenes, and comprehension checks."
                prompt.contains("محتوى اجتماعي") ->
                    "Create concise social content with an opening hook, short script, shot sequence, and engagement prompt."
                prompt.contains("كتابة السيناريو") ->
                    "Write a structured treatment and screenplay including premise, characters, scenes, dialogue, pacing, and a clear ending."
                else ->
                    "Create a coherent, production-ready creative project including concept, script, shots, pacing, text, and visual identity."
            }
        } else {
            when {
                prompt.contains("بناء الشخصيات") ->
                    "أنشئ ملف شخصية متكاملاً: الاسم والخلفية والدوافع والسمات والعيوب والقوس الدرامي والعلاقات والملابس والألوان وطريقة الكلام، مع وصف بصري ثابت قابل للاستخدام عبر المشاهد."
                prompt.contains("وثائقي") ->
                    "أنشئ مخططاً وثائقياً موثق البنية: الفكرة، زاوية المعالجة، أسئلة البحث، تسلسل الفصول، المقابلات واللقطات المقترحة، مع التنبيه إلى التحقق من الحقائق وعدم اختلاق مصادر."
                prompt.contains("إعلان") ->
                    "أنشئ فكرة إعلان عملية تشمل الجمهور المستهدف والرسالة والسيناريو واللقطات والدعوة إلى الإجراء."
                prompt.contains("بودكاست") ->
                    "أنشئ خطة حلقة بودكاست تشمل العنوان والهدف والجمهور والافتتاحية والمحاور والأسئلة والانتقالات والخاتمة."
                prompt.contains("تعليم") ->
                    "أنشئ درساً مصوراً مناسباً للمستوى المحدد: أهداف تعلم، شرح متدرج، أمثلة، مشاهد ووسائل بصرية، وأسئلة للتحقق من الفهم."
                prompt.contains("محتوى اجتماعي") ->
                    "أنشئ محتوى قصيراً مناسباً للمنصات الاجتماعية مع خطاف افتتاحي ونص موجز وتسلسل لقطات ودعوة تفاعل."
                prompt.contains("كتابة السيناريو") ->
                    "اكتب معالجة وسيناريو منظمين يتضمنان الفكرة والشخصيات والمشاهد والحوار والإيقاع ونهاية واضحة."
                else ->
                    "أنشئ مشروعاً إبداعياً متكاملاً وواضحاً: السيناريو، اللقطات، الإيقاع، النص، والهوية البصرية."
            }
        }
        val detailLevel = if (isEnglish()) {
            when (tier) {
                "Fast" -> "Keep the result concise and direct."
                "Pro" -> "Provide a detailed, balanced result."
                "Ultra" -> "Provide a comprehensive, in-depth result with practical details and examples."
                else -> "Provide a clear, balanced result."
            }
        } else {
            when (tier) {
                "Fast" -> "قدّم نتيجة موجزة ومباشرة."
                "Pro" -> "قدّم نتيجة مفصلة ومتوازنة."
                "Ultra" -> "قدّم نتيجة شاملة وعميقة مع تفاصيل تنفيذية وأمثلة."
                else -> "قدّم نتيجة واضحة ومتوازنة."
            }
        }
        val descriptionLabel = if (isEnglish()) "Requested brief:" else "الوصف المطلوب:"
        val languageInstruction = if (isEnglish()) {
            "Write the response entirely in English."
        } else {
            "اكتب الإجابة باللغة العربية."
        }
        return "$instruction $detailLevel $languageInstruction $descriptionLabel $prompt"
    }

    private fun parseResponse(provider: AiProvider, response: String): String {
        val json = JSONObject(response)
        val text = when (provider) {
            AiProvider.GEMINI -> json.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text")
                ?: ""
            AiProvider.OPENAI -> json.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content")
                ?: ""
            AiProvider.CUSTOM -> json.optString("text").ifBlank {
                json.optString("output").ifBlank {
                    json.optString("response")
                }
            }
        }
        if (text.isBlank()) throw IllegalStateException(appContext.getString(R.string.ai_repo_empty_response))
        return text.trim()
    }
}

private fun parseCustomEndpoint(value: String): URL {
    if (value.length > 2_048) {
        throw IllegalArgumentException(appContext.getString(R.string.ai_repo_endpoint_too_long))
    }
    val uri = try {
        java.net.URI(value.trim())
    } catch (error: Exception) {
        throw IllegalArgumentException(appContext.getString(R.string.ai_repo_endpoint_invalid), error)
    }
    val host = uri.host
    val isDebugLoopback = BuildConfig.DEBUG &&
        host in setOf("localhost", "127.0.0.1") &&
        uri.scheme.equals("http", ignoreCase = true)
    if (
        !uri.isAbsolute ||
        uri.isOpaque ||
        host.isNullOrBlank() ||
        uri.userInfo != null ||
        uri.fragment != null ||
        (!uri.scheme.equals("https", ignoreCase = true) && !isDebugLoopback) ||
        (uri.port != -1 && uri.port !in 1..65_535)
    ) {
        throw IllegalArgumentException(appContext.getString(R.string.ai_repo_https_required))
    }
    return try {
        uri.toURL()
    } catch (error: Exception) {
        throw IllegalArgumentException(appContext.getString(R.string.ai_repo_endpoint_invalid), error)
    }
}

private data class AiRequest(
    val endpoint: String,
    val method: String,
    val body: String,
    val headers: Map<String, String>,
)
