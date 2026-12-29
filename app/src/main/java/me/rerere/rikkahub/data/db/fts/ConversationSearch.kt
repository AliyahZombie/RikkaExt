package me.rerere.rikkahub.data.db.fts

import me.rerere.rikkahub.utils.JsonInstant
import java.time.LocalDateTime
import java.time.ZoneId

internal enum class ConversationSearchSort { RELEVANCE, NEWEST, OLDEST }

internal data class ChatTimeRange(
    val after: LocalDateTime? = null,
    val before: LocalDateTime? = null,
    val zone: ZoneId = ZoneId.systemDefault(),
) {
    init {
        require(after == null || before == null || after < before) { "after must be earlier than before" }
    }

    val afterMillis = after?.atZone(zone)?.toInstant()?.toEpochMilli()
    val beforeMillis = before?.atZone(zone)?.toInstant()?.toEpochMilli()
}

private val keyword = Regex("""[a-zA-Z0-9]+|[\p{L}\p{N}&&[^a-zA-Z0-9]]+""")

internal data class ConversationSearch(
    val query: String,
    val range: ChatTimeRange = ChatTimeRange(),
    val conversationId: String? = null,
    val sort: ConversationSearchSort = ConversationSearchSort.RELEVANCE,
    val offset: Int = 0,
    val limit: Int = 10,
) {
    // 只把字母和数字送给 MATCH。用引号按词/连续字串查，不展开拼音或前缀。
    val terms = keyword.findAll(query).map { it.value }
        .filterNot { it == "OR" || it == "AND" }
        .map { it.lowercase() }.distinct().take(13).toList()

    init {
        require(terms.isNotEmpty()) { "Provide at least one keyword containing letters or digits" }
        require(terms.size <= 12 && terms.all { it.length <= 128 }) { "Use up to 12 short keywords" }
    }

    // 全局搜索按会话翻页，指定会话后按命中消息翻页。
    val chatOffset get() = if (conversationId == null) offset else 0
    val hitOffset get() = if (conversationId == null) 0 else offset
    val hitLimit get() = if (conversationId == null) 3 else limit

    fun bindings(assistantIds: List<String>) = arrayOf<Any?>(
        JsonInstant.encodeToString(terms),
        JsonInstant.encodeToString(assistantIds), conversationId,
        terms.joinToString(" OR ") { "\"$it\"" },
        range.after?.toString(), range.before?.toString(),
        range.afterMillis, range.beforeMillis,
        limit, chatOffset, hitOffset, hitOffset.toLong() + hitLimit,
    )

    /**
     * FTS 仍与搜索页共用，查到候选后核对原文（排除拼音同音字）和当前分支。
     * 先按会话统计跨消息/标题的关键词覆盖率，再给本页的对话编号，避免给全库消息计算序号。
     * dialogue 的筛选条件和 Conversation.dialogueMessages 保持一致。
     */
    fun sql(): String {
        val chatOrder = when (sort) {
            ConversationSearchSort.RELEVANCE -> "coverage DESC, title_match DESC, best_rank, latest DESC"
            ConversationSearchSort.NEWEST -> "latest DESC"
            ConversationSearchSort.OLDEST -> "earliest"
        }
        val hitOrder = when (sort) {
            ConversationSearchSort.RELEVANCE -> "COUNT(*) DESC, h.score, h.sent DESC"
            ConversationSearchSort.NEWEST -> "h.sent DESC"
            ConversationSearchSort.OLDEST -> "h.sent"
        }
        return """
            WITH terms AS (SELECT value AS word FROM json_each(?1)),
            scope AS (
                SELECT id, title, update_at FROM conversationentity
                WHERE assistant_id IN (SELECT value FROM json_each(?2))
                  AND (?3 IS NULL OR id = ?3)
            ),
            selected AS NOT MATERIALIZED (
                SELECT id, conversation_id, node_index,
                       json_extract(messages, '$[' || select_index || '].id') AS message_id,
                       json_extract(messages, '$[' || select_index || '].createdAt') AS sent,
                       json_extract(messages, '$[' || select_index || '].role') AS role
                FROM message_node
                WHERE select_index >= 0 AND json_valid(messages)
                  AND role IN ('user','assistant')
                  AND NOT coalesce(json_extract(messages, '$[' || select_index || '].isContextCheckpoint'), 0)
            ),
            hits AS (
                SELECT c.id, f.rowid AS fid, n.id AS node, t.word, f.rank AS score, n.sent
                FROM message_fts f
                JOIN scope c ON c.id = f.conversation_id
                JOIN selected n ON n.id = f.node_id AND n.conversation_id = c.id AND n.message_id = f.message_id
                JOIN terms t ON instr(lower(f.text), t.word) > 0
                WHERE f.text MATCH ?4
                  AND (?5 IS NULL OR n.sent >= ?5) AND (?6 IS NULL OR n.sent < ?6)
                UNION ALL
                SELECT c.id, NULL, NULL, t.word, 0, strftime('%Y-%m-%dT%H:%M:%f', c.update_at / 1000.0, 'unixepoch', 'localtime')
                FROM scope c JOIN terms t ON instr(lower(c.title), t.word) > 0
                WHERE (?7 IS NULL OR c.update_at >= ?7) AND (?8 IS NULL OR c.update_at < ?8)
            ),
            grouped AS (
                SELECT id, COUNT(DISTINCT word) AS coverage, MAX(fid IS NULL) AS title_match,
                       MIN(score) AS best_rank, COUNT(DISTINCT fid) AS hit_count,
                       COALESCE(MAX(CASE WHEN fid IS NOT NULL THEN sent END), MAX(sent)) AS latest,
                       COALESCE(MIN(CASE WHEN fid IS NOT NULL THEN sent END), MIN(sent)) AS earliest
                FROM hits GROUP BY id
            ),
            page AS (
                SELECT *, row_number() OVER (ORDER BY $chatOrder, id) AS priority
                FROM grouped ORDER BY priority LIMIT ?9 OFFSET ?10
            ),
            ranked AS (
                SELECT h.id, h.fid, h.node, h.sent, MIN(h.word) AS word,
                       row_number() OVER (PARTITION BY h.id ORDER BY $hitOrder, h.fid) AS ordinal
                FROM hits h JOIN page p ON p.id = h.id WHERE h.fid IS NOT NULL
                GROUP BY h.id, h.fid
            ),
            dialogue AS (
                SELECT n.id, n.role,
                       row_number() OVER (PARTITION BY n.conversation_id ORDER BY n.node_index) - 1 AS position
                FROM page p CROSS JOIN selected n ON p.id = n.conversation_id
                WHERE p.hit_count > 0
            )
            SELECT p.id, c.title, c.update_at, p.title_match, p.hit_count, d.position, d.role, r.sent,
                   substr(f.text, max(1, instr(lower(f.text), r.word) - 60), 180)
            FROM page p JOIN scope c ON c.id = p.id
            LEFT JOIN ranked r ON r.id = p.id AND r.ordinal > ?11 AND r.ordinal <= ?12
            LEFT JOIN dialogue d ON d.id = r.node
            LEFT JOIN message_fts f ON f.rowid = r.fid
            ORDER BY p.priority, r.ordinal
        """.trimIndent()
    }
}

internal data class ConversationMatch(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val titleMatch: Boolean,
    val hitCount: Int,
    val hits: MutableList<DialogueHit> = mutableListOf(),
)

internal data class DialogueHit(val position: Int, val role: String, val date: String, val snippet: String)
