package com.pixoapp.android.data.video

import android.content.Context
import com.pixoapp.android.BuildConfig
import com.pixoapp.android.data.NetworkStatus
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

class RetryableVeoException(message: String, cause: Throwable? = null) :
    java.io.IOException(message, cause)

class VeoVideoGenerator(private val context: Context) {
    private val firebaseApp by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        val options = FirebaseOptions.Builder()
            .setApplicationId(BuildConfig.FIREBASE_APP_ID)
            .setApiKey(BuildConfig.FIREBASE_API_KEY)
            .setProjectId(BuildConfig.FIREBASE_PROJECT_ID)
            .build()
        synchronized(FirebaseApp::class.java) {
            FirebaseApp.getApps(context).firstOrNull { it.name == FIREBASE_APP_NAME }
                ?: FirebaseApp.initializeApp(context, options, FIREBASE_APP_NAME)
                ?: throw IllegalStateException("تعذر تهيئة Firebase.")
        }
    }
    private val firebaseAppCheck by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        FirebaseAppCheck.getInstance(firebaseApp).also {
            it.installAppCheckProviderFactory(PlayIntegrityAppCheckProviderFactory.getInstance())
        }
    }
    private val firebaseAuth by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        FirebaseAuth.getInstance(firebaseApp)
    }

    suspend fun generate(
        prompt: String,
        aspectRatio: String,
        resolution: String,
        onStatus: (String) -> Unit,
        existingOperationName: String? = null,
        onOperationCreated: (String) -> Unit = {},
    ): File {
        if (!NetworkStatus.isConnected(context)) {
            throw RetryableVeoException("لا يوجد اتصال بالإنترنت حالياً؛ سيُستأنف توليد الفيديو عند عودة الاتصال.")
        }
        require(prompt.isNotBlank()) { "اكتب وصف الفيديو المطلوب." }
        require(prompt.length <= MAX_PROMPT_LENGTH) { "يجب ألا يتجاوز وصف الفيديو 2000 حرف." }
        require(aspectRatio in setOf("16:9", "9:16")) { "نسبة أبعاد الفيديو غير مدعومة." }
        require(resolution in setOf("720p", "1080p")) {
            "يدعم Veo التوليد الأصلي بدقة 720p أو 1080p."
        }
        val baseUrl = BuildConfig.VEO_BACKEND_URL.trim().trimEnd('/')
        require(baseUrl.startsWith("https://") || isLocalDebugUrl(baseUrl)) {
            "لم يتم إعداد خادم Veo آمن لهذا الإصدار."
        }
        require(
            BuildConfig.FIREBASE_APP_ID.isNotBlank() &&
                BuildConfig.FIREBASE_API_KEY.isNotBlank() &&
                BuildConfig.FIREBASE_PROJECT_ID.isNotBlank(),
        ) { "ميزة Veo تحتاج إعداد Firebase App Check في إعدادات الإصدار." }

        val resumeOperationName = existingOperationName?.takeIf { isValidOperationName(it) }
        val operationName = resumeOperationName ?: withContext(Dispatchers.IO) {
            requestJson(
                "$baseUrl/v1/videos",
                JSONObject()
                    .put("prompt", prompt.trim())
                    .put("aspectRatio", aspectRatio)
                    .put("resolution", resolution)
                    .toString(),
            ).optString("name").takeIf(String::isNotBlank)
                ?: throw IllegalStateException("لم يُرجع خادم Veo رقم عملية الإنشاء.")
        }.also(onOperationCreated)

        onStatus("بدأ Veo إنشاء الفيديو. سيستمر العمل في الخلفية.")
        while (true) {
            delay(POLL_INTERVAL_MS)
            val operation = withContext(Dispatchers.IO) {
                requestJson("$baseUrl/v1/videos/status?name=${encode(operationName)}")
            }
            if (operation.has("error")) {
                throw IllegalStateException(operation.optString("error", "فشل إنشاء الفيديو في Veo."))
            }
            if (operation.optBoolean("done")) {
                onStatus("اكتمل التوليد. جارٍ تنزيل الفيديو إلى المكتبة…")
                return withContext(Dispatchers.IO) {
                    downloadVideo("$baseUrl/v1/videos/download?name=${encode(operationName)}")
                }
            }
            onStatus("لا يزال Veo ينشئ الفيديو…")
        }
    }

    private fun requestJson(url: String, body: String? = null): JSONObject {
        val connection = openConnection(url, body != null)
        try {
            connection.setRequestProperty("X-Firebase-AppCheck", appCheckToken(limitedUse = body != null))
            connection.setRequestProperty("Authorization", "Bearer ${firebaseAuthToken()}")
            if (body != null) {
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val response = readResponse(connection)
            return JSONObject(response)
        } finally {
            connection.disconnect()
        }
    }

    private fun downloadVideo(url: String): File {
        val connection = openConnection(url, false)
        val output = File.createTempFile("pixo-veo-", ".mp4", context.cacheDir)
        try {
            connection.setRequestProperty("X-Firebase-AppCheck", appCheckToken(limitedUse = true))
            connection.setRequestProperty("Authorization", "Bearer ${firebaseAuthToken()}")
            val responseCode = connection.responseCode
            if (responseCode !in 200..299) {
                val message = readError(connection)
                if (
                    responseCode == 408 || responseCode == 409 ||
                    responseCode == 429 || responseCode >= 500
                ) {
                    throw RetryableVeoException(
                        "تعذر تنزيل الفيديو مؤقتاً ($responseCode): $message",
                    )
                }
                throw IllegalStateException("تعذر تنزيل فيديو Veo ($responseCode): $message")
            }
            val contentType = connection.contentType?.substringBefore(';')?.trim()?.lowercase()
            if (contentType != "video/mp4") {
                throw IllegalStateException("أعاد خادم Veo نوع ملف غير متوقع؛ تم رفض التنزيل.")
            }
            val declaredLength = connection.contentLength.toLong()
            if (declaredLength > MAX_VIDEO_BYTES) {
                throw IllegalStateException("حجم فيديو Veo يتجاوز الحد المسموح.")
            }
            connection.inputStream.use { input ->
                output.outputStream().use { destination ->
                    val buffer = ByteArray(64 * 1024)
                    var totalBytes = 0L
                    while (true) {
                        val bytesRead = input.read(buffer)
                        if (bytesRead == -1) break
                        totalBytes += bytesRead
                        if (totalBytes > MAX_VIDEO_BYTES) {
                            throw IllegalStateException("حجم فيديو Veo يتجاوز الحد المسموح.")
                        }
                        destination.write(buffer, 0, bytesRead)
                    }
                }
            }
            if (output.length() == 0L) throw IllegalStateException("ملف الفيديو الناتج فارغ.")
            if (declaredLength >= 0 && output.length() != declaredLength) {
                throw IllegalStateException("اكتمل تنزيل فيديو Veo بحجم غير مطابق؛ أُلغيت العملية.")
            }
            return output
        } catch (exception: Exception) {
            output.delete()
            throw exception
        } finally {
            connection.disconnect()
        }
    }

    private fun openConnection(url: String, hasBody: Boolean): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = if (hasBody) "POST" else "GET"
            connectTimeout = 30_000
            readTimeout = if (url.contains("/download")) VIDEO_READ_TIMEOUT_MS else 60_000
            instanceFollowRedirects = false
            if (hasBody) doOutput = true
        }

    private fun readResponse(connection: HttpURLConnection): String {
        val code = connection.responseCode
        val response = if (code in 200..299) {
            connection.inputStream.use { it.readLimitedText(MAX_PROVIDER_JSON_BYTES) }
        } else {
            readError(connection)
        }
        if (code !in 200..299) {
            val message = runCatching { JSONObject(response).optString("error") }
                .getOrNull()
                .orEmpty()
                .ifBlank { response }
            if (code == 408 || code == 409 || code == 429 || code >= 500) {
                throw RetryableVeoException("فشل اتصال Veo مؤقتاً ($code): $message")
            }
            throw IllegalStateException("فشل طلب Veo ($code): $message")
        }
        return response
    }

    private fun readError(connection: HttpURLConnection): String =
        connection.errorStream?.use { it.readLimitedText(MAX_ERROR_BYTES) }.orEmpty()

    private fun java.io.InputStream.readLimitedText(maxBytes: Int): String {
        val buffer = ByteArray(8 * 1024)
        val output = ByteArrayOutputStream()
        var totalBytes = 0
        while (true) {
            val remaining = maxBytes + 1 - totalBytes
            if (remaining <= 0) throw IllegalStateException("استجابة خادم Veo أكبر من الحد المسموح.")
            val bytesRead = read(buffer, 0, minOf(buffer.size, remaining))
            if (bytesRead == -1) break
            output.write(buffer, 0, bytesRead)
            totalBytes += bytesRead
            if (totalBytes > maxBytes) {
                throw IllegalStateException("استجابة خادم Veo أكبر من الحد المسموح.")
            }
        }
        return output.toByteArray().toString(Charsets.UTF_8)
    }

    private fun firebaseAuthToken(): String {
        val auth = firebaseAuth
        return synchronized(auth) {
            val user = auth.currentUser ?: Tasks.await(
                auth.signInAnonymously(),
                APP_CHECK_TIMEOUT_SECONDS,
                TimeUnit.SECONDS,
            ).user ?: throw IllegalStateException("تعذر إنشاء هوية Veo المجهولة.")
            Tasks.await(
                user.getIdToken(false),
                APP_CHECK_TIMEOUT_SECONDS,
                TimeUnit.SECONDS,
            ).token?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("تعذر الحصول على رمز هوية Veo.")
        }
    }

    private fun appCheckToken(limitedUse: Boolean): String {
        val token = Tasks.await(
            if (limitedUse) firebaseAppCheck.getLimitedUseAppCheckToken()
            else firebaseAppCheck.getAppCheckToken(false),
            APP_CHECK_TIMEOUT_SECONDS,
            TimeUnit.SECONDS,
        ).token
        return token.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("تعذر الحصول على رمز التحقق من التطبيق.")
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun isValidOperationName(name: String): Boolean =
        Regex("""^(?:models/veo-3\.1-generate-preview/)?operations/[A-Za-z0-9_-]+$""")
            .matches(name)

    private fun isLocalDebugUrl(url: String): Boolean =
        BuildConfig.DEBUG &&
            (url.startsWith("http://localhost:") || url.startsWith("http://10.0.2.2:"))

    private companion object {
        const val FIREBASE_APP_NAME = "pixo-veo"
        const val APP_CHECK_TIMEOUT_SECONDS = 30L
        const val MAX_PROMPT_LENGTH = 2_000
        const val POLL_INTERVAL_MS = 10_000L
        const val VIDEO_READ_TIMEOUT_MS = 120_000
        const val MAX_PROVIDER_JSON_BYTES = 1024 * 1024
        const val MAX_ERROR_BYTES = 16 * 1024
        const val MAX_VIDEO_BYTES = 200L * 1024 * 1024
    }
}
