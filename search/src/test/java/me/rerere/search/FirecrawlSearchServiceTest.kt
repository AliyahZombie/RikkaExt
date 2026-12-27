package me.rerere.search

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.core.InputSchema
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FirecrawlSearchServiceTest {
    @Test
    fun `parameters advertise developer category instead of deprecated github`() {
        val schema = FirecrawlSearchService.parameters(SearchServiceOptions.FirecrawlOptions()) as InputSchema.Obj
        val desc = schema.properties["categories"]?.jsonObject?.get("description")?.jsonPrimitive?.content.orEmpty()

        assertTrue(desc.contains("developer"))
        assertFalse(desc.contains("`github`"))
    }

    @Test
    fun `normalizeCategory maps legacy github to developer`() {
        assertEquals("developer", FirecrawlSearchService.normalizeCategory("github"))
        assertEquals("developer", FirecrawlSearchService.normalizeCategory("GitHub"))
        assertEquals("research", FirecrawlSearchService.normalizeCategory("research"))
    }
}
