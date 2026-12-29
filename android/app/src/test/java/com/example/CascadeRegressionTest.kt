package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatThreadEntity
import com.example.data.local.ModelEntryEntity
import com.example.ui.screens.computeTopPickerModels
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CascadeRegressionTest {
    private lateinit var db: AppDatabase

    @Before fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries().build()
    }
    @After fun teardown() { db.close() }

    @Test fun savingAgentDoesNotWipePinnedModels() = runTest {
        val agent = AppDatabase.defaultAgentSeeds().first().copy(selectedModel = "m1")
        db.agentDao().upsert(agent)
        (1..6).forEach {
            db.modelEntryDao().upsert(ModelEntryEntity(agent.id, "m$it", "Other", inPicker = true))
        }
        // Settings Save / ping / chat-success all re-save the agent row.
        db.agentDao().upsert(agent.copy(selectedModel = "m2", lastActiveAt = 123L))
        val models = db.modelEntryDao().getByAgent(agent.id)
        assertEquals(6, models.size)
        assertEquals(6, models.count { it.inPicker })
        // Picker must show ALL selected models, not one / not capped at 4.
        val picker = computeTopPickerModels(agent.copy(selectedModel = "m2"), models)
        assertEquals(6, picker.size)
    }

    @Test fun updatingThreadDoesNotWipeMessages() = runTest {
        val thread = ChatThreadEntity("t1", "New chat", "main-agent", 1L, 1L)
        db.chatDao().upsertThread(thread)
        db.chatDao().insertMessage(ChatMessageEntity("u1", "t1", "USER", content = "hi", createdAt = 2L))
        db.chatDao().upsertThread(thread.copy(title = "hi", updatedAt = 3L))
        db.chatDao().insertMessage(ChatMessageEntity("a1", "t1", "AGENT", content = "hello", createdAt = 4L))
        db.chatDao().upsertThread(thread.copy(title = "hi", updatedAt = 5L))
        val msgs = db.chatDao().getMessages("t1")
        assertEquals(listOf("hi", "hello"), msgs.map { it.content })
    }
}
