package me.rerere.rikkahub.data.db.fts

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDateTime
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.db.entity.ConversationEntity
import me.rerere.rikkahub.data.db.entity.MessageNodeEntity
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files
import kotlin.uuid.Uuid

@RunWith(AndroidJUnit4::class)
class MessageFtsManagerTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var directory: File
    private lateinit var database: AppDatabase
    private lateinit var fts: MessageFtsManager
    private val assistantId = Uuid.random()

    @Before
    fun setUp() {
        directory = Files.createTempDirectory(context.cacheDir.toPath(), "message-fts-test-").toFile()
        open()
    }

    @After
    fun tearDown() {
        database.close()
        directory.deleteRecursively()
    }

    private fun open() {
        database = AppDatabaseFactory.create(context, File(directory, "db").path)
        fts = MessageFtsManager(database)
    }

    @Test
    fun savingOnlyRewritesChangedMessages() = runBlocking {
        val apple = UIMessage.user("apple pie")
        val banana = UIMessage.assistant("banana split")
        val cherry = UIMessage.user("cherry tart")
        val conversation = conversation("first", apple, banana, cherry)
        save(conversation, insert = true)
        val before = indexedRowids()

        val durian = banana.copy(parts = UIMessage.assistant("durian cake").parts)
        val elderberry = UIMessage.assistant("elderberry jam")
        save(
            conversation.copy(
                title = "renamed",
                messageNodes = conversation.messageNodes.take(1) +
                    MessageNode.of(durian).copy(id = conversation.messageNodes[1].id) +
                    MessageNode.of(elderberry),
            ),
            insert = false,
        )
        val after = indexedRowids()

        assertEquals(before[apple.id.toString()], after[apple.id.toString()])
        assertNotEquals(before[banana.id.toString()], after[banana.id.toString()])
        assertEquals(setOf(apple.id, banana.id, elderberry.id).map { it.toString() }.toSet(), after.keys)
        assertRowidTableMatches()
        assertEquals(emptyList<String>(), fts.search("banana").map { it.messageId })
        assertEquals(emptyList<String>(), fts.search("cherry").map { it.messageId })
        val result = fts.search("durian").single()
        assertEquals(banana.id.toString(), result.messageId)
        assertEquals("renamed", result.title)
    }

    @Test
    fun historySearchCombinesSelectedMessagesAndKeepsPositionsAcrossCompression() = runBlocking {
        val branch = MessageNode(
            messages = listOf(UIMessage.assistant("旧分支"), UIMessage.assistant("酒店推荐")),
            selectIndex = 1,
        )
        val chat = conversation(
            "旅行",
            UIMessage.system("日本"),
            UIMessage.user("日本旅游"),
            UIMessage.user("摘要").copy(isContextCheckpoint = true),
        ).let { it.copy(messageNodes = it.messageNodes + branch) }
        save(chat, insert = true)
        save(conversation("酒店", UIMessage.user("hello")), insert = true)
        save(conversation("日本旅游 酒店", UIMessage.user("日本")).copy(assistantId = Uuid.random()), insert = true)

        val scope = listOf(assistantId.toString())
        val results = fts.searchConversations(ConversationSearch("日本 旅游 酒店"), scope)
        assertEquals(2, results.size)
        assertEquals(chat.id.toString(), results.first().id)
        val hits = results.first().hits.sortedBy { it.position }
        assertEquals(listOf(0, 1), hits.map { it.position })
        assertEquals(listOf("USER", "ASSISTANT"), hits.map { it.role })
        assertEquals(true, results.last().titleMatch)
        assertEquals(0, results.last().hitCount)
        assertEquals(0, fts.searchConversations(ConversationSearch("旧分支 摘要"), scope).size)
    }

    @Test
    fun historySearchFiltersByMessageTimeAndPagesWithinOneChat() = runBlocking {
        val chat = conversation("unrelated", *(1..6).map { day ->
            UIMessage.user("release $day").copy(createdAt = LocalDateTime(2026, 1, day, 0, 0))
        }.toTypedArray())
        save(chat, insert = true)
        val search = ConversationSearch(
            "release",
            range = ChatTimeRange(
                after = java.time.LocalDateTime.of(2026, 1, 2, 0, 0),
                before = java.time.LocalDateTime.of(2026, 1, 6, 0, 0),
            ),
            conversationId = chat.id.toString(),
            sort = ConversationSearchSort.NEWEST,
            offset = 1,
            limit = 2,
        )
        val result = fts.searchConversations(search, listOf(assistantId.toString())).single()
        assertEquals(4, result.hitCount)
        assertEquals(listOf(3, 2), result.hits.map { it.position })
        assertEquals(0, fts.searchConversations(search, listOf(Uuid.random().toString())).size)
    }

    @Test
    fun deletingConversationKeepsOthers() = runBlocking {
        val kept = conversation("kept", UIMessage.user("shared word kept"))
        val deleted = conversation("deleted", UIMessage.user("shared word deleted"))
        save(kept, insert = true)
        save(deleted, insert = true)

        fts.deleteConversation(deleted.id.toString())

        assertEquals(listOf(kept.id.toString()), fts.search("shared").map { it.conversationId })
        assertRowidTableMatches()
    }

    @Test
    fun existingIndexGetsRowidTableOnOpen() = runBlocking {
        val first = conversation("first", UIMessage.user("legacy apple"))
        val second = conversation("second", UIMessage.user("legacy banana"))
        save(first, insert = true)
        save(second, insert = true)
        database.openHelper.writableDatabase.execSQL("DROP TABLE message_fts_rowid")
        database.close()

        open()
        assertRowidTableMatches()
        fts.deleteConversation(first.id.toString())
        assertEquals(listOf(second.id.toString()), fts.search("legacy").map { it.conversationId })
    }

    private fun conversation(title: String, vararg messages: UIMessage) = Conversation(
        assistantId = assistantId,
        title = title,
        messageNodes = messages.map { MessageNode.of(it) },
    )

    private suspend fun save(conversation: Conversation, insert: Boolean) {
        val entity = ConversationEntity(
            id = conversation.id.toString(),
            assistantId = conversation.assistantId.toString(),
            title = conversation.title,
            nodes = "[]",
            createAt = conversation.createAt.toEpochMilli(),
            updateAt = conversation.updateAt.toEpochMilli(),
            chatSuggestions = "[]",
            isPinned = false,
        )
        if (insert) database.conversationDao().insert(entity) else database.conversationDao().update(entity)
        database.messageNodeDao().deleteByConversation(entity.id)
        database.messageNodeDao().insertAll(conversation.messageNodes.mapIndexed { index, node ->
            MessageNodeEntity(node.id.toString(), entity.id, index, JsonInstant.encodeToString(node.messages), node.selectIndex)
        })
        fts.indexConversation(conversation)
    }

    private fun indexedRowids(): Map<String, Long> =
        database.openHelper.writableDatabase.query("SELECT message_id, rowid FROM message_fts").use {
            buildMap { while (it.moveToNext()) put(it.getString(0), it.getLong(1)) }
        }

    private fun assertRowidTableMatches() {
        val query = "SELECT rowid, conversation_id FROM message_fts ORDER BY rowid"
        val mapped = "SELECT fts_rowid, conversation_id FROM message_fts_rowid ORDER BY fts_rowid"
        assertEquals(rows(query), rows(mapped))
    }

    private fun rows(sql: String): List<Pair<Long, String>> =
        database.openHelper.writableDatabase.query(sql).use {
            buildList { while (it.moveToNext()) add(it.getLong(0) to it.getString(1)) }
        }
}
