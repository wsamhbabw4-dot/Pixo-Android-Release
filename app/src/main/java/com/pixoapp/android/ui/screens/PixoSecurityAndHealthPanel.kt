package com.pixoapp.android.ui.screens

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.work.WorkManager
import com.pixoapp.android.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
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
                    "سرعات التنزيل والرفع تقديرات Android لسعة الشبكة وليست اختبار نقل بيانات فعلياً.",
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
