package com.pixoapp.android.ui.screens

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.work.WorkManager
import com.pixoapp.android.BuildConfig
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.pixoapp.android.data.firebase.PixoFirebaseAppCheck
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import java.net.HttpURLConnection
import java.net.URL

private data class ConnectionSnapshot(
    val connected: Boolean = false,
    val downstreamKbps: Int = 0,
    val upstreamKbps: Int = 0,
)

private data class ServiceHealthSnapshot(
    val latencyMs: Long? = null,
    val available: Boolean? = null,
    val checked: Boolean = false,
)

private data class SpeedTestSnapshot(
    val running: Boolean = false,
    val downloadMbps: Double? = null,
    val uploadMbps: Double? = null,
    val error: String? = null,
)

private data class BackgroundWorkSnapshot(
    val active: Int = 0,
    val failed: Int = 0,
    val loading: Boolean = true,
)

@Composable
internal fun PixoSecurityAndHealthPanel() {
    val context = LocalContext.current
    var connection by remember { mutableStateOf(ConnectionSnapshot()) }
    var serviceHealth by remember { mutableStateOf(ServiceHealthSnapshot()) }
    var backgroundWork by remember { mutableStateOf(BackgroundWorkSnapshot()) }
    var speedTest by remember { mutableStateOf(SpeedTestSnapshot()) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(context) {
        while (true) {
            connection = readConnectionSnapshot(context)
            serviceHealth = measureBackendHealth(BuildConfig.VEO_BACKEND_URL)
            backgroundWork = readBackgroundWorkSnapshot(context)
            delay(15_000)
        }
    }

    val downstreamMbps = connection.downstreamKbps / 1_000f
    val quality = when {
        !connection.connected -> "لا يوجد اتصال موثّق بالإنترنت"
        connection.downstreamKbps <= 0 -> "متصل — السرعة غير متاحة"
        connection.downstreamKbps < 5_000 -> "ضعيف"
        connection.downstreamKbps < 25_000 -> "متوسط"
        else -> "قوي"
    }
    val qualityProgress = when {
        !connection.connected -> 0f
        connection.downstreamKbps <= 0 -> 0.15f
        connection.downstreamKbps < 5_000 -> 0.25f
        connection.downstreamKbps < 25_000 -> 0.6f
        else -> 1f
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Pixo Security & Health", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(
            "مراقبة الاتصال وأداء خدمات Pixo ومهام التطبيق محلياً على هذا الجهاز.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("قوة الإنترنت", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(quality, style = MaterialTheme.typography.headlineSmall)
                LinearProgressIndicator(progress = { qualityProgress }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("تنزيل: ${if (connection.connected && connection.downstreamKbps > 0) String.format("%.1f", downstreamMbps) + " Mbps" else "—"}")
                    Text("رفع: ${if (connection.connected && connection.upstreamKbps > 0) String.format("%.1f", connection.upstreamKbps / 1_000f) + " Mbps" else "—"}")
                }
                Text(
                    "مؤشرات السعة تقديرات Android؛ استخدم اختبار النقل الفعلي أعلاه لقياس التنزيل والرفع.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("اختبار سرعة الاتصال بخادم Pixo", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "يقيس النقل بين جهازك وخادم Pixo حتى 256 KiB في كل اتجاه؛ لا يمثل اختباراً عاماً لكل الإنترنت. يتطلب Firebase وApp Check، وبحد أقصى اختبارين في الدقيقة لكل مستخدم.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = {
                        scope.launch {
                            speedTest = SpeedTestSnapshot(running = true)
                            try {
                                speedTest = runAuthenticatedSpeedTest(context, BuildConfig.VEO_BACKEND_URL)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                speedTest = SpeedTestSnapshot(
                                    error = error.message ?: "تعذر إكمال اختبار السرعة.",
                                )
                            }
                        }
                    },
                    enabled = !speedTest.running && BuildConfig.VEO_BACKEND_URL.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (speedTest.running) "جارٍ قياس السرعة…" else "ابدأ اختبار السرعة") }
                when {
                    speedTest.downloadMbps != null && speedTest.uploadMbps != null ->
                        Text("التنزيل: %.2f Mbps  •  الرفع: %.2f Mbps".format(speedTest.downloadMbps, speedTest.uploadMbps))
                    speedTest.error != null -> Text(speedTest.error ?: "تعذر إكمال اختبار السرعة.", color = MaterialTheme.colorScheme.error)
                    BuildConfig.VEO_BACKEND_URL.isBlank() -> Text("اختبار السرعة غير متاح قبل إعداد عنوان الخادم.")
                }
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("استجابة خادم Pixo", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                when {
                    !serviceHealth.checked -> Text("جارٍ فحص الخادم…")
                    serviceHealth.available == true -> Text("الخادم متاح — زمن الاستجابة: ${serviceHealth.latencyMs} ms")
                    BuildConfig.VEO_BACKEND_URL.isBlank() -> Text("عنوان خادم Pixo غير مهيأ في هذا الإصدار.")
                    else -> Text("تعذّر الوصول إلى خادم Pixo؛ تحقق من الاتصال أو حالة الخدمة.")
                }
                Text(
                    "قياس HTTPS فعلي لنقطة /healthz، ويُحدّث كل 15 ثانية. لا يقيس سرعة مزوّد الإنترنت.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("أداء مهام Pixo", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                when {
                    backgroundWork.loading -> Text("جارٍ فحص المهام…")
                    backgroundWork.active > 0 -> Text("هناك ${backgroundWork.active} مهمة تعمل في الخلفية.")
                    backgroundWork.failed > 0 -> Text("لا توجد مهام نشطة؛ توجد ${backgroundWork.failed} مهمة فاشلة أخيرة.")
                    else -> Text("لا توجد مهام خلفية نشطة حالياً.")
                }
                Text(
                    "تُحدّث الحالة كل 15 ثانية، وتشمل توليد الفيديو وتصديره.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("تهيئة طبقات الحماية", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                StatusLine("اتصال خلفية Veo", BuildConfig.VEO_BACKEND_URL.isNotBlank())
                StatusLine("معرّف Firebase للتطبيق", BuildConfig.FIREBASE_APP_ID.isNotBlank())
                Text(
                    "هذه مؤشرات تهيئة محلية فقط؛ لا تثبت أن App Check يعمل أو أن الخدمة جاهزة للإنتاج.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun StatusLine(label: String, configured: Boolean) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(
            if (configured) "مهيأ" else "يحتاج إعداداً",
            color = if (configured) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

private fun readConnectionSnapshot(context: Context): ConnectionSnapshot {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val network = manager.activeNetwork ?: return ConnectionSnapshot()
    val capabilities = manager.getNetworkCapabilities(network) ?: return ConnectionSnapshot()
    val validated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    return ConnectionSnapshot(
        connected = validated,
        downstreamKbps = capabilities.linkDownstreamBandwidthKbps.coerceAtLeast(0),
        upstreamKbps = capabilities.linkUpstreamBandwidthKbps.coerceAtLeast(0),
    )
}

private suspend fun measureBackendHealth(baseUrl: String): ServiceHealthSnapshot =
    withContext(Dispatchers.IO) {
        if (baseUrl.isBlank()) return@withContext ServiceHealthSnapshot(checked = true)
        var connection: HttpURLConnection? = null
        try {
            val parsed = URL(baseUrl.trimEnd('/') + "/healthz")
            require(parsed.protocol == "https" && parsed.userInfo == null && parsed.ref == null)
            connection = (parsed.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 3_000
                readTimeout = 3_000
                instanceFollowRedirects = false
                useCaches = false
            }
            val startedAt = System.nanoTime()
            val statusCode = connection.responseCode
            val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
            ServiceHealthSnapshot(
                latencyMs = elapsedMs,
                available = statusCode == HttpURLConnection.HTTP_OK,
                checked = true,
            )
        } catch (_: Exception) {
            ServiceHealthSnapshot(available = false, checked = true)
        } finally {
            connection?.disconnect()
        }
    }

private suspend fun readBackgroundWorkSnapshot(context: Context): BackgroundWorkSnapshot =
    withContext(Dispatchers.IO) {
        try {
            val workManager = WorkManager.getInstance(context)
            val workInfos = listOf("pixo_veo_generation", "pixo_video_export")
                .flatMap { name -> workManager.getWorkInfosForUniqueWork(name).get() }
            BackgroundWorkSnapshot(
                active = workInfos.count { !it.state.isFinished },
                failed = workInfos.count { it.state == androidx.work.WorkInfo.State.FAILED },
                loading = false,
            )
        } catch (_: Exception) {
            BackgroundWorkSnapshot(loading = false)
        }
    }


private suspend fun runAuthenticatedSpeedTest(context: Context, baseUrl: String): SpeedTestSnapshot =
    withContext(Dispatchers.IO) {
        require(baseUrl.startsWith("https://")) { "اختبار السرعة يتطلب عنوان خادم HTTPS مهيأ." }
        val parsedBase = URL(baseUrl)
        require(
            parsedBase.protocol == "https" && parsedBase.host.isNotBlank() &&
                parsedBase.userInfo == null && parsedBase.ref == null && parsedBase.query == null &&
                (parsedBase.path.isEmpty() || parsedBase.path == "/"),
        ) {
            "عنوان خادم الاختبار غير آمن."
        }
        require(BuildConfig.FIREBASE_APP_ID.isNotBlank() &&
            BuildConfig.FIREBASE_API_KEY.isNotBlank() &&
            BuildConfig.FIREBASE_PROJECT_ID.isNotBlank()) { "إعداد Firebase غير مكتمل." }
        val options = FirebaseOptions.Builder()
            .setApplicationId(BuildConfig.FIREBASE_APP_ID)
            .setApiKey(BuildConfig.FIREBASE_API_KEY)
            .setProjectId(BuildConfig.FIREBASE_PROJECT_ID)
            .build()
        val app = synchronized(FirebaseApp::class.java) {
            FirebaseApp.getApps(context).firstOrNull { it.name == "pixo-veo" }
                ?: FirebaseApp.initializeApp(context, options, "pixo-veo")
                ?: throw IllegalStateException("تعذر تهيئة Firebase.")
        }
        val appCheck = PixoFirebaseAppCheck.getInstance(app)
        val auth = FirebaseAuth.getInstance(app)
        val user = auth.currentUser ?: Tasks.await(auth.signInAnonymously(), 30, TimeUnit.SECONDS).user
            ?: throw IllegalStateException("تعذر إنشاء هوية اختبار آمنة.")
        val authToken = Tasks.await(user.getIdToken(false), 30, TimeUnit.SECONDS).token
            ?.takeIf { it.isNotBlank() } ?: throw IllegalStateException("تعذر الحصول على رمز الهوية.")
        val payload = ByteArray(256 * 1024) { 0x50 }
        fun limitedUseToken(): String =
            Tasks.await(appCheck.getLimitedUseAppCheckToken(), 30, TimeUnit.SECONDS).token
                .takeIf { it.isNotBlank() } ?: throw IllegalStateException("تعذر التحقق من سلامة التطبيق.")

        fun open(path: String, method: String, token: String, body: ByteArray? = null): HttpURLConnection =
            (URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 10_000
                readTimeout = 15_000
                instanceFollowRedirects = false
                useCaches = false
                setRequestProperty("Authorization", "Bearer " + authToken)
                setRequestProperty("X-Firebase-AppCheck", token)
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/octet-stream")
                    setFixedLengthStreamingMode(body.size)
                }
            }
        fun mbps(bytes: Int, elapsedNanos: Long): Double =
            bytes * 8.0 * 1_000_000_000.0 / elapsedNanos / 1_000_000.0

        val downloadToken = limitedUseToken()
        val downloadStarted = System.nanoTime()
        val downloadConnection = open("/v1/diagnostics/download", "GET", downloadToken)
        val downloaded = try {
            check(downloadConnection.responseCode == HttpURLConnection.HTTP_OK) {
                "رفض خادم Pixo اختبار التنزيل (${downloadConnection.responseCode})."
            }
            require(downloadConnection.getHeaderFieldInt("Content-Length", -1) == payload.size) {
                "حجم اختبار التنزيل غير مطابق."
            }
            downloadConnection.inputStream.use { input ->
                val output = ByteArrayOutputStream(payload.size)
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    require(output.size() <= payload.size) { "تجاوز رد الاختبار الحجم المحدد." }
                }
                output.size()
            }
        } finally {
            downloadConnection.disconnect()
        }
        val downloadElapsed = (System.nanoTime() - downloadStarted).coerceAtLeast(1)

        val uploadToken = limitedUseToken()
        val uploadStarted = System.nanoTime()
        val uploadConnection = open("/v1/diagnostics/upload", "POST", uploadToken, payload)
        try {
            uploadConnection.outputStream.use { it.write(payload) }
            check(uploadConnection.responseCode == HttpURLConnection.HTTP_OK) {
                "رفض خادم Pixo اختبار الرفع (${uploadConnection.responseCode})."
            }
            val response = uploadConnection.inputStream.bufferedReader().use { it.readText() }
            require(response.contains("\"receivedBytes\":${payload.size}")) {
                "لم يؤكد الخادم استلام بيانات الاختبار كاملة."
            }
        } finally {
            uploadConnection.disconnect()
        }
        val uploadElapsed = (System.nanoTime() - uploadStarted).coerceAtLeast(1)
        require(downloaded == payload.size) { "اكتمل اختبار التنزيل بحجم غير متوقع." }
        SpeedTestSnapshot(
            downloadMbps = mbps(downloaded, downloadElapsed),
            uploadMbps = mbps(payload.size, uploadElapsed),
        )
    }
