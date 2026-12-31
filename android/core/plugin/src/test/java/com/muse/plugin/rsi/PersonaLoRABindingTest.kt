// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PersonaLoRABindingTest — 记忆 4.2:人格培育 / LoRA / 用户模型按人格作用域绑定

package com.muse.plugin.rsi

import com.muse.plugin.FeedbackBatch
import com.muse.plugin.LoRATrainRequest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PersonaLoRABindingTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun newRepo() = LoRARepository(tmp.newFolder())

    private fun trainRequest(personaId: String?, outputDir: File) = LoRATrainRequest(
        baseModelId = "qwen35-0.8b",
        feedback = FeedbackBatch(sessionId = "s1", userId = "u1", entries = emptyList()),
        outputDir = outputDir.absolutePath,
        personaId = personaId,
    )

    @Test
    fun `trainLoRA registers adapter under persona scope`() = runBlocking {
        val repo = newRepo()
        val service = LoRAService(repo)
        val outDir = tmp.newFolder()

        val work = service.trainLoRA(trainRequest("persona-WORK", outDir))
        service.trainLoRA(trainRequest("persona-LIFE", outDir))

        val workAdapters = service.listAdaptersForPersona("persona-WORK")
        assertEquals(1, workAdapters.size)
        assertEquals("persona-WORK", workAdapters[0].personaId)
        assertEquals(work.loraFile, workAdapters[0].file)
    }

    @Test
    fun `selectAdapterForPersona keeps active adapters isolated per persona`() = runBlocking {
        val repo = newRepo()
        val service = LoRAService(repo)
        val outDir = tmp.newFolder()
        service.trainLoRA(trainRequest("persona-WORK", outDir))
        service.trainLoRA(trainRequest("persona-LIFE", outDir))
        val workName = service.listAdaptersForPersona("persona-WORK")[0].name
        val lifeName = service.listAdaptersForPersona("persona-LIFE")[0].name

        service.selectAdapterForPersona(workName, "persona-WORK")
        service.selectAdapterForPersona(lifeName, "persona-LIFE")

        assertEquals(workName, service.currentAdapterFor("persona-WORK")?.name)
        assertEquals(lifeName, service.currentAdapterFor("persona-LIFE")?.name)
        assertNull(service.currentAdapterFor("persona-PRIVATE"))
    }

    @Test
    fun `bound adapter cannot be activated for another persona`() = runBlocking {
        val repo = newRepo()
        val service = LoRAService(repo)
        val outDir = tmp.newFolder()
        service.trainLoRA(trainRequest("persona-WORK", outDir))
        val workName = service.listAdaptersForPersona("persona-WORK")[0].name

        var denied = false
        try {
            service.selectAdapterForPersona(workName, "persona-LIFE")
        } catch (e: IllegalArgumentException) {
            denied = true
        }
        assertTrue("adapter bound to WORK must not activate for LIFE", denied)
    }

    @Test
    fun `bindAdapterToPersona scopes an unbound adapter`() = runBlocking {
        val repo = newRepo()
        val service = LoRAService(repo)
        val outDir = tmp.newFolder()
        service.trainLoRA(trainRequest(null, outDir))
        val name = service.listAdaptersForPersona("persona-MASTER")[0].name

        val bound = service.bindAdapterToPersona(name, "persona-MASTER")

        assertEquals("persona-MASTER", bound.personaId)
        assertTrue(service.listAdaptersForPersona("persona-WORK").none { it.name == name })
        service.selectAdapterForPersona(name, "persona-MASTER")
        assertEquals(name, service.currentAdapterFor("persona-MASTER")?.name)
    }

    @Test
    fun `deleting adapter clears persona activation`() = runBlocking {
        val repo = newRepo()
        val service = LoRAService(repo)
        val outDir = tmp.newFolder()
        service.trainLoRA(trainRequest("persona-WORK", outDir))
        val info = service.listAdaptersForPersona("persona-WORK")[0]
        service.selectAdapterForPersona(info.name, "persona-WORK")

        val deleted = repo.deleteByFile(info.file)

        assertTrue(deleted)
        assertNull(service.currentAdapterFor("persona-WORK"))
    }

    @Test
    fun `bindAdapterToPersona rejects rebinding an adapter already bound to another persona`() = runBlocking {
        val repo = newRepo()
        val service = LoRAService(repo)
        val outDir = tmp.newFolder()
        service.trainLoRA(trainRequest("persona-WORK", outDir))
        val name = service.listAdaptersForPersona("persona-WORK")[0].name

        var denied = false
        try {
            service.bindAdapterToPersona(name, "persona-LIFE")
        } catch (e: IllegalArgumentException) {
            denied = true
        }
        assertTrue("bound adapter must not be silently rebound", denied)
    }

    @Test
    fun `register beyond maxAdapters deletes evicted file and clears activation`() = runBlocking {
        val repo = LoRARepository(tmp.newFolder(), maxAdapters = 1)
        val service = LoRAService(repo)
        val outDir = tmp.newFolder()
        service.trainLoRA(trainRequest("persona-WORK", outDir))
        val first = service.listAdaptersForPersona("persona-WORK")[0]
        service.selectAdapterForPersona(first.name, "persona-WORK")

        service.trainLoRA(trainRequest("persona-WORK", outDir))

        assertEquals(1, repo.listAll().size)
        assertTrue("evicted lora file should be deleted", !File(first.file).exists())
        assertNull(service.currentAdapterFor("persona-WORK"))
    }

    @Test
    fun `UserModelManager binds user models to persona`() = runBlocking {
        val dir = tmp.newFolder()
        val manager = UserModelManager(context = null, userImportsDirOverride = dir)
        val src = File(dir, "adapter.bin").apply { writeBytes(ByteArray(16) { 1 }) }
        val model = manager.importFile(src, ImportSource.FILE_PICKER)

        assertTrue(manager.bindToPersona(model.id, "persona-LIFE"))

        assertEquals(1, manager.listForPersona("persona-LIFE").size)
        assertTrue(manager.listForPersona("persona-WORK").isEmpty())

        // 2026-12-24:已绑定 LIFE 后不允许静默改绑 WORK
        assertTrue(!manager.bindToPersona(model.id, "persona-WORK"))
        assertEquals("persona-LIFE", manager.listForPersona("persona-LIFE")[0].personaId)
    }
}
