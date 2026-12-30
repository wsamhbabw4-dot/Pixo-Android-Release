package com.pixoapp.android.data.backup

import android.app.Application
import com.pixoapp.android.data.repository.PixoProjectRepository
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PixoProjectBackupManagerTest {
    private lateinit var application: Application
    private lateinit var projectsDirectory: File

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
        projectsDirectory = File(application.filesDir, "pixo_projects")
        projectsDirectory.deleteRecursively()
    }

    @After
    fun tearDown() {
        projectsDirectory.deleteRecursively()
    }

    @Test
    fun exportAndRestorePreservesProjectFieldsAndTimestamp() {
        val originalTimestamp = 1_735_000_000_000L
        val originalRepository = PixoProjectRepository(application)
        val original = originalRepository.saveProject(
            id = "123e4567-e89b-12d3-a456-426614174000",
            title = "Pixo film",
            prompt = "A quiet opening",
            aspectRatio = "16:9",
            tier = "standard",
            category = "film",
            generatedContent = "scene one",
            updatedAt = originalTimestamp,
        )
        val archive = ByteArrayOutputStream()
        assertEquals(1, PixoProjectBackupManager(application).exportProjects(archive))

        projectsDirectory.deleteRecursively()
        val result = PixoProjectBackupManager(application).importProjects(
            ByteArrayInputStream(archive.toByteArray()),
        )

        assertEquals(1, result.imported)
        assertEquals(0, result.skippedExisting)
        val restored = PixoProjectRepository(application).listProjects().single()
        assertEquals(original.id, restored.id)
        assertEquals(original.title, restored.title)
        assertEquals(original.prompt, restored.prompt)
        assertEquals(original.aspectRatio, restored.aspectRatio)
        assertEquals(original.tier, restored.tier)
        assertEquals(original.category, restored.category)
        assertEquals(original.generatedContent, restored.generatedContent)
        assertEquals(originalTimestamp, restored.updatedAt)
    }

    @Test
    fun restoreSkipsExistingProjectWithoutOverwritingIt() {
        val id = "123e4567-e89b-12d3-a456-426614174000"
        val repository = PixoProjectRepository(application)
        repository.saveProject(id, "Local title", "Local prompt", "1:1", "basic", "image", "local")

        val result = PixoProjectBackupManager(application).importProjects(
            ByteArrayInputStream(archive(project(id, "Backup title")).toByteArray()),
        )

        assertEquals(0, result.imported)
        assertEquals(1, result.skippedExisting)
        assertEquals("Local title", repository.listProjects().single().title)
    }

    @Test
    fun restoreRejectsDuplicateIdsBeforeWritingAnyProject() {
        val duplicateId = "123e4567-e89b-12d3-a456-426614174000"
        val archive = archive(
            project(duplicateId, "First"),
            project(duplicateId, "Duplicate"),
        )

        assertThrows(IOException::class.java) {
            PixoProjectBackupManager(application).importProjects(ByteArrayInputStream(archive))
        }
        assertTrue(PixoProjectRepository(application).listProjects().isEmpty())
    }

    @Test
    fun restoreRollsBackProjectsWrittenBeforeAStorageFailure() {
        val firstId = "123e4567-e89b-12d3-a456-426614174000"
        val blockedId = "123e4567-e89b-12d3-a456-426614174001"
        val manager = PixoProjectBackupManager(application)
        File(projectsDirectory, "$blockedId.tmp").mkdirs()

        assertThrows(IOException::class.java) {
            manager.importProjects(
                ByteArrayInputStream(archive(project(firstId, "First"), project(blockedId, "Blocked"))),
            )
        }
        assertTrue(PixoProjectRepository(application).listProjects().isEmpty())
    }

    private fun project(id: String, title: String): JSONObject = JSONObject()
        .put("id", id)
        .put("title", title)
        .put("prompt", "Prompt")
        .put("aspectRatio", "16:9")
        .put("tier", "standard")
        .put("category", "film")
        .put("generatedContent", "content")
        .put("updatedAt", 1_735_000_000_000L)

    private fun archive(vararg projects: JSONObject): ByteArray =
        JSONObject()
            .put("format", "pixo-project-backup")
            .put("version", 1)
            .put("createdAt", System.currentTimeMillis())
            .put("projects", JSONArray().apply { projects.forEach { put(it) } })
            .toString()
            .toByteArray(Charsets.UTF_8)
}
