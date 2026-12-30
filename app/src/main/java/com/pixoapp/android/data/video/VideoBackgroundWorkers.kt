package com.pixoapp.android.data.video

import com.pixoapp.android.R

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.media3.common.util.UnstableApi
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

private object VideoWorkerState {
    const val PREFERENCES = "pixo_background_work"

    fun veoOperationKey(workId: String) = "veo_operation_$workId"
    fun veoVideoKey(workId: String) = "veo_video_$workId"
    fun exportVideoKey(workId: String) = "export_video_$workId"
}

class VeoGenerationWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val preferences = applicationContext.getSharedPreferences(
            VideoWorkerState.PREFERENCES,
            Context.MODE_PRIVATE,
        )
        val videoKey = VideoWorkerState.veoVideoKey(id.toString())
        val operationKey = VideoWorkerState.veoOperationKey(id.toString())
        val savedVideoUri = preferences.getString(videoKey, null)?.let { Uri.parse(it) }
        if (savedVideoUri != null) {
            val durationMs = withContext(Dispatchers.IO) {
                VideoEditorRepository(applicationContext).durationMs(savedVideoUri)
            }
            return Result.success(
                workDataOf(KEY_VIDEO_URI to savedVideoUri.toString(), KEY_DURATION_MS to durationMs),
            )
        }
        val prompt = inputData.getString(KEY_PROMPT)
            ?: return Result.failure(workDataOf(KEY_ERROR to applicationContext.getString(R.string.veo_worker_prompt_missing)))
        val aspectRatio = inputData.getString(KEY_ASPECT_RATIO) ?: "16:9"
        val resolution = inputData.getString(KEY_RESOLUTION) ?: "720p"
        val repository = VideoEditorRepository(applicationContext)
        val generator = VeoVideoGenerator(applicationContext)
        var generatedFile: java.io.File? = null

        return try {
            setForeground(foregroundInfo(applicationContext.getString(R.string.veo_worker_start), GENERATION_NOTIFICATION_ID))
            generatedFile = generator.generate(
                prompt = prompt,
                aspectRatio = aspectRatio,
                resolution = resolution,
                onStatus = { status ->
                    setForegroundAsync(foregroundInfo(status, GENERATION_NOTIFICATION_ID))
                    setProgressAsync(workDataOf(KEY_STATUS to status))
                },
                existingOperationName = preferences.getString(operationKey, null),
                onOperationCreated = { operationName ->
                    if (!preferences.edit().putString(operationKey, operationName).commit()) {
                        throw IOException(applicationContext.getString(R.string.veo_worker_save_operation))
                    }
                },
            )
            val completedFile = checkNotNull(generatedFile)
            val videoUri = withContext(Dispatchers.IO) {
                repository.saveToLibrary(completedFile)
            }
            // Persist the library URI immediately so a retry after process death
            // does not create a duplicate video for an already-saved Veo result.
            if (!preferences.edit().putString(videoKey, videoUri.toString()).commit()) {
                throw IOException(applicationContext.getString(R.string.veo_worker_save_state))
            }
            val durationMs = withContext(Dispatchers.IO) { repository.durationMs(videoUri) }
            VideoExportNotifier.show(
                applicationContext,
                applicationContext.getString(R.string.veo_notification_complete_title),
                applicationContext.getString(R.string.veo_notification_complete_body),
            )
            Result.success(
                workDataOf(
                    KEY_VIDEO_URI to videoUri.toString(),
                    KEY_DURATION_MS to durationMs,
                ),
            )
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: IOException) {
            val message = exception.message ?: applicationContext.getString(R.string.veo_worker_connection_failed)
            if (preferences.contains(operationKey)) {
                setProgress(workDataOf(KEY_STATUS to applicationContext.getString(R.string.veo_worker_disconnected)))
                VideoExportNotifier.show(
                    applicationContext,
                    applicationContext.getString(R.string.veo_notification_resume_title),
                    applicationContext.getString(R.string.veo_notification_resume_body),
                )
                return Result.retry()
            }
            if (runAttemptCount < MAX_RETRIES) {
                setProgress(workDataOf(KEY_STATUS to applicationContext.getString(R.string.veo_worker_reconnect)))
                VideoExportNotifier.show(
                    applicationContext,
                    applicationContext.getString(R.string.veo_notification_resume_title),
                    applicationContext.getString(R.string.veo_notification_retry_body),
                )
                return Result.retry()
            }
            VideoExportNotifier.show(applicationContext, applicationContext.getString(R.string.veo_notification_failed_title), message)
            Result.failure(workDataOf(KEY_ERROR to message.take(MAX_ERROR_LENGTH)))
        } catch (exception: Exception) {
            val message = exception.message ?: applicationContext.getString(R.string.video_generation_failed)
            VideoExportNotifier.show(applicationContext, applicationContext.getString(R.string.veo_notification_failed_title), message)
            Result.failure(workDataOf(KEY_ERROR to message.take(MAX_ERROR_LENGTH)))
        } finally {
            generatedFile?.delete()
        }
    }

    private fun foregroundInfo(message: String, notificationId: Int): ForegroundInfo {
        val notification = VideoExportNotifier.ongoingNotification(
            applicationContext,
            applicationContext.getString(R.string.veo_notification_channel),
            message,
        )
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            ForegroundInfo(
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    companion object {
        const val KEY_PROMPT = "veo_prompt"
        const val KEY_ASPECT_RATIO = "aspect_ratio"
        const val KEY_RESOLUTION = "resolution"
        const val KEY_VIDEO_URI = "video_uri"
        const val KEY_DURATION_MS = "duration_ms"
        const val KEY_STATUS = "status"
        const val KEY_ERROR = "error"
        const val GENERATION_NOTIFICATION_ID = 4102
        private const val MAX_RETRIES = 3
        private const val MAX_ERROR_LENGTH = 2_000
    }
}

class VideoExportWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    @UnstableApi
    override suspend fun doWork(): Result {
        val preferences = applicationContext.getSharedPreferences(
            VideoWorkerState.PREFERENCES,
            Context.MODE_PRIVATE,
        )
        val resultKey = VideoWorkerState.exportVideoKey(id.toString())
        val savedUri = preferences.getString(resultKey, null)?.let { Uri.parse(it) }
        if (savedUri != null) {
            return Result.success(workDataOf(KEY_EXPORTED_URI to savedUri.toString()))
        }
        val source = inputData.getString(KEY_SOURCE)
            ?.let { Uri.parse(it) }
            ?: return Result.failure(workDataOf(KEY_ERROR to applicationContext.getString(R.string.export_worker_file_missing)))
        val music = inputData.getString(KEY_MUSIC)?.let { Uri.parse(it) }
        return try {
            setForeground(foregroundInfo(applicationContext.getString(R.string.export_worker_start)))
            setProgress(workDataOf(KEY_STATUS to applicationContext.getString(R.string.export_worker_status)))
            val repository = VideoEditorRepository(applicationContext)
            val renderer = LayeredVideoRenderer(applicationContext, repository)
            val result = renderer.render(
                source = source,
                startMs = inputData.getLong(KEY_START_MS, 0),
                endMs = inputData.getLong(KEY_END_MS, 0),
                music = music,
                titleText = inputData.getString(KEY_TITLE).orEmpty(),
                resolution = inputData.getString(KEY_RESOLUTION) ?: "720p",
                aspectRatio = inputData.getString(KEY_ASPECT_RATIO) ?: "9:16",
            )
            if (!preferences.edit().putString(resultKey, result.toString()).commit()) {
                throw IOException(applicationContext.getString(R.string.export_worker_save_state))
            }
            VideoExportNotifier.show(
                applicationContext,
                applicationContext.getString(R.string.export_notification_done_title),
                applicationContext.getString(R.string.export_notification_done_body),
            )
            Result.success(workDataOf(KEY_EXPORTED_URI to result.toString()))
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: IOException) {
            val message = exception.message ?: applicationContext.getString(R.string.export_worker_disconnected)
            if (runAttemptCount < MAX_RETRIES) {
                setProgress(workDataOf(KEY_STATUS to applicationContext.getString(R.string.export_worker_retry)))
                VideoExportNotifier.show(
                    applicationContext,
                    applicationContext.getString(R.string.export_notification_resume_title),
                    applicationContext.getString(R.string.export_notification_resume_body),
                )
                return Result.retry()
            }
            VideoExportNotifier.show(applicationContext, applicationContext.getString(R.string.export_notification_failed_title), message)
            Result.failure(workDataOf(KEY_ERROR to message.take(MAX_ERROR_LENGTH)))
        } catch (exception: Exception) {
            val message = exception.message ?: applicationContext.getString(R.string.export_worker_disconnected)
            VideoExportNotifier.show(applicationContext, applicationContext.getString(R.string.export_notification_failed_title), message)
            Result.failure(workDataOf(KEY_ERROR to message.take(MAX_ERROR_LENGTH)))
        }
    }

    private fun foregroundInfo(message: String): ForegroundInfo {
        val notification = VideoExportNotifier.ongoingNotification(
            applicationContext,
            applicationContext.getString(R.string.export_notification_channel),
            message,
        )
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            ForegroundInfo(
                EXPORT_NOTIFICATION_ID,
                notification,
                if (android.os.Build.VERSION.SDK_INT >= 35) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
                } else {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                },
            )
        } else {
            ForegroundInfo(EXPORT_NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val KEY_SOURCE = "source_uri"
        const val KEY_MUSIC = "music_uri"
        const val KEY_START_MS = "start_ms"
        const val KEY_END_MS = "end_ms"
        const val KEY_TITLE = "title_text"
        const val KEY_RESOLUTION = "export_resolution"
        const val KEY_ASPECT_RATIO = "export_aspect_ratio"
        const val KEY_EXPORTED_URI = "exported_uri"
        const val KEY_STATUS = "status"
        const val KEY_ERROR = "error"
        const val EXPORT_NOTIFICATION_ID = 4103
        private const val MAX_RETRIES = 3
        private const val MAX_ERROR_LENGTH = 2_000
    }
}
