package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import me.rerere.ai.agent.AgentEvent
import me.rerere.ai.agent.AgentHooks
import me.rerere.ai.agent.AgentRequest
import me.rerere.ai.agent.RetryPolicy
import me.rerere.ai.agent.StepRequest
import me.rerere.ai.agent.runAgent
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.ui.ClaudeReasoningMetadata
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.toMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SearchResultDistillerTest {
    private val model = Model(modelId = "claude-sonnet")


    @Test
    fun `buildDistillationMessages keeps raw data in tool_result and puts instruction in trailing user message`() {
        val prefix = listOf(
            UIMessage.system("sys"),
            UIMessage.user("compare A and B"),
        )
        val stepRequest = StepRequest(
            messages = prefix,
            params = TextGenerationParams(model = model, reasoningLevel = ReasoningLevel.HIGH, sessionId = "conv-1"),
        )
        val thinking = UIMessagePart.Reasoning(
            reasoning = "let me search both",
            metadata = ClaudeReasoningMetadata(signature = "sig-123").toMetadata(),
        )
        val toolA = UIMessagePart.Tool(toolCallId = "call-a", toolName = "search_web", input = """{"query":"A"}""")
        val toolB = UIMessagePart.Tool(toolCallId = "call-b", toolName = "search_web", input = """{"query":"B"}""")
        val assistantMsg = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(thinking, toolA, toolB),
            modelId = model.id,
        )

        val result = buildDistillationMessages(
            stepRequest = stepRequest,
            assistantMessage = assistantMsg,
            stepPartsFrom = 0,
            toolCallId = "call-a",
            rawToolPayload = "RAW_RESULTS_A",
            distillationInstruction = "EXTRACT_INSTRUCTION",
        )

        // 前缀与 StepRequest 完全一致
        assertEquals(prefix, result.take(2))
        assertEquals(4, result.size)
        val appendedAssistant = result[2]
        assertEquals(MessageRole.ASSISTANT, appendedAssistant.role)
        assertEquals(thinking, appendedAssistant.parts[0])
        val appendedA = appendedAssistant.parts[1] as UIMessagePart.Tool
        val appendedB = appendedAssistant.parts[2] as UIMessagePart.Tool
        assertEquals("RAW_RESULTS_A", (appendedA.output.single() as UIMessagePart.Text).text)
        assertTrue((appendedB.output.single() as UIMessagePart.Text).text.contains("Deferred"))

        // 提炼指令放在独立 user 角色消息里
        val trailingUser = result[3]
        assertEquals(MessageRole.USER, trailingUser.role)
        assertEquals("EXTRACT_INSTRUCTION", trailingUser.toText())
    }

    @Test
    fun `streaming distiller reuses step prefix, tools, reasoningLevel and sessionId inside runAgent`() = runTest {
        val provider = FakeDistillProvider(
            distillStream = {
                emit(StreamChunk.ReasoningStart("r1"))
                emit(StreamChunk.ReasoningDelta("r1", "filtering noise"))
                emit(StreamChunk.ReasoningEnd("r1"))
                emit(StreamChunk.TextStart("t1"))
                emit(StreamChunk.TextDelta("t1", "Clean fact "))
                emit(StreamChunk.TextDelta("t1", "[citation,example.com](abc123)"))
                emit(StreamChunk.TextEnd("t1"))
                emit(StreamChunk.Finish("stop"))
            }
        )
        val statusFlow = MutableStateFlow<String?>(null)
        val distiller = ContextReusingSearchDistiller(
            provider = provider,
            providerSetting = ProviderSetting.Claude(),
            retryPolicy = RetryPolicy.NONE,
            stream = true,
            statusText = { "Distilling..." },
            processingStatus = { statusFlow },
        )
        val searchTool = Tool(
            name = "search_web",
            description = "search",
            execute = {
                val res = distiller.distill(
                    SearchDistillationRequest(
                        kind = SearchDistillationKind.SEARCH,
                        subject = "test",
                        intent = "get clean fact",
                        rawContent = "huge raw search results",
                    )
                )
                listOf(UIMessagePart.Text(res.text ?: "fallback"))
            }
        )

        val request = AgentRequest(
            provider = provider,
            providerSetting = ProviderSetting.Claude(),
            messages = listOf(UIMessage.user("what is the fact?")),
            tools = listOf(searchTool),
            stream = true,
        )
        val hooks = object : AgentHooks {
            override suspend fun prepareStep(messages: List<UIMessage>): StepRequest = StepRequest(
                messages = listOf(UIMessage.system("system prompt")) + messages,
                params = TextGenerationParams(
                    model = model,
                    reasoningLevel = ReasoningLevel.HIGH,
                    maxTokens = 2048,
                    sessionId = "session-42",
                ),
            )
        }

        val events = runAgent(request, hooks).toList()
        val finished = events.last() as AgentEvent.Finished

        val executedTool = finished.message.getTools().single()
        assertEquals(
            "Clean fact [citation,example.com](abc123)",
            (executedTool.output.single() as UIMessagePart.Text).text,
        )
        // streamRequests[0] 是第一步主请求，[1] 是流式旁路提炼请求，[2] 是主对话最终回答
        assertEquals(3, provider.streamRequests.size)
        val firstMainReq = provider.streamRequests[0]
        val distillReq = provider.streamRequests[1]
        assertEquals(firstMainReq.messages, distillReq.messages.take(firstMainReq.messages.size))
        assertEquals(MessageRole.USER, distillReq.messages.last().role)
        assertEquals(firstMainReq.params.tools, distillReq.params.tools)
        assertEquals(ReasoningLevel.HIGH, distillReq.params.reasoningLevel)
        assertEquals("session-42", distillReq.params.sessionId)
        assertNull(distillReq.params.maxTokens)
        assertNull(statusFlow.value)
    }

    @Test
    fun `non-streaming distiller strips inline think tags`() = runTest {
        val provider = FakeDistillProvider(
            distillResponse = {
                UIMessage.assistant("<think>filtering</think>Extracted line")
            }
        )
        val distiller = ContextReusingSearchDistiller(
            provider = provider,
            providerSetting = ProviderSetting.OpenAI(),
            retryPolicy = RetryPolicy.NONE,
            stream = false,
        )
        var captured: SearchDistillationResult? = null
        runAgentWithTool(provider) {
            captured = distiller.distill(
                SearchDistillationRequest(SearchDistillationKind.SEARCH, "q", "intent", "raw")
            )
        }
        assertEquals("Extracted line", captured?.text)
        assertNull(captured?.fallbackReason)
        assertEquals(1, provider.generateRequests.size)
    }


    @Test
    fun `distiller falls back with diagnostic reason when model emits tool call or throws network error`() = runTest {
        val toolCallProvider = FakeDistillProvider(
            distillResponse = {
                UIMessage(
                    role = MessageRole.ASSISTANT,
                    parts = listOf(UIMessagePart.Tool("c2", "search_web", "{}")),
                )
            }
        )
        val distiller1 = ContextReusingSearchDistiller(
            provider = toolCallProvider,
            providerSetting = ProviderSetting.OpenAI(),
            retryPolicy = RetryPolicy.NONE,
            stream = false,
        )
        var captured1: SearchDistillationResult? = null
        runAgentWithTool(toolCallProvider) {
            captured1 = distiller1.distill(
                SearchDistillationRequest(SearchDistillationKind.SEARCH, "q", "intent", "raw")
            )
        }
        assertNull(captured1?.text)
        assertTrue(captured1?.fallbackReason?.contains("search_web") == true)

        val errorProvider = FakeDistillProvider(
            distillResponse = { throw IOException("timeout") }
        )
        val distiller2 = ContextReusingSearchDistiller(
            provider = errorProvider,
            providerSetting = ProviderSetting.OpenAI(),
            retryPolicy = RetryPolicy.NONE,
            stream = false,
        )
        var captured2: SearchDistillationResult? = null
        runAgentWithTool(errorProvider) {
            captured2 = distiller2.distill(
                SearchDistillationRequest(SearchDistillationKind.SCRAPE, "https://a.com", "intent", "raw")
            )
        }
        assertNull(captured2?.text)
        assertNotNull(captured2?.fallbackReason)
        assertTrue(captured2?.fallbackReason?.contains("timeout") == true)
    }

    @Test
    fun `distiller rethrows cancellation instead of falling back`() = runTest {
        val cancellingProvider = FakeDistillProvider(
            distillResponse = { throw CancellationException("stopped by user") }
        )
        val distiller = ContextReusingSearchDistiller(
            provider = cancellingProvider,
            providerSetting = ProviderSetting.OpenAI(),
            retryPolicy = RetryPolicy.NONE,
            stream = false,
        )
        var cancelled = false
        try {
            runAgentWithTool(cancellingProvider) {
                distiller.distill(
                    SearchDistillationRequest(SearchDistillationKind.SEARCH, "q", "intent", "raw")
                )
            }
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
    }

    private suspend fun runAgentWithTool(
        provider: FakeDistillProvider,
        block: suspend () -> Unit,
    ) {
        val tool = Tool(
            name = "search_web",
            description = "search",
            execute = {
                block()
                listOf(UIMessagePart.Text("ok"))
            },
        )
        runAgent(
            AgentRequest(
                provider = provider,
                providerSetting = ProviderSetting.OpenAI(),
                messages = listOf(UIMessage.user("hi")),
                tools = listOf(tool),
            ),
            object : AgentHooks {
                override suspend fun prepareStep(messages: List<UIMessage>): StepRequest =
                    StepRequest(messages, TextGenerationParams(model = model))
            }
        ).toList()
    }
}

private class FakeDistillProvider(
    private val distillResponse: () -> UIMessage = { UIMessage.assistant("distilled") },
    private val distillStream: (suspend kotlinx.coroutines.flow.FlowCollector<StreamChunk>.() -> Unit)? = null,
) : Provider<ProviderSetting> {
    data class RecordedRequest(val messages: List<UIMessage>, val params: TextGenerationParams)

    val streamRequests = mutableListOf<RecordedRequest>()
    val generateRequests = mutableListOf<RecordedRequest>()
    private var mainStep = 0

    override suspend fun listModels(providerSetting: ProviderSetting): List<Model> = emptyList()

    override suspend fun generateText(
        providerSetting: ProviderSetting,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): TextGenerationResult {
        generateRequests += RecordedRequest(messages, params)
        return TextGenerationResult(
            id = "distill",
            model = params.model.modelId,
            message = distillResponse(),
        )
    }

    override suspend fun streamText(
        providerSetting: ProviderSetting,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): Flow<StreamChunk> {
        streamRequests += RecordedRequest(messages, params)
        val isDistillRequest = messages.lastOrNull()?.role == MessageRole.USER &&
            messages.getOrNull(messages.lastIndex - 1)?.getTools()?.any { it.isExecuted } == true
        if (isDistillRequest && distillStream != null) {
            return flow { distillStream.invoke(this) }
        }
        val currentStep = mainStep++
        return flow {
            if (currentStep == 0) {
                emit(StreamChunk.ToolCallStart("call-1", "search_web"))
                emit(StreamChunk.ToolCallDelta("call-1", inputDelta = """{"query":"test","intent":"get clean fact"}"""))
                emit(StreamChunk.ToolCallEnd("call-1"))
                emit(StreamChunk.Finish("tool_calls"))
            } else {
                emit(StreamChunk.TextStart("t1"))
                emit(StreamChunk.TextDelta("t1", "Final answer"))
                emit(StreamChunk.TextEnd("t1"))
                emit(StreamChunk.Finish("stop"))
            }
        }
    }
}
