package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.ui.ToolDisplayMetadata
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.metadataAs
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.search.ScrapedResult
import me.rerere.search.ScrapedResultMetadata
import me.rerere.search.ScrapedResultUrl
import me.rerere.search.SearchCommonOptions
import me.rerere.search.SearchResult
import me.rerere.search.SearchServiceOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchToolsTest {
    @Test
    fun `exa search tool exposes intent when distillation is enabled`() {
        val settings = Settings(
            searchServices = listOf(SearchServiceOptions.ExaOptions()),
            searchCommonOptions = SearchCommonOptions(enableResultDistillation = true),
            searchServiceSelected = 0,
        )
        val searchTool = createSearchTools(settings).single { it.name == "search_web" }
        val schema = searchTool.parameters() as InputSchema.Obj

        assertEquals(listOf("query", "intent"), schema.required)
        assertTrue(schema.properties.containsKey("intent"))
        assertTrue(schema.properties.containsKey("startPublishedDate"))
        assertTrue(schema.properties.containsKey("endPublishedDate"))
        assertTrue(schema.properties.containsKey("includeDomains"))
        assertTrue(schema.properties.containsKey("excludeDomains"))
        assertTrue(schema.properties.containsKey("maxAgeHours"))
    }

    @Test
    fun `exa scrape tool exposes intent when distillation is enabled`() {
        val settings = Settings(
            searchServices = listOf(SearchServiceOptions.ExaOptions()),
            searchCommonOptions = SearchCommonOptions(enableResultDistillation = true),
            searchServiceSelected = 0,
        )
        val scrapeTool = createSearchTools(settings).single { it.name == "scrape_web" }
        val schema = scrapeTool.parameters() as InputSchema.Obj

        assertEquals(listOf("url", "intent"), schema.required)
        assertTrue(schema.properties.containsKey("intent"))
        assertTrue(schema.properties.containsKey("maxAgeHours"))
    }

    @Test
    fun `disabling distillation keeps original search and scrape schemas without intent`() {
        val settings = Settings(
            searchServices = listOf(SearchServiceOptions.ExaOptions()),
            searchCommonOptions = SearchCommonOptions(enableResultDistillation = false),
            searchServiceSelected = 0,
        )
        val tools = createSearchTools(settings)
        val searchSchema = tools.single { it.name == "search_web" }.parameters() as InputSchema.Obj
        val scrapeSchema = tools.single { it.name == "scrape_web" }.parameters() as InputSchema.Obj

        assertEquals(listOf("query"), searchSchema.required)
        assertFalse(searchSchema.properties.containsKey("intent"))
        assertEquals(listOf("url"), scrapeSchema.required)
        assertFalse(scrapeSchema.properties.containsKey("intent"))
    }

    @Test
    fun `formatSearchResultForModel outputs compact readable text with citation ids and images`() {
        val result = SearchResult(
            answer = "Kotlin 2.1 released.",
            items = listOf(
                SearchResult.SearchResultItem(
                    title = "Kotlin Releases",
                    url = "https://www.kotlinlang.org/docs/releases.html",
                    text = "Kotlin 2.1.0 introduces new features.",
                    publishedDate = "2025-01-10",
                    highlights = listOf("New guard conditions"),
                )
            ),
            images = listOf("https://example.com/kotlin.png"),
            retrievedAt = "2026-12-25T12:00:00Z",
        )

        val formatted = formatSearchResultForModel("kotlin release", result, listOf("abc123"))

        assertTrue(formatted.contains("Query: kotlin release"))
        assertTrue(formatted.contains("[1] id=abc123 | domain=kotlinlang.org | published=2025-01-10"))
        assertTrue(formatted.contains("Title: Kotlin Releases"))
        assertTrue(formatted.contains("New guard conditions"))
        assertTrue(formatted.contains("https://example.com/kotlin.png"))
    }

    @Test
    fun `formatScrapeResultForModel outputs compact page metadata and content`() {
        val scraped = ScrapedResult(
            urls = listOf(
                ScrapedResultUrl(
                    url = "https://example.com/doc",
                    content = "Detailed page body",
                    metadata = ScrapedResultMetadata(
                        title = "Doc Title",
                        publishedDate = "2026-01-01",
                    ),
                )
            ),
            retrievedAt = "2026-12-25T12:00:00Z",
        )

        val formatted = formatScrapeResultForModel(scraped)

        assertTrue(formatted.contains("URL: https://example.com/doc"))
        assertTrue(formatted.contains("Title: Doc Title"))
        assertTrue(formatted.contains("Published: 2026-01-01"))
        assertTrue(formatted.contains("Detailed page body"))
    }

    @Test
    fun `search tool distills when above threshold and preserves full metadata for UI`() = runTest {
        val longSnippet = "Detailed technical fact. ".repeat(120)
        val settings = Settings(
            searchServices = listOf(
                SearchServiceOptions.CustomJsOptions(
                    searchScript = """
                        function search(query, resultSize) {
                          return {
                            answer: "Quick summary",
                            items: [
                              { title: "Official Docs", url: "https://example.com/docs", text: "$longSnippet" }
                            ],
                            images: ["https://example.com/img.png"]
                          };
                        }
                    """.trimIndent(),
                )
            ),
            searchCommonOptions = SearchCommonOptions(
                enableResultDistillation = true,
                distillationThresholdChars = 500,
            ),
            searchServiceSelected = 0,
        )
        var capturedRequest: SearchDistillationRequest? = null
        val distiller = SearchResultDistiller { req ->
            capturedRequest = req
            SearchDistillationResult(text = "Distilled answer [citation,example.com](id1)")
        }
        val tool = createSearchTools(settings, distiller).single { it.name == "search_web" }

        val parts = tool.execute(
            buildJsonObject {
                put("query", "official docs")
                put("intent", "find the release version")
            }
        )

        val textPart = parts.single() as UIMessagePart.Text
        assertEquals("Distilled answer [citation,example.com](id1)", textPart.text)
        assertEquals(SearchDistillationKind.SEARCH, capturedRequest?.kind)
        assertEquals("find the release version", capturedRequest?.intent)

        val meta = textPart.metadataAs<ToolDisplayMetadata>()
        assertNotNull(meta)
        assertEquals(true, meta?.distilled)
        val items = meta?.payload?.get("items")?.jsonArray
        assertEquals(1, items?.size)
        assertEquals("https://example.com/docs", items?.first()?.jsonObject?.get("url")?.jsonPrimitive?.content)
        assertNotNull(items?.first()?.jsonObject?.get("id")?.jsonPrimitive?.content)
    }

    @Test
    fun `search tool skips distillation when below threshold`() = runTest {
        val settings = Settings(
            searchServices = listOf(
                SearchServiceOptions.CustomJsOptions(
                    searchScript = """
                        function search(query, resultSize) {
                          return {
                            items: [{ title: "Short", url: "https://example.com", text: "tiny snippet" }]
                          };
                        }
                    """.trimIndent(),
                )
            ),
            searchCommonOptions = SearchCommonOptions(
                enableResultDistillation = true,
                distillationThresholdChars = 5_000,
            ),
            searchServiceSelected = 0,
        )
        var distillerCalled = false
        val distiller = SearchResultDistiller {
            distillerCalled = true
            SearchDistillationResult(text = "should not be called")
        }
        val tool = createSearchTools(settings, distiller).single { it.name == "search_web" }

        val parts = tool.execute(
            buildJsonObject {
                put("query", "short")
                put("intent", "check short snippet")
            }
        )

        val textPart = parts.single() as UIMessagePart.Text
        assertFalse(distillerCalled)
        assertTrue(textPart.text.contains("tiny snippet"))
        val meta = textPart.metadataAs<ToolDisplayMetadata>()
        assertEquals(false, meta?.distilled)
        assertNotNull(meta?.payload?.get("items"))
    }

    @Test
    fun `threshold zero always triggers distillation even for short scrape results`() = runTest {
        val settings = Settings(
            searchServices = listOf(
                SearchServiceOptions.CustomJsOptions(
                    searchScript = "function search(q, n) { return { items: [] }; }",
                    scrapeScript = """
                        function scrape(urls) {
                          return {
                            urls: urls.map(function(u) {
                              return { url: u, content: "short page", metadata: { title: "Home" } };
                            })
                          };
                        }
                    """.trimIndent(),
                )
            ),
            searchCommonOptions = SearchCommonOptions(
                enableResultDistillation = true,
                distillationThresholdChars = 0,
            ),
            searchServiceSelected = 0,
        )
        var capturedKind: SearchDistillationKind? = null
        val distiller = SearchResultDistiller { req ->
            capturedKind = req.kind
            SearchDistillationResult(text = "Extracted from Home")
        }
        val scrapeTool = createSearchTools(settings, distiller).single { it.name == "scrape_web" }

        val parts = scrapeTool.execute(
            buildJsonObject {
                put("urls", buildJsonArray { add("https://example.com") })
                put("intent", "get summary")
            }
        )

        val textPart = parts.single() as UIMessagePart.Text
        assertEquals(SearchDistillationKind.SCRAPE, capturedKind)
        assertEquals("Extracted from Home", textPart.text)
        val meta = textPart.metadataAs<ToolDisplayMetadata>()
        assertEquals(true, meta?.distilled)
        assertEquals(1, meta?.payload?.get("urls")?.jsonArray?.size)
    }

    @Test
    fun `distillation fallback returns compact text and preserves metadata`() = runTest {
        val settings = Settings(
            searchServices = listOf(
                SearchServiceOptions.CustomJsOptions(
                    searchScript = """
                        function search(query, resultSize) {
                          return {
                            items: [{ title: "Fallback", url: "https://example.com/fb", text: "original body" }]
                          };
                        }
                    """.trimIndent(),
                )
            ),
            searchCommonOptions = SearchCommonOptions(
                enableResultDistillation = true,
                distillationThresholdChars = 0,
            ),
            searchServiceSelected = 0,
        )
        val failingDistiller = SearchResultDistiller {
            SearchDistillationResult(fallbackReason = "Model called tools")
        }
        val tool = createSearchTools(settings, failingDistiller).single { it.name == "search_web" }

        val parts = tool.execute(
            buildJsonObject {
                put("query", "fallback")
                put("intent", "need body")
            }
        )

        val textPart = parts.single() as UIMessagePart.Text
        assertTrue(textPart.text.contains("original body"))
        val meta = textPart.metadataAs<ToolDisplayMetadata>()
        assertEquals(false, meta?.distilled)
        assertEquals("Model called tools", meta?.fallbackReason)
        assertEquals(1, meta?.payload?.get("items")?.jsonArray?.size)
    }

    @Test
    fun `empty search results report No results found and skip distillation`() = runTest {
        val settings = Settings(
            searchServices = listOf(
                SearchServiceOptions.CustomJsOptions(
                    searchScript = "function search(query, resultSize) { return { items: [] }; }",
                )
            ),
            searchCommonOptions = SearchCommonOptions(
                enableResultDistillation = true,
                distillationThresholdChars = 0,
            ),
            searchServiceSelected = 0,
        )
        var distillerCalled = false
        val tool = createSearchTools(settings, SearchResultDistiller {
            distillerCalled = true
            SearchDistillationResult(text = "never")
        }).single { it.name == "search_web" }

        val parts = tool.execute(
            buildJsonObject {
                put("query", "nothing matches")
                put("intent", "find anything")
            }
        )

        val textPart = parts.single() as UIMessagePart.Text
        assertFalse(distillerCalled)
        assertTrue(textPart.text.contains("No results found."))
    }

    @Test
    fun `disabled distillation returns raw json without metadata`() = runTest {
        val settings = Settings(
            searchServices = listOf(
                SearchServiceOptions.CustomJsOptions(
                    searchScript = """
                        function search(query, resultSize) {
                          return {
                            items: [{ title: "Legacy", url: "https://example.com/old", text: "legacy body" }]
                          };
                        }
                    """.trimIndent(),
                )
            ),
            searchCommonOptions = SearchCommonOptions(enableResultDistillation = false),
            searchServiceSelected = 0,
        )
        var distillerCalled = false
        val tool = createSearchTools(settings, SearchResultDistiller {
            distillerCalled = true
            SearchDistillationResult(text = "never")
        }).single { it.name == "search_web" }

        val parts = tool.execute(buildJsonObject { put("query", "legacy") })

        val textPart = parts.single() as UIMessagePart.Text
        assertFalse(distillerCalled)
        assertNull(textPart.metadataAs<ToolDisplayMetadata>())
        assertTrue(textPart.text.trimStart().startsWith("{"))
        assertTrue(textPart.text.contains("legacy body"))
    }
}
