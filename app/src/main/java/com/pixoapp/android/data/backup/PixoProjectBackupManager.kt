package com.pixoapp.android.data.backup

import android.content.Context
import com.pixoapp.android.data.repository.PixoProject
import com.pixoapp.android.data.repository.PixoProjectRepository
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Portable, versioned backup for Pixo project metadata.
 *
 * The archive contains project JSON only. It deliberately excludes credentials,
 * provider API keys, app-private media, and other application data.
 *
 * The caller owns the input/output streams and is responsible for closing them.
 */
class PixoProjectBackupManager(context: Context) {
    private val repository = PixoProjectRepository(context)

    fun exportProjects(output: OutputStream): Int {
        val projects = repository.listProjects()
        val archive = JSONObject()
            .put("format", FORMAT_NAME)
            .put("version", FORMAT_VERSION)
            .put("createdAt", System.currentTimeMillis())
            .put("projects", JSONArray().apply {
                projects.forEach { put(it.toBackupJson()) }
            })
        val bytes = archive.toString().toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_BACKUP_BYTES) {
            throw IOException("حجم النسخة الاحتياطية يتجاوز الحد المسموح.")
        }
        output.write(bytes)
        output.flush()
        return projects.size
    }

    /**
     * Imports only new project IDs. Existing projects are never overwritten.
     * The entire archive is validated before the first project is written.
     */
    fun importProjects(input: InputStream): ImportResult {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            if (total > MAX_BACKUP_BYTES) {
                throw IOException("ملف النسخة الاحتياطية أكبر من الحد المسموح.")
            }
            output.write(buffer, 0, count)
        }
        val bytes = output.toByteArray()

        val archive = try {
            JSONObject(bytes.toString(Charsets.UTF_8))
        } catch (exception: JSONException) {
            throw IOException("ملف النسخة الاحتياطية غير صالح.", exception)
        }
        if (archive.optString("format") != FORMAT_NAME ||
            archive.optInt("version", -1) != FORMAT_VERSION
        ) {
            throw IOException("تنسيق النسخة الاحتياطية غير مدعوم.")
        }

        val array = archive.optJSONArray("projects")
            ?: throw IOException("لا تحتوي النسخة الاحتياطية على قائمة مشاريع.")
        val validated = ArrayList<PixoProject>(array.length())
        val seenIds = HashSet<String>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index)
                ?: throw IOException("تحتوي النسخة الاحتياطية على سجل مشروع غير صالح.")
            val project = item.toProjectOrNull()
                ?: throw IOException("تحتوي النسخة الاحتياطية على بيانات مشروع ناقصة أو غير صالحة.")
            if (!seenIds.add(project.id)) {
                throw IOException("تحتوي النسخة الاحتياطية على معرّفات مشاريع مكررة.")
            }
            validated += project
        }

        val existingIds = repository.listProjects().mapTo(HashSet(), PixoProject::id)
        var imported = 0
        var skipped = 0
        val importedIds = ArrayList<String>()
        try {
            validated.forEach { project ->
                if (project.id in existingIds) {
                    skipped++
                } else {
                    repository.saveProject(
                        id = project.id,
                        title = project.title,
                        prompt = project.prompt,
                        aspectRatio = project.aspectRatio,
                        tier = project.tier,
                        category = project.category,
                        generatedContent = project.generatedContent,
                        updatedAt = project.updatedAt,
                    )
                    importedIds += project.id
                    imported++
                }
            }
        } catch (exception: Exception) {
            // Best-effort rollback prevents a failed import from leaving a partial set.
            importedIds.forEach(repository::deleteProject)
            throw IOException("تعذرت استعادة جميع المشاريع؛ أُلغيت الملفات التي أُضيفت خلال هذه المحاولة.", exception)
        }
        return ImportResult(imported = imported, skippedExisting = skipped)
    }

    private fun PixoProject.toBackupJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("title", title)
        .put("prompt", prompt)
        .put("aspectRatio", aspectRatio)
        .put("tier", tier)
        .put("category", category)
        .put("generatedContent", generatedContent)
        .put("updatedAt", updatedAt)

    private fun JSONObject.toProjectOrNull(): PixoProject? {
        val id = optString("id")
        if (!PROJECT_ID.matches(id)) return null
        if (!has("title") || !has("prompt") || !has("aspectRatio") ||
            !has("tier") || !has("category") || !has("generatedContent")
        ) return null
        return PixoProject(
            id = id,
            title = optString("title"),
            prompt = optString("prompt"),
            aspectRatio = optString("aspectRatio"),
            tier = optString("tier"),
            category = optString("category"),
            generatedContent = optString("generatedContent"),
            updatedAt = optLong("updatedAt"),
        )
    }

    data class ImportResult(val imported: Int, val skippedExisting: Int)

    private companion object {
        const val FORMAT_NAME = "pixo-project-backup"
        const val FORMAT_VERSION = 1
        const val MAX_BACKUP_BYTES = 50 * 1024 * 1024
        val PROJECT_ID = Regex(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$",
        )
    }
}
