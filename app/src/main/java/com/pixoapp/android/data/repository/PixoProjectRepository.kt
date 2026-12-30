package com.pixoapp.android.data.repository

import android.content.Context
import java.io.File
import java.io.IOException
import org.json.JSONObject

data class PixoProject(
    val id: String,
    val title: String,
    val prompt: String,
    val aspectRatio: String,
    val tier: String,
    val category: String,
    val generatedContent: String,
    val updatedAt: Long,
)

class PixoProjectRepository(context: Context) {
    private val projectsDirectory = File(context.filesDir, "pixo_projects").apply {
        if (!exists() && !mkdirs()) {
            throw IOException("تعذر إنشاء مجلد المشاريع.")
        }
    }

    fun saveProject(
        id: String?,
        title: String,
        prompt: String,
        aspectRatio: String,
        tier: String,
        category: String,
        generatedContent: String,
        updatedAt: Long? = null,
    ): PixoProject {
        val projectId = id?.takeIf { it.isNotBlank() }?.also(::requireValidProjectId)
            ?: java.util.UUID.randomUUID().toString()
        val project = PixoProject(
            id = projectId,
            title = title.trim(),
            prompt = prompt.trim(),
            aspectRatio = aspectRatio,
            tier = tier,
            category = category,
            generatedContent = generatedContent,
            updatedAt = updatedAt ?: System.currentTimeMillis(),
        )
        val json = JSONObject()
            .put("id", project.id)
            .put("title", project.title)
            .put("prompt", project.prompt)
            .put("aspectRatio", project.aspectRatio)
            .put("tier", project.tier)
            .put("category", project.category)
            .put("generatedContent", project.generatedContent)
            .put("updatedAt", project.updatedAt)
        val target = projectFile(project.id)
        val temporary = File(projectsDirectory, "${project.id}.tmp")
        temporary.writeText(json.toString(), Charsets.UTF_8)
        if (!temporary.renameTo(target)) {
            temporary.delete()
            throw IOException("تعذر حفظ المشروع.")
        }
        return project
    }

    fun listProjects(): List<PixoProject> {
        val files = projectsDirectory.listFiles { file ->
            file.isFile && file.extension == "json"
        } ?: return emptyList()

        return files.mapNotNull { file ->
            try {
                val json = JSONObject(file.readText(Charsets.UTF_8))
                PixoProject(
                    id = json.optString("id", file.nameWithoutExtension),
                    title = json.optString("title"),
                    prompt = json.optString("prompt"),
                    aspectRatio = json.optString("aspectRatio"),
                    tier = json.optString("tier"),
                    category = json.optString("category", "عام"),
                    generatedContent = json.optString("generatedContent"),
                    updatedAt = json.optLong("updatedAt"),
                )
            } catch (exception: Exception) {
                null
            }
        }.sortedByDescending(PixoProject::updatedAt)
    }

    fun deleteProject(projectId: String): Boolean {
        if (!isValidProjectId(projectId)) return false
        return projectFile(projectId).delete()
    }

    private fun projectFile(projectId: String): File {
        requireValidProjectId(projectId)
        return File(projectsDirectory, "$projectId.json")
    }

    private fun requireValidProjectId(projectId: String) {
        require(isValidProjectId(projectId)) { "معرّف المشروع غير صالح." }
    }

    private fun isValidProjectId(projectId: String): Boolean =
        PROJECT_ID_PATTERN.matches(projectId)

    private companion object {
        val PROJECT_ID_PATTERN = Regex(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$",
        )
    }
}
