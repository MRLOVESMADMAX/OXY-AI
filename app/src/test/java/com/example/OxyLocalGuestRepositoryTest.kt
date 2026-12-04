package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.OxyLocalGuestRepository
import com.example.data.model.OxyToolMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OxyLocalGuestRepositoryTest {

    private lateinit var context: Context
    private lateinit var repo: OxyLocalGuestRepository

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "oxy_guest_store.json").delete()
        repo = OxyLocalGuestRepository(context)
    }

    @Test
    fun editAndDeleteTurnsPlusExportImportRoundTripWorkCleanly() = runBlocking {
        val convId = repo.createConversation("16K Local Test", "builtin_oxy_core", "Hi").getOrThrow()
        val u1 = repo.addMessage(convId, "user", "First question", OxyToolMode.AUTO, "OXY On-Device").getOrThrow()
        val a1 = repo.addMessage(convId, "assistant", "First reply", OxyToolMode.AUTO, "OXY On-Device").getOrThrow()
        repo.addMemory("Use 16K context", "Preference").getOrThrow()

        repo.updateMessageContent(convId, u1, "Updated question").getOrThrow()
        repo.deleteMessages(convId, listOf(a1)).getOrThrow()

        val msgsAfterEdit = repo.observeMessages(convId).first()
        assertEquals(1, msgsAfterEdit.size)
        assertEquals("Updated question", msgsAfterEdit.first().content)

        val backupJson = repo.exportWorkspaceJson().getOrThrow()
        assertTrue(backupJson.contains("16K Local Test"))
        assertTrue(backupJson.contains("Use 16K context"))

        repo.clearAllConversations().getOrThrow()
        assertTrue(repo.observeConversations().first().isEmpty())

        val importedCount = repo.importWorkspaceJson(backupJson).getOrThrow()
        assertTrue(importedCount >= 1)
        val restoredConvs = repo.observeConversations().first()
        assertEquals(1, restoredConvs.size)
        assertEquals("16K Local Test", restoredConvs.first().title)
    }
}
