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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.work.WorkManager
import com.pixoapp.android.BuildConfig
import com.pixoapp.android.R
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
        !connection.connected -> context.getString(R.string.network_no_connection)
        connection.downstreamKbps <= 0 -> context.getString(R.string.network_speed_unavailable)
        connection.downstreamKbps < 5_000 -> context.getString(R.string.network_weak)
        connection.downstreamKbps < 25_000 -> context.getString(R.string.network_medium)
        else -> context.getString(R.string.network_strong)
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
            stringResource(R.string.security_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.network_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(quality, style = MaterialTheme.typography.headlineSmall)
                LinearProgressIndicator(progress = { qualityProgress }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(if (connection.connected && connection.downstreamKbps > 0) stringResource(R.string.network_download, String.format("%.1f", downstreamMbps)) else "—")
                    Text(if (connection.connected && connection.upstreamKbps > 0) stringResource(R.string.network_upload, String.format("%.1f", connection.upstreamKbps / 1_000f)) else "—")
                }
                Text(
                    stringResource(R.string.network_estimates_note),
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
                Text(stringResource(R.string.speed_test_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    stringResource(R.string.speed_test_note),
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
                                    error = error.message ?: context.getString(R.string.speed_test_error),
                                )
                            }
                        }
                    },
                    enabled = !speedTest.running && BuildConfig.VEO_BACKEND_URL.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (speedTest.running) stringResource(R.string.speed_test_running) else stringResource(R.string.speed_test_start)) }
                when {
                    speedTest.downloadMbps != null && speedTest.uploadMbps != null ->
                        Text(stringResource(R.string.speed_test_result, speedTest.downloadMbps, speedTest.uploadMbps))
                    speedTest.error != null -> Text(speedTest.error ?: stringResource(R.string.speed_test_error), color = MaterialTheme.colorScheme.error)
                    BuildConfig.VEO_BACKEND_URL.isBlank() -> Text(stringResource(R.string.speed_test_unconfigured))
                }
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.backend_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                when {
                    !serviceHealth.checked -> Text(stringResource(R.string.backend_checking))
                    serviceHealth.available == true -> Text(stringResource(R.string.backend_available, serviceHealth.latencyMs ?: 0L))
                    BuildConfig.VEO_BACKEND_URL.isBlank() -> Text(stringResource(R.string.backend_unconfigured))
                    else -> Text(stringResource(R.string.backend_unreachable))
                }
                Text(
                    stringResource(R.string.backend_note),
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
                Text(stringResource(R.string.work_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                when {
                    backgroundWork.loading -> Text(stringResource(R.string.work_checking))
                    backgroundWork.active > 0 -> Text(stringResource(R.string.work_active, backgroundWork.active))
                    backgroundWork.failed > 0 -> Text(stringResource(R.string.work_failed, backgroundWork.failed))
                    else -> Text(stringResource(R.string.work_idle))
                }
                Text(
                    stringResource(R.string.work_note),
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
                Text(stringResource(R.string.security_layers_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                StatusLine(stringResource(R.string.security_veo_backend), BuildConfig.VEO_BACKEND_URL.isNotBlank())
                StatusLine(stringResource(R.string.security_firebase_app), BuildConfig.FIREBASE_APP_ID.isNotBlank())
                Text(
                    stringResource(R.string.security_local_only_note),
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
            if (configured) stringResource(R.string.status_configured) else stringResource(R.string.status_needs_setup),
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
        require(baseUrl.startsWith("https://")) { context.getString(R.string.speed_test_https_required) }
        val parsedBase = URL(baseUrl)
        require(
            parsedBase.protocol == "https" && parsedBase.host.isNotBlank() &&
                parsedBase.userInfo == null && parsedBase.ref == null && parsedBase.query == null &&
                (parsedBase.path.isEmpty() || parsedBase.path == "/"),
        ) {
            context.getString(R.string.speed_test_url_unsafe)
        }
        require(BuildConfig.FIREBASE_APP_ID.isNotBlank() &&
            BuildConfig.FIREBASE_API_KEY.isNotBlank() &&
            BuildConfig.FIREBASE_PROJECT_ID.isNotBlank()) { context.getString(R.string.speed_test_firebase_incomplete) }
        val options = FirebaseOptions.Builder()
            .setApplicationId(BuildConfig.FIREBASE_APP_ID)
            .setApiKey(BuildConfig.FIREBASE_API_KEY)
            .setProjectId(BuildConfig.FIREBASE_PROJECT_ID)
            .build()
        val app = synchronized(FirebaseApp::class.java) {
            FirebaseApp.getApps(context).firstOrNull { it.name == "pixo-veo" }
                ?: FirebaseApp.initializeApp(context, options, "pixo-veo")
                ?: throw IllegalStateException(context.getString(R.string.speed_test_firebase_init_failed))
        }
        val appCheck = PixoFirebaseAppCheck.getInstance(app)
        val auth = FirebaseAuth.getInstance(app)
        val user = auth.currentUser ?: Tasks.await(auth.signInAnonymously(), 30, TimeUnit.SECONDS).user
            ?: throw IllegalStateException(context.getString(R.string.speed_test_identity_failed))
        val authToken = Tasks.await(user.getIdToken(false), 30, TimeUnit.SECONDS).token
            ?.takeIf { it.isNotBlank() } ?: throw IllegalStateException(context.getString(R.string.speed_test_auth_token_failed))
        val payload = ByteArray(256 * 1024) { 0x50 }
        fun limitedUseToken(): String =
            Tasks.await(appCheck.getLimitedUseAppCheckToken(), 30, TimeUnit.SECONDS).token
                .takeIf { it.isNotBlank() } ?: throw IllegalStateException(context.getString(R.string.speed_test_appcheck_failed))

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
                context.getString(R.string.speed_test_download_http_failed, downloadConnection.responseCode)
            }
            require(downloadConnection.getHeaderFieldInt("Content-Length", -1) == payload.size) {
                context.getString(R.string.speed_test_download_size_mismatch)
            }
            downloadConnection.inputStream.use { input ->
                val output = ByteArrayOutputStream(payload.size)
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    require(output.size() <= payload.size) { context.getString(R.string.speed_test_download_overflow) }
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
                context.getString(R.string.speed_test_upload_http_failed, uploadConnection.responseCode)
            }
            val response = uploadConnection.inputStream.bufferedReader().use { it.readText() }
            require(response.contains("\"receivedBytes\":${payload.size}")) {
                context.getString(R.string.speed_test_upload_unconfirmed)
            }
        } finally {
            uploadConnection.disconnect()
        }
        val uploadElapsed = (System.nanoTime() - uploadStarted).coerceAtLeast(1)
        require(downloaded == payload.size) { context.getString(R.string.speed_test_download_unexpected) }
        SpeedTestSnapshot(
            downloadMbps = mbps(downloaded, downloadElapsed),
            uploadMbps = mbps(payload.size, uploadElapsed),
        )
    }
