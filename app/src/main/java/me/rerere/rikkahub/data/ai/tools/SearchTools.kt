package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.ToolDisplayMetadata
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.toMetadata
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.utils.JsonInstantPretty
import me.rerere.rikkahub.utils.toLocalString
import me.rerere.search.ScrapedResult
import me.rerere.search.SearchResult
import me.rerere.search.SearchService
import me.rerere.search.SearchServiceOptions
import java.net.URI
import java.time.LocalDate
import kotlin.time.Clock
import kotlin.uuid.Uuid

internal const val INTENT_PARAM_NAME = "intent"

// 提炼失败或降级时的兜底输出上限，避免大网页在提炼失败时依然把主对话撑爆
private const val MAX_FALLBACK_OUTPUT_CHARS = 24_000

private const val SEARCH_INTENT_DESCRIPTION =
    "Concise description of what specific information, facts, dates, or details you want extracted from the search results. " +
        "Raw results are distilled against this intent using the current conversation context before being returned."

private const val SCRAPE_INTENT_DESCRIPTION =
    "Concise description of what specific sections, facts, data, or details you want extracted from the scraped page. " +
        "Raw page content is distilled against this intent using the current conversation context before being returned."

fun createSearchTools(
    settings: Settings,
    distiller: SearchResultDistiller? = null,
    supportsImageInput: Boolean = true,
): Set<Tool> {
    val commonOptions = settings.searchCommonOptions
    val distillationEnabled = commonOptions.enableResultDistillation
    val imageHint = if (supportsImageInput) {
        "\nUse read_image on a direct image URL to inspect its visual content."
    } else {
        ""
    }
    return buildSet {
        add(
            Tool(
                name = "search_web",
                description = buildSearchToolDescription(distillationEnabled) + imageHint,
                parameters = {
                    val options = settings.searchServices.getOrElse(
                        index = settings.searchServiceSelected,
                        defaultValue = { SearchServiceOptions.DEFAULT },
                    )
                    val service = SearchService.getService(options)
                    val baseSchema = service.parameters(options)
                    if (distillationEnabled) {
                        baseSchema.withIntentParameter(SEARCH_INTENT_DESCRIPTION)
                    } else {
                        baseSchema
                    }
                },
                execute = { args ->
                    val argsObj = args.jsonObject
                    val options = settings.searchServices.getOrElse(
                        index = settings.searchServiceSelected,
                        defaultValue = { SearchServiceOptions.DEFAULT },
                    )
                    val service = SearchService.getService(options)
                    val query = argsObj["query"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val intent = argsObj[INTENT_PARAM_NAME]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    val serviceParams = argsObj.withoutParam(INTENT_PARAM_NAME)
                    val result = service.search(
                        params = serviceParams,
                        commonOptions = commonOptions,
                        serviceOptions = options,
                    ).getOrThrow().copy(retrievedAt = Clock.System.now().toString())
                    val itemIds = List(result.items.size) { Uuid.random().toString().take(6) }
                    val payload = buildSearchPayloadJson(result, itemIds)

                    if (!distillationEnabled) {
                        listOf(UIMessagePart.Text(payload.toString()))
                    } else {
                        val compactRaw = formatSearchResultForModel(query, result, itemIds)
                        val threshold = commonOptions.distillationThresholdChars.coerceAtLeast(0)
                        val hasContent = result.items.isNotEmpty() || !result.answer.isNullOrBlank()
                        val shouldDistill = hasContent && distiller != null &&
                            (threshold == 0 || compactRaw.length >= threshold)
                        val effectiveIntent = intent.ifBlank {
                            "Extract the key facts, dates, and sources relevant to the query \"$query\"."
                        }
                        val distillResult = if (shouldDistill) {
                            distiller.distill(
                                SearchDistillationRequest(
                                    kind = SearchDistillationKind.SEARCH,
                                    subject = query,
                                    intent = effectiveIntent,
                                    rawContent = compactRaw,
                                )
                            )
                        } else {
                            null
                        }
                        val distilled = distillResult?.text
                        val outputText = distilled ?: clipFallbackText(compactRaw, fellBack = shouldDistill)
                        listOf(
                            UIMessagePart.Text(
                                text = outputText,
                                metadata = ToolDisplayMetadata(
                                    payload = payload,
                                    distilled = distilled != null,
                                    fallbackReason = distillResult?.fallbackReason,
                                ).toMetadata(),
                            )
                        )
                    }
                }
            )
        )

        val options = settings.searchServices.getOrElse(
            index = settings.searchServiceSelected,
            defaultValue = { SearchServiceOptions.DEFAULT },
        )
        val service = SearchService.getService(options)
        if (service.scrapingParameters(options) != null) {
            add(
                Tool(
                    name = "scrape_web",
                    description = buildScrapeToolDescription(distillationEnabled) + imageHint,
                    parameters = {
                        val currentOptions = settings.searchServices.getOrElse(
                            index = settings.searchServiceSelected,
                            defaultValue = { SearchServiceOptions.DEFAULT },
                        )
                        val currentService = SearchService.getService(currentOptions)
                        val baseSchema = currentService.scrapingParameters(currentOptions)
                        if (distillationEnabled) {
                            baseSchema.withIntentParameter(SCRAPE_INTENT_DESCRIPTION)
                        } else {
                            baseSchema
                        }
                    },
                    execute = { args ->
                        val argsObj = args.jsonObject
                        val currentOptions = settings.searchServices.getOrElse(
                            index = settings.searchServiceSelected,
                            defaultValue = { SearchServiceOptions.DEFAULT },
                        )
                        val currentService = SearchService.getService(currentOptions)
                        val url = extractScrapeSubject(argsObj)
                        val intent = argsObj[INTENT_PARAM_NAME]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                        val serviceParams = argsObj.withoutParam(INTENT_PARAM_NAME)
                        val result = currentService.scrape(
                            params = serviceParams,
                            commonOptions = commonOptions,
                            serviceOptions = currentOptions,
                        ).getOrThrow().copy(retrievedAt = Clock.System.now().toString())
                        val payload = JsonInstantPretty.encodeToJsonElement(result).jsonObject

                        if (!distillationEnabled) {
                            listOf(UIMessagePart.Text(payload.toString()))
                        } else {
                            val compactRaw = formatScrapeResultForModel(result)
                            val threshold = commonOptions.distillationThresholdChars.coerceAtLeast(0)
                            val hasContent = result.urls.any { it.content.isNotBlank() }
                            val shouldDistill = hasContent && distiller != null &&
                                (threshold == 0 || compactRaw.length >= threshold)
                            val effectiveIntent = intent.ifBlank {
                                "Extract the key relevant information from $url."
                            }
                            val distillResult = if (shouldDistill) {
                                distiller.distill(
                                    SearchDistillationRequest(
                                        kind = SearchDistillationKind.SCRAPE,
                                        subject = url,
                                        intent = effectiveIntent,
                                        rawContent = compactRaw,
                                    )
                                )
                            } else {
                                null
                            }
                            val distilled = distillResult?.text
                            val outputText = distilled ?: clipFallbackText(compactRaw, fellBack = shouldDistill)
                            listOf(
                                UIMessagePart.Text(
                                    text = outputText,
                                    metadata = ToolDisplayMetadata(
                                        payload = payload,
                                        distilled = distilled != null,
                                        fallbackReason = distillResult?.fallbackReason,
                                    ).toMetadata(),
                                )
                            )
                        }
                    }
                )
            )
        }
        if (supportsImageInput) add(createReadImageTool())
    }
}

private fun buildSearchToolDescription(distillationEnabled: Boolean): String {
    val today = LocalDate.now().toLocalString(true)
    return if (!distillationEnabled) {
        """
        Search the web for up-to-date or specific information.
        Use this when the user asks for the latest news, current facts, or needs verification.
        Do not treat result order as proof of freshness. Prefer primary sources and inspect
        each result's title, URL, publication date, and content before making a current claim.
        Use the optional publication-date and domain filters only when they match the question.
        If a date or primary source is missing, or sources conflict, run another focused search
        or use scrape_web to verify the most relevant source before answering.
        Generate focused keywords and run multiple searches if needed.
        Today is $today.

        Response format:
        - retrievedAt is the local retrieval time, never a publication date
        - items[].id (short id), index, title, url, publishedDate (if supplied), highlights (if supplied), text
        - images[]: image urls related to the query (may be empty)

        Citations:
        - After using results, add `[citation,domain](id)` after the sentence.
        - Multiple citations are allowed.
        - If no results are cited, omit citations.

        Images:
        - When images help the user understand the answer, embed relevant ones using Markdown: `![](url)`.
        - Embed 2 to 4 images, and only use urls from `images[]` (never fabricate or alter urls).
        - Usually place the images at the very beginning of your reply; skip them entirely if none are relevant.

        Example:
        The capital of France is Paris. [citation,example.com](abc123)
        The population is about 2.1 million. [citation,example.com](abc123) [citation,example2.com](def456)
        """.trimIndent()
    } else {
        """
        Search the web for up-to-date or specific information.
        Use this when the user asks for the latest news, current facts, or needs verification.
        Always provide a focused `intent` explaining what specific facts, dates, or details you need extracted;
        large raw search results are distilled against your intent before being returned.
        Do not treat result order as proof of freshness. Prefer primary sources and verify publication dates.
        Use the optional publication-date and domain filters only when they match the question.
        If a date or primary source is missing, or sources conflict, run another focused search
        or use scrape_web to verify the most relevant source before answering.
        Generate focused keywords and run multiple searches if needed.
        Today is $today.

        Citations:
        - Preserve and reuse `[citation,domain](id)` from the tool output after sentences that rely on search results.
        - Multiple citations are allowed; omit citations if no search results were used.

        Images:
        - When images help the user understand the answer, embed relevant ones using Markdown: `![](url)`.
        - Embed 2 to 4 images, and only use image URLs returned by the tool (never fabricate or alter URLs).
        - Usually place the images at the very beginning of your reply; skip them entirely if none are relevant.

        Example:
        The capital of France is Paris. [citation,example.com](abc123)
        The population is about 2.1 million. [citation,example.com](abc123) [citation,example2.com](def456)
        """.trimIndent()
    }
}

private fun buildScrapeToolDescription(distillationEnabled: Boolean): String = if (!distillationEnabled) {
    """
    Scrape a URL for detailed page content.
    Use this when the user requests content from a specific page, when search snippets are insufficient,
    or when a current claim needs verification against a specific source.
    Avoid using it for common questions unless the user asks.
    """.trimIndent()
} else {
    """
    Scrape a URL for detailed page content.
    Use this when the user requests content from a specific page, when search snippets are insufficient,
    or when a current claim needs verification against a specific source.
    Always provide a focused `intent` describing what specific information or sections to extract from the page;
    large pages are distilled against your intent before being returned.
    Avoid using it for common questions unless the user asks.
    """.trimIndent()
}

private fun InputSchema?.withIntentParameter(description: String): InputSchema.Obj {
    val existing = this as? InputSchema.Obj
    val properties = buildJsonObject {
        existing?.properties?.forEach { (key, value) -> put(key, value) }
        put(
            INTENT_PARAM_NAME,
            buildJsonObject {
                put("type", "string")
                put("description", description)
            }
        )
    }
    val required = buildList {
        existing?.required?.forEach { add(it) }
        if (INTENT_PARAM_NAME !in this) add(INTENT_PARAM_NAME)
    }
    return InputSchema.Obj(
        properties = properties,
        required = required,
    )
}

private fun JsonObject.withoutParam(name: String): JsonObject {
    if (name !in this) return this
    return JsonObject(filterKeys { it != name })
}

internal fun buildSearchPayloadJson(result: SearchResult, itemIds: List<String>): JsonObject =
    JsonInstantPretty.encodeToJsonElement(result).jsonObject.let { json ->
        val map = json.toMutableMap()
        map["items"] = JsonArray(
            map["items"]!!.jsonArray.mapIndexed { index, item ->
                JsonObject(
                    item.jsonObject.toMutableMap().apply {
                        put("id", JsonPrimitive(itemIds[index]))
                        put("index", JsonPrimitive(index + 1))
                    }
                )
            }
        )
        JsonObject(map)
    }

internal fun formatSearchResultForModel(
    query: String,
    result: SearchResult,
    itemIds: List<String>,
): String = buildString {
    if (query.isNotBlank()) {
        appendLine("Query: $query")
    }
    result.retrievedAt?.takeIf { it.isNotBlank() }?.let {
        appendLine("Retrieved at (local retrieval time, not publication date): $it")
    }
    result.answer?.takeIf { it.isNotBlank() }?.let {
        appendLine()
        appendLine("Answer summary:")
        appendLine(it.trim())
    }
    if (result.items.isNotEmpty()) {
        appendLine()
        appendLine("Results:")
        result.items.forEachIndexed { index, item ->
            val id = itemIds[index]
            val domain = extractDomain(item.url)
            append("[${index + 1}] id=$id")
            if (domain.isNotBlank()) append(" | domain=$domain")
            item.publishedDate?.takeIf { it.isNotBlank() }?.let { append(" | published=$it") }
            appendLine()
            if (item.title.isNotBlank()) appendLine("Title: ${item.title.trim()}")
            if (item.url.isNotBlank()) appendLine("URL: ${item.url.trim()}")
            if (item.highlights.isNotEmpty()) {
                appendLine("Highlights:")
                item.highlights.filter { it.isNotBlank() }.forEach { h ->
                    appendLine("- $h")
                }
            }
            if (item.text.isNotBlank()) {
                appendLine("Content:")
                appendLine(item.text)
            }
            if (index != result.items.lastIndex) appendLine()
        }
    } else if (result.answer.isNullOrBlank()) {
        appendLine()
        appendLine("No results found.")
    }
    val nonBlankImages = result.images.filter { it.isNotBlank() }
    if (nonBlankImages.isNotEmpty()) {
        appendLine()
        appendLine("Images:")
        nonBlankImages.forEach { url -> appendLine("- $url") }
    }
}.trimEnd()

internal fun formatScrapeResultForModel(result: ScrapedResult): String = buildString {
    result.retrievedAt?.takeIf { it.isNotBlank() }?.let {
        appendLine("Retrieved at (local retrieval time, not publication date): $it")
    }
    result.urls.forEachIndexed { index, page ->
        if (index > 0 || isNotEmpty()) appendLine()
        appendLine("URL: ${page.url}")
        page.metadata?.title?.takeIf { it.isNotBlank() }?.let { appendLine("Title: ${it.trim()}") }
        page.metadata?.publishedDate?.takeIf { it.isNotBlank() }?.let { appendLine("Published: ${it.trim()}") }
        page.metadata?.description?.takeIf { it.isNotBlank() }?.let { appendLine("Description: ${it.trim()}") }
        if (page.content.isNotBlank()) {
            appendLine("Content:")
            appendLine(page.content)
        }
    }
    if (result.urls.isEmpty()) {
        appendLine()
        appendLine("No content scraped.")
    }
}.trimEnd()

private fun clipFallbackText(text: String, fellBack: Boolean): String {
    if (text.length <= MAX_FALLBACK_OUTPUT_CHARS) return text
    val note = if (fellBack) {
        "\n\n[Truncated at $MAX_FALLBACK_OUTPUT_CHARS characters after extraction fallback]"
    } else {
        "\n\n[Truncated at $MAX_FALLBACK_OUTPUT_CHARS characters]"
    }
    return text.take(MAX_FALLBACK_OUTPUT_CHARS) + note
}

private fun extractDomain(url: String): String = runCatching {
    URI(url).host?.removePrefix("www.").orEmpty()
}.getOrDefault("")

private fun extractScrapeSubject(args: JsonObject): String {
    args["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it }
    val urls = (args["urls"] as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
        .orEmpty()
    return urls.joinToString(", ")
}
