package com.pixoapp.android.data.model

import com.pixoapp.android.R

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

class ThreeDModelRepository(context: Context) {
    private val appContext = context.applicationContext
    private val modelsDirectory = File(appContext.filesDir, "pixo_3d_models").apply {
        if (!exists() && !mkdirs()) {
            throw IOException(appContext.getString(R.string.model_dir_error))
        }
    }

    fun listModels(): List<File> =
        modelsDirectory.listFiles { file ->
            file.isFile && file.extension.equals("glb", ignoreCase = true)
        }?.sortedByDescending(File::lastModified).orEmpty()

    fun importModel(uri: Uri): File {
        val displayName = queryDisplayName(appContext.contentResolver, uri)
        if (!displayName.endsWith(".glb", ignoreCase = true)) {
            throw IllegalArgumentException(appContext.getString(R.string.glb_binary_required))
        }
        val safeName = displayName
            .substringBeforeLast('.')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .take(48)
            .ifBlank { "model" }
        val destination = File(modelsDirectory, "$safeName-${UUID.randomUUID()}.glb")
        val temporary = File(modelsDirectory, "${UUID.randomUUID()}.tmp")
        try {
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var totalBytes = 0L
                    while (true) {
                        val bytesRead = input.read(buffer)
                        if (bytesRead == -1) break
                        totalBytes += bytesRead
                        if (totalBytes > MAX_MODEL_BYTES) {
                            throw IOException(appContext.getString(R.string.glb_too_large))
                        }
                        output.write(buffer, 0, bytesRead)
                    }
                }
            } ?: throw IOException(appContext.getString(R.string.glb_open_failed))
            if (temporary.length() !in 1..MAX_MODEL_BYTES) {
                throw IOException(appContext.getString(R.string.glb_invalid_size))
            }
            ensureValidGlb(temporary)
            if (!temporary.renameTo(destination)) {
                throw IOException(appContext.getString(R.string.model_save_failed))
            }
            return destination
        } finally {
            temporary.delete()
        }
    }

    fun modelForGeneratedFile(file: File): File {
        if (file.parentFile?.canonicalFile != modelsDirectory.canonicalFile ||
            !file.isFile || file.extension != "glb" || file.length() !in 1..MAX_MODEL_BYTES
        ) {
            throw IOException(appContext.getString(R.string.generated_model_invalid))
        }
        ensureValidGlb(file)
        return file
    }

    fun ensureValidGlb(file: File) {
        val (magic, version, declaredLength) = DataInputStream(FileInputStream(file)).use { input ->
            val header = ByteArray(GLB_HEADER_SIZE)
            input.readFully(header)
            val buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            Triple(buffer.int, buffer.int, buffer.int.toLong())
        }
        if (
            magic != GLB_MAGIC ||
            version != GLB_VERSION ||
            declaredLength != file.length()
        ) {
            throw IOException(appContext.getString(R.string.glb_version_invalid))
        }
    }

    private fun queryDisplayName(resolver: ContentResolver, uri: Uri): String {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column >= 0) return cursor.getString(column)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "model.glb"
    }

    companion object {
        const val MAX_MODEL_BYTES = 100L * 1024L * 1024L
        private const val GLB_HEADER_SIZE = 12
        private const val GLB_MAGIC = 0x46546C67
        private const val GLB_VERSION = 2
    }
}
