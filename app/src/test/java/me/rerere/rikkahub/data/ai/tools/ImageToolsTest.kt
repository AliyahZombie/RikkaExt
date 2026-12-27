package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.db.entity.WorkspaceEntity
import me.rerere.search.SearchCommonOptions
import me.rerere.search.SearchServiceOptions
import me.rerere.workspace.WorkspaceLayout
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageToolsTest {
    private val image = UIMessagePart.Image("file:///uploads/tree.jpeg")

    @Test
    fun `image reading is independent of scraping and distillation and only offered with vision`() {
        val settings = Settings(
            searchServices = listOf(SearchServiceOptions.CustomJsOptions()),
            searchServiceSelected = 0,
            searchCommonOptions = SearchCommonOptions(enableResultDistillation = true),
        )
        val tools = createSearchTools(settings)
        val tool = tools.single { it.name == "read_image" }
        assertEquals(listOf("url"), (tool.parameters() as InputSchema.Obj).required)
        assertTrue(tools.single { it.name == "search_web" }.description.contains("read_image"))
        assertFalse(createSearchTools(settings, supportsImageInput = false).any { it.name == "read_image" })
    }

    @Test
    fun `direct extensionless image URLs preserve parameters and return an actual image part`() = runTest {
        val url = "https://images.unsplash.com/photo-1612979168796-bcae1575b8c5?fm=jpg&q=60&w=1080"
        val tool = createReadImageTool {
            assertEquals(url, it.toString())
            image
        }
        val args = buildJsonObject { put("url", url) }
        assertEquals(listOf(UIMessagePart.Text(args.toString()), image), tool.execute(args))
    }

    @Test
    fun `web image tool rejects local files and credentials before loading`() = runTest {
        val tool = createReadImageTool { error("Unexpected request") }
        val blocked = listOf(
            "file:///workspace/tree.jpg",
            "https://user:pass@example.com/tree",
            "http://localhost/tree",
            "http://127.0.0.1/tree",
            "http://169.254.169.254/tree",
            "http://192.168.1.1/tree",
            "http://[::1]/tree",
            "http://[fd00::1]/tree",
        )
        for (url in blocked) {
            val failure = runCatching { tool.execute(buildJsonObject { put("url", url) }) }.exceptionOrNull()
            assertTrue(url, failure is IllegalArgumentException)
        }
    }

    @Test
    fun `size limit is enforced even for a response with unknown length`() {
        val bytes = byteArrayOf(1, 2, 3)
        assertArrayEquals(bytes, Buffer().write(bytes).asResponseBody().readImageBytes())
        val largeBody = Buffer().write(ByteArray(MAX_READ_FILE_BYTES.toInt() + 1)).asResponseBody()
        assertThrows(IllegalArgumentException::class.java) { largeBody.readImageBytes() }
    }

    private fun workspaceTools(vision: Boolean) = createWorkspaceReadTools(
        targets = WorkspaceTargets(
            workspaces = listOf(
                BoundWorkspace(
                    entity = WorkspaceEntity(
                        id = "local",
                        name = "local",
                        root = "local",
                        createdAt = 0,
                        updatedAt = 0,
                        toolApprovals = """{"workspace_read_file":true}""",
                    ),
                    layout = WorkspaceLayout("/workspace", listOf("/workspace")),
                )
            ),
            selectable = false,
        ),
        supportsImageInput = vision,
        readText = { _, _ -> "text" },
        readImage = { _, _ -> image },
    ).associateBy { it.name }

    @Test
    fun `workspace image reads share file approval and absolute path checks`() = runTest {
        val tools = workspaceTools(vision = true)
        val paths = mapOf("workspace_read_image" to "/workspace/tree", "workspace_read_file" to "/workspace/tree.JPG")
        for ((name, path) in paths) {
            val tool = tools.getValue(name)
            val args = buildJsonObject { put("path", path) }
            assertTrue(tool.needsApproval(args))
            assertEquals(listOf(UIMessagePart.Text(args.toString()), image), tool.execute(args))
            val failure = runCatching { tool.execute(buildJsonObject { put("path", "tree.jpg") }) }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException)
        }
    }

    @Test
    fun `text only model retains text reads without reporting image success`() = runTest {
        val tools = workspaceTools(vision = false)
        assertFalse("workspace_read_image" in tools)
        val tool = tools.getValue("workspace_read_file")
        val text = tool.execute(buildJsonObject { put("path", "/workspace/file.txt") })
        assertTrue(text.single() is UIMessagePart.Text)
        val failure = runCatching { tool.execute(buildJsonObject { put("path", "/workspace/tree.jpg") }) }
        assertTrue(failure.exceptionOrNull() is IllegalArgumentException)
    }
}
