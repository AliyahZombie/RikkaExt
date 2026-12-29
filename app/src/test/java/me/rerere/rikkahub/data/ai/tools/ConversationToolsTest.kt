package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import kotlin.uuid.Uuid

class ConversationToolsTest {
    @Test
    fun readPositionsSkipSummariesAndSystemMessagesAndKeepEarlierText() {
        val chat = Conversation(
            assistantId = Uuid.random(),
            messageNodes = listOf(
                MessageNode.of(UIMessage.system("hidden")),
                MessageNode.of(UIMessage.user("before compression")),
                MessageNode.of(UIMessage.user("summary").copy(isContextCheckpoint = true)),
                MessageNode(messages = listOf(UIMessage.assistant("old"), UIMessage.assistant("selected")), selectIndex = 1),
                MessageNode.of(UIMessage.user("after")),
            )
        )
        val page = chat.readDialogue(0, 2)
        assertEquals(3, page.getValue("total").jsonPrimitive.int)
        assertEquals(2, page.getValue("next_offset").jsonPrimitive.int)
        val messages = page.getValue("messages").jsonArray
        assertEquals(listOf("before compression", "selected"), messages.map { it.jsonObject.getValue("text").jsonPrimitive.content })
        assertEquals(listOf(0, 1), messages.map { it.jsonObject.getValue("position").jsonPrimitive.int })
        assertFalse("next_offset" in chat.readDialogue(2, 2))
    }

    private fun JsonObject.message(index: Int = 0) = getValue("messages").jsonArray[index].jsonObject
    private val JsonObject.text get() = getValue("text").jsonPrimitive.content

    @Test
    fun previewsLimitEachMessageAndTotalTextSeparately() {
        val chat = Conversation(
            assistantId = Uuid.random(),
            messageNodes = List(6) { MessageNode.of(UIMessage.user("x".repeat(20_000))) },
        )
        val page = chat.readDialogue(0)
        assertEquals(2, page.getValue("messages").jsonArray.size)
        assertEquals(2, page.getValue("next_offset").jsonPrimitive.int)
        for (index in 0..1) {
            val preview = page.message(index)
            assertEquals(1_000, preview.text.length)
            assertEquals(20_000, preview.getValue("total_chars").jsonPrimitive.int)
            assertEquals(1_000, preview.getValue("next_char_offset").jsonPrimitive.int)
        }
        val large = chat.readDialogue(0, limit = 40)
        assertEquals(4_000, large.getValue("messages").jsonArray.sumOf { it.jsonObject.text.length })
        assertEquals(4, large.getValue("next_offset").jsonPrimitive.int)
    }

    @Test
    fun characterRangeReadsOnlyOneMessageAndCanResumeAcrossEmoji() {
        val text = "a".repeat(999) + "😃中文end"
        val chat = Conversation(
            assistantId = Uuid.random(),
            messageNodes = listOf(UIMessage.user("first"), UIMessage.assistant(text), UIMessage.user("next"))
                .map { MessageNode.of(it) },
        )
        val first = chat.readDialogue(1).message()
        assertTrue(first.text.endsWith("😃"))
        val resume = first.getValue("next_char_offset").jsonPrimitive.int
        assertEquals(1_000, resume)
        val page = chat.readDialogue(1, charOffset = resume, charLimit = 2)
        assertEquals(1, page.getValue("messages").jsonArray.size)
        assertEquals("中文", page.message().text)
        assertEquals(2, page.getValue("next_offset").jsonPrimitive.int)
        val last = chat.readDialogue(1, charOffset = page.message().getValue("next_char_offset").jsonPrimitive.int).message()
        assertFalse("next_char_offset" in last)
        assertEquals(text, first.text + page.message().text + last.text)
    }

    @Test
    fun characterOffsetsIgnoreHiddenPartsAndPreserveCodeIndentation() {
        val message = UIMessage.assistant("").copy(
            parts = listOf(
                UIMessagePart.Reasoning("hidden"),
                UIMessagePart.Tool("id", "tool", "{}"),
                UIMessagePart.Text("\n\r\n    code"),
                UIMessagePart.Reasoning("hidden"),
                UIMessagePart.Text("next"),
            )
        )
        val chat = Conversation(assistantId = Uuid.random(), messageNodes = listOf(MessageNode.of(message)))
        assertEquals("    code\nnext", chat.readDialogue(0).message().text)
        assertEquals("code", chat.readDialogue(0, charOffset = 4, charLimit = 4).message().text)
        assertThrows(IllegalArgumentException::class.java) { chat.readDialogue(0, charOffset = 99) }
        assertThrows(IllegalArgumentException::class.java) { chat.readDialogue(0, charLimit = 0) }
    }

    @Test
    fun oversizedRangeStillFitsAfterJsonEscaping() {
        val message = UIMessage.user("\u0001".repeat(24_000))
        val chat = Conversation(assistantId = Uuid.random(), messageNodes = listOf(MessageNode.of(message)))
        val page = chat.readDialogue(0, charLimit = Int.MAX_VALUE)
        assertEquals(4_000, page.message().getValue("next_char_offset").jsonPrimitive.int)
        assertTrue(page.toString().length < 32 * 1024)
    }

    @Test
    fun localTimeRangeAcceptsDayOrDateTimeAndRejectsInvalidBounds() {
        val range = buildJsonObject {
            put("after", "2026-03-31")
            put("before", "2026-04-01T12:00:00")
        }.timeRange()
        assertEquals(LocalDateTime.of(2026, 3, 31, 0, 0), range.after)
        assertEquals(LocalDateTime.of(2026, 4, 1, 12, 0), range.before)
        assertThrows(IllegalArgumentException::class.java) {
            buildJsonObject {
                put("after", "2026-05-01")
                put("before", "2026-04-01")
            }.timeRange()
        }
        assertThrows(IllegalStateException::class.java) {
            buildJsonObject { put("after", "2026-02-30") }.timeRange()
        }
    }
}
