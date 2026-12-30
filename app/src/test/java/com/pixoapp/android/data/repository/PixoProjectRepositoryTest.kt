package com.pixoapp.android.data.repository

import android.app.Application
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
class PixoProjectRepositoryTest {
    private lateinit var application: Application
    private lateinit var projectsDirectory: File
    private lateinit var repository: PixoProjectRepository

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
        projectsDirectory = File(application.filesDir, "pixo_projects")
        projectsDirectory.deleteRecursively()
        repository = PixoProjectRepository(application)
    }

    @After
    fun tearDown() {
        projectsDirectory.deleteRecursively()
    }

    @Test
    fun saveProjectCreatesUuidAndTrimsUserText() {
        val saved = repository.saveProject(
            id = null,
            title = "  My film  ",
            prompt = "  A quiet opening scene  ",
            aspectRatio = "16:9",
            tier = "standard",
            category = "film",
            generatedContent = "scene-1",
        )

        assertTrue(saved.id.matches(
            Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"),
        ))
        assertEquals("My film", saved.title)
        assertEquals("A quiet opening scene", saved.prompt)
        assertEquals(saved, repository.listProjects().single())
    }

    @Test
    fun savingExistingIdUpdatesRatherThanDuplicatesProject() {
        val original = repository.saveProject(
            null, "First title", "Prompt", "16:9", "standard", "film", "draft",
        )

        val updated = repository.saveProject(
            original.id, "Updated title", "New prompt", "9:16", "pro", "short", "final",
        )

        assertEquals(original.id, updated.id)
        assertEquals(1, repository.listProjects().size)
        assertEquals("Updated title", repository.listProjects().single().title)
        assertEquals("final", repository.listProjects().single().generatedContent)
    }

    @Test
    fun saveProjectRejectsPathLikeProjectIds() {
        assertThrows(IllegalArgumentException::class.java) {
            repository.saveProject(
                "../outside",
                "Title",
                "Prompt",
                "16:9",
                "standard",
                "film",
                "",
            )
        }
        assertTrue(repository.listProjects().isEmpty())
    }

    @Test
    fun deleteProjectRejectsInvalidIdsAndDeletesValidProject() {
        val saved = repository.saveProject(
            null, "Title", "Prompt", "16:9", "standard", "film", "",
        )

        assertFalse(repository.deleteProject("../outside"))
        assertNotNull(repository.listProjects().singleOrNull())
        assertTrue(repository.deleteProject(saved.id))
        assertFalse(repository.deleteProject(saved.id))
        assertTrue(repository.listProjects().isEmpty())
    }

    @Test
    fun listProjectsSkipsCorruptProjectFiles() {
        projectsDirectory.mkdirs()
        File(projectsDirectory, "corrupt.json").writeText("{not-json")

        assertTrue(repository.listProjects().isEmpty())
    }
}
