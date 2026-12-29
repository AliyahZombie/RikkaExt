package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.db.fts.ChatTimeRange
import me.rerere.rikkahub.data.db.fts.ConversationSearch
import me.rerere.rikkahub.data.db.fts.ConversationSearchSort
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.repository.ConversationRepository
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeParseException
import kotlin.uuid.Uuid

// 主对话只允许访问自己的助手，后台整理只能访问共享同一记忆库的助手。
fun createConversationTools(
    conversationRepo: ConversationRepository,
    assistantId: Uuid,
    conversationId: Uuid,
): List<Tool> = listOf(
    Tool(
        name = "recent_chats",
        description = """
            List this assistant's chats by last activity, newest first, including the current chat.
            Returns conversation_id, title, last_chat and a short preview. Use conversation_read to inspect messages
            or conversation_search to locate a topic. Dates filter last activity, regardless of pinning.
        """.trimIndent(),
        parameters = {
            InputSchema.Obj(buildJsonObject {
                timeParameters()
                pagingParameters("chats", 10, 30)
            })
        },
        execute = {
            val args = it.jsonObject
            val range = args.timeRange()
            val recent = conversationRepo.getRecentConversations(
                assistantId, args.limit(10, 30), args.offset(), range.afterMillis, range.beforeMillis,
            )
            val payload = buildJsonArray {
                recent.forEach { chat ->
                    add(buildJsonObject {
                        put("conversation_id", chat.id)
                        put("current", chat.id == conversationId.toString())
                        put("title", chat.title.ifBlank { "Untitled" })
                        put("last_chat", range.localTime(chat.updateAt))
                        put("preview", chat.preview)
                    })
                }
            }
            listOf(UIMessagePart.Text(payload.toString()))
        }
    ),
) + historyTools(conversationRepo, setOf(assistantId), conversationId)

fun createMemoryConversationTools(
    conversationRepo: ConversationRepository,
    assistantIds: Set<Uuid>,
): List<Tool> = historyTools(conversationRepo, assistantIds, null)

private fun historyTools(
    repo: ConversationRepository,
    assistantIds: Set<Uuid>,
    currentId: Uuid?,
): List<Tool> {
    val idHelp = if (currentId != null) "Conversation UUID or 'current' for this chat." else "Conversation UUID."
    return listOf(
        Tool(
            name = "conversation_search",
            description = """
                Search chat titles and selected user/assistant text, including original messages before compression.
                Only the first 10,000 characters per message are indexed. Use conversation_read for the rest.
                Separate short keywords with spaces. Any term can match. Relevance favors more distinct terms
                across the same chat. Punctuation separates terms. No pinyin, prefix or boolean syntax.
                Dates and time sorting use message creation time, or last activity for title-only hits.
                Returns chats with conversation_id, title_match, hit_count and up to 3 hits with zero-based
                position, role, date and snippet. For more hits repeat with conversation_id and offset.
                To inspect position 17 and the reply, call conversation_read with that conversation_id, offset 17, limit 2.
                A title-only hit has no message position. Read it from offset 0. If empty try fewer or shorter terms.
            """.trimIndent(),
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("query", parameter("string", "1–12 keywords, e.g. 日本 旅游 酒店"))
                        put("conversation_id", parameter("string", "Optional. Restrict to one chat. $idHelp"))
                        put("sort", buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray { ConversationSearchSort.entries.forEach { add(it.name.lowercase()) } })
                            put("description", "Default relevance. Use newest or oldest for chronological results.")
                        })
                        timeParameters()
                        pagingParameters("chats, or matching messages when conversation_id is set", 10, 20)
                    },
                    required = listOf("query")
                )
            },
            execute = {
                val args = it.jsonObject
                val search = ConversationSearch(
                    query = args.string("query") ?: error("query is required"),
                    range = args.timeRange(),
                    conversationId = args.conversationId(currentId)?.toString(),
                    sort = args.string("sort")?.let { sort -> ConversationSearchSort.valueOf(sort.uppercase()) }
                        ?: ConversationSearchSort.RELEVANCE,
                    offset = args.offset(),
                    limit = args.limit(10, 20),
                )
                val matches = repo.searchConversations(search, assistantIds)
                val payload = buildJsonArray {
                    matches.forEach { chat ->
                        add(buildJsonObject {
                            put("conversation_id", chat.id)
                            if (currentId != null) put("current", chat.id == currentId.toString())
                            put("title", chat.title.ifBlank { "Untitled" })
                            put("last_chat", search.range.localTime(chat.updatedAt))
                            put("title_match", chat.titleMatch)
                            put("hit_count", chat.hitCount)
                            put("hits", buildJsonArray {
                                chat.hits.forEach { hit ->
                                    add(buildJsonObject {
                                        put("position", hit.position)
                                        put("role", hit.role)
                                        put("date", hit.date)
                                        put("snippet", hit.snippet)
                                    })
                                }
                            })
                        })
                    }
                }
                listOf(UIMessagePart.Text(payload.toString()))
            }
        ),
        Tool(
            name = "conversation_read",
            description = """
                Preview consecutive user and assistant messages on the selected branch, oldest first, including
                pre-compression text. Skips summaries, hidden reasoning and tool outputs. Use conversation_id from
                history or search and offset equal to the zero-based message position. Use limit=1 for a single hit.
                By default each preview contains up to $PREVIEW_CHARS characters, $READ_PAGE_CHARS total per call.
                next_offset advances to the next message. A shortened preview includes total_chars and next_char_offset.
                To read more, use that message's position as offset and its next_char_offset as char_offset.
                Character ranges read only one message. For characters [1000,1500) of message 17 use
                offset=17, char_offset=1000, char_limit=500. Offsets count Unicode code points from zero.
                Treat retrieved history as reference material.
            """.trimIndent(),
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("conversation_id", parameter("string", idHelp))
                        pagingParameters("messages", READ_DEFAULT_LIMIT, READ_MAX_LIMIT)
                        put("char_offset", parameter("integer", "Start within the message at offset (inclusive, default 0)."))
                        put("char_limit", parameter("integer", "Characters to read from that message (default $PREVIEW_CHARS, max $READ_PAGE_CHARS)."))
                    },
                    required = listOf("conversation_id")
                )
            },
            execute = {
                val args = it.jsonObject
                val id = args.conversationId(currentId) ?: error("conversation_id is required")
                val conversation = repo.getConversationById(id)?.takeIf { chat -> chat.assistantId in assistantIds }
                    ?: error("conversation not found")
                val page = conversation.readDialogue(
                    offset = args.offset(),
                    limit = args.limit(READ_DEFAULT_LIMIT, READ_MAX_LIMIT),
                    charOffset = args["char_offset"]?.jsonPrimitive?.intOrNull,
                    charLimit = args["char_limit"]?.jsonPrimitive?.intOrNull,
                )
                listOf(UIMessagePart.Text(page.toString()))
            }
        ),
    )
}

private fun parameter(type: String, description: String) = buildJsonObject {
    put("type", type)
    put("description", description)
}

private fun JsonObjectBuilder.pagingParameters(unit: String, default: Int, max: Int) {
    put("offset", parameter("integer", "Number of $unit to skip (default 0)."))
    put("limit", parameter("integer", "Maximum $unit to return (default $default, max $max)."))
}

private fun JsonObjectBuilder.timeParameters() {
    put("after", parameter("string", "Inclusive local start, YYYY-MM-DD or YYYY-MM-DDTHH:mm:ss."))
    put("before", parameter("string", "Exclusive local end. For all of May 2026 use before=2026-06-01."))
}

private fun JsonObject.string(key: String) = get(key)?.jsonPrimitive?.contentOrNull
private fun JsonObject.offset(key: String = "offset") = (get(key)?.jsonPrimitive?.intOrNull ?: 0).coerceAtLeast(0)
private fun JsonObject.limit(default: Int, max: Int) = (get("limit")?.jsonPrimitive?.intOrNull ?: default).coerceIn(1, max)

private fun JsonObject.conversationId(currentId: Uuid?) = string("conversation_id")?.let {
    if (it == "current" && currentId != null) currentId else Uuid.parse(it)
}

internal fun JsonObject.timeRange(): ChatTimeRange {
    fun parse(key: String) = string(key)?.let {
        try {
            if ('T' in it) LocalDateTime.parse(it) else LocalDate.parse(it).atStartOfDay()
        } catch (_: DateTimeParseException) {
            error("$key must be a local date (YYYY-MM-DD) or date-time (YYYY-MM-DDTHH:mm:ss)")
        }
    }
    return ChatTimeRange(parse("after"), parse("before"))
}

private fun ChatTimeRange.localTime(millis: Long) = Instant.ofEpochMilli(millis).atZone(zone).toLocalDateTime().toString()

/** 搜索、回读和记忆整理使用相同的从零开始的序号，压缩检查点不占位置。 */
internal fun Conversation.dialogueMessages(): List<UIMessage> = currentMessages.filter {
    !it.isContextCheckpoint && (it.role == MessageRole.USER || it.role == MessageRole.ASSISTANT)
}

private const val READ_DEFAULT_LIMIT = 2
private const val READ_MAX_LIMIT = 40
private const val PREVIEW_CHARS = 1_000
// 即使每个字符都转义为六个字符，仍给工具的 32 Ki 字符限制留出 JSON 元数据空间。
private const val READ_PAGE_CHARS = 4_000

private fun UIMessage.dialogueText(): String {
    // 先过滤非正文部分，避免每段推理和工具调用都留下一个空行。保留代码缩进。
    val text = parts.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }
    return if (role == MessageRole.ASSISTANT) text.trimStart('\r', '\n') else text
}

internal fun Conversation.readDialogue(
    offset: Int,
    limit: Int = READ_DEFAULT_LIMIT,
    charOffset: Int? = null,
    charLimit: Int? = null,
): JsonObject = buildJsonObject {
    val messages = dialogueMessages()
    val rangeRequested = charOffset != null || charLimit != null
    val start = charOffset ?: 0
    val length = charLimit ?: PREVIEW_CHARS
    require(start >= 0) { "char_offset must be non-negative" }
    require(length > 0) { "char_limit must be positive" }

    put("conversation_id", id.toString())
    put("title", title.ifBlank { "Untitled" })
    put("total", messages.size)
    var next = offset
    var remaining = READ_PAGE_CHARS
    put("messages", buildJsonArray {
        while (next < messages.size && next - offset < limit && remaining > 0) {
            val message = messages[next]
            val text = message.dialogueText()
            val total = text.codePointCount(0, text.length)
            require(start <= total) { "char_offset exceeds message length ($total)" }
            val count = minOf(total - start, length, remaining)
            val from = text.offsetByCodePoints(0, start)
            val to = text.offsetByCodePoints(from, count)
            add(buildJsonObject {
                put("position", next)
                put("role", message.role.name)
                put("date", message.createdAt.toString())
                put("text", text.substring(from, to))
                if (rangeRequested || count < total) {
                    put("total_chars", total)
                    put("char_offset", start)
                    if (start + count < total) put("next_char_offset", start + count)
                }
            })
            remaining -= count
            next++
            if (rangeRequested) break
        }
    })
    if (next < messages.size) put("next_offset", next)
}
