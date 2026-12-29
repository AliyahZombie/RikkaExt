package me.rerere.rikkahub.data.db.fts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ConversationSearchTest {
    @Test
    fun removesPunctuationAndQuotesTermsWithoutPinyinOrPrefixExpansion() {
        val search = ConversationSearch("\"机械键盘\" OR 轴体、GPT-4o模型 AI ai")
        assertEquals(listOf("机械键盘", "轴体", "gpt", "4o", "模型", "ai"), search.terms)
        assertEquals("\"机械键盘\" OR \"轴体\" OR \"gpt\" OR \"4o\" OR \"模型\" OR \"ai\"", search.bindings(listOf("a"))[3])
        assertThrows(IllegalArgumentException::class.java) { ConversationSearch(" -- * ") }
    }

    @Test
    fun scopedQueryPagesHitsInsteadOfSkippingTheChat() {
        val search = ConversationSearch("abc", offset = 4, limit = 8)
        assertEquals(4, search.chatOffset)
        assertEquals(0, search.hitOffset)
        assertEquals(3, search.hitLimit)
        val scoped = search.copy(conversationId = "chat")
        assertEquals(0, scoped.chatOffset)
        assertEquals(4, scoped.hitOffset)
        assertEquals(8, scoped.hitLimit)
    }
}
