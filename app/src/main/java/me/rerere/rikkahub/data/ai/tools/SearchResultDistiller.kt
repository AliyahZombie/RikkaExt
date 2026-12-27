package me.rerere.rikkahub.data.ai.tools

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import me.rerere.ai.agent.RetryPolicy
import me.rerere.ai.agent.StepRequest
import me.rerere.ai.agent.ToolExecutionContext
import me.rerere.ai.agent.withRetry
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.StreamChunkHandler
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.finishReasoning
import me.rerere.rikkahub.data.ai.compressionSummaryOrNull
import me.rerere.rikkahub.data.ai.prompts.DEFAULT_SEARCH_DISTILLATION_PROMPT

private const val TAG = "SearchResultDistiller"

// 旁路提炼喂给模型的原始输入上限，防止极端大网页直接撑爆旁路请求本身
internal const val MAX_DISTILL_INPUT_CHARS = 120_000

private const val OTHER_TOOL_STUB =
    "(Deferred during this extraction pass. Ignore this tool call and focus solely on the target tool result.)"

/**
 * 旁路提炼结果。
 *
 * [text] 非空表示提炼成功；为空表示降级，[fallbackReason] 记录降级原因供本地诊断查看。
 */
data class SearchDistillationResult(
    val text: String? = null,
    val fallbackReason: String? = null,
)

/**
 * 旁路提炼搜索/抓取原始结果。
 *
 * 默认沿用主对话本步的完整前缀。配置快速模型时只发送结果和提炼意图，发起一次不进入主历史的请求。
 */
fun interface SearchResultDistiller {
    suspend fun distill(request: SearchDistillationRequest): SearchDistillationResult
}

enum class SearchDistillationKind {
    SEARCH,
    SCRAPE,
}

data class SearchDistillationRequest(
    val kind: SearchDistillationKind,
    val subject: String,
    val intent: String,
    val rawContent: String,
)

class ContextReusingSearchDistiller(
    private val provider: Provider<ProviderSetting>,
    private val providerSetting: ProviderSetting,
    private val retryPolicy: RetryPolicy,
    private val stream: Boolean = true,
    private val model: Model? = null,
    private val reasoningLevel: ReasoningLevel = ReasoningLevel.AUTO,
    private val customPrompt: String = "",
    private val statusText: () -> String = { "Distilling search results..." },
    private val processingStatus: () -> MutableStateFlow<String?>? = { null },
) : SearchResultDistiller {
    override suspend fun distill(request: SearchDistillationRequest): SearchDistillationResult {
        val toolContext = currentCoroutineContext()[ToolExecutionContext] ?: run {
            logDebug("No ToolExecutionContext in coroutine; falling back to compact raw result")
            return SearchDistillationResult(fallbackReason = "Missing ToolExecutionContext")
        }

        val statusFlow = processingStatus()
        val label = statusText()
        statusFlow?.value = label
        return try {
            val stepRequest = toolContext.stepRequest()
            val rawToolPayload = clipRawForDistillation(request.rawContent)
            val instruction = buildDistillationInstruction(request, customPrompt)
            val messages = if (model != null) {
                listOf(UIMessage.user("$instruction\n\nSearch results:\n$rawToolPayload"))
            } else {
                buildDistillationMessages(
                    stepRequest = stepRequest,
                    assistantMessage = toolContext.assistantMessage,
                    stepPartsFrom = toolContext.stepPartsFrom,
                    toolCallId = toolContext.toolCallId,
                    rawToolPayload = rawToolPayload,
                    distillationInstruction = instruction,
                )
            }
            val params = if (model != null) {
                TextGenerationParams(
                    model = model,
                    reasoningLevel = reasoningLevel,
                    customHeaders = model.customHeaders,
                    customBody = model.customBodies,
                    sessionId = stepRequest.params.sessionId,
                )
            } else {
                // Keep the full conversation request prefix to reuse its prompt cache.
                stepRequest.params.copy(maxTokens = null)
            }
            val responseMessage = withRetry(
                policy = retryPolicy,
                onRetry = { logWarn("Search distillation failed, retrying in ${it.delay}", it.cause) },
            ) {
                requestDistillation(messages, params)
            }
            if (responseMessage.getTools().isNotEmpty()) {
                val names = responseMessage.getTools().joinToString(", ") { it.toolName }
                logWarn("Distillation emitted tool calls ($names); falling back to compact raw result")
                return SearchDistillationResult(fallbackReason = "Model called tools instead of distilling: $names")
            }
            val distilled = responseMessage.compressionSummaryOrNull()
            if (distilled.isNullOrBlank()) {
                logWarn("Distillation returned empty output; falling back to compact raw result")
                SearchDistillationResult(fallbackReason = "Model returned empty distillation output")
            } else {
                SearchDistillationResult(text = distilled)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logWarn("Search distillation failed; falling back to compact raw result", e)
            val reason = "${e.javaClass.simpleName}: ${e.message?.take(200).orEmpty()}".trimEnd(':', ' ')
            SearchDistillationResult(fallbackReason = reason)
        } finally {
            if (statusFlow?.value == label) {
                statusFlow.value = null
            }
        }
    }

    /**
     * 与主对话保持相同的流式/非流式通道：部分中转网关或推理模型仅对 stream=true 稳定，
     * 复用 streamText + StreamChunkHandler 可避免非流式超时或兼容性报错。
     */
    private suspend fun requestDistillation(
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): UIMessage {
        if (!stream) {
            return provider.generateText(providerSetting, messages, params).message
        }
        val handler = StreamChunkHandler(params.model)
        var current = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = emptyList(),
            modelId = params.model.id,
        )
        provider.streamText(providerSetting, messages, params).collect { chunk ->
            current = handler.handle(listOf(current), chunk).single()
        }
        return current.finishReasoning()
    }
}

/**
 * 组装旁路提炼请求的消息列表。
 *
 * 将本步已发给模型的前缀 [StepRequest.messages] 原样保留以命中提示词缓存；
 * 随后追加本步生成的 assistant 消息（保留原本的 thinking 签名与 tool_use）及其原始 tool_result，
 * 最后追加一条显式的 `user` 指令消息下达提炼要求（与中途压缩 `requestCompressionSummary` 相同模式）。
 *
 * 把提炼指令放在 `user` 角色而不是混在 `tool_result` 数据里，可以避免强指令层级模型将
 * `tool_result` 中的指令当成不可信网页注入而忽略“禁止调用工具”约束。
 */
internal fun buildDistillationMessages(
    stepRequest: StepRequest,
    assistantMessage: UIMessage,
    stepPartsFrom: Int,
    toolCallId: String,
    rawToolPayload: String,
    distillationInstruction: String,
): List<UIMessage> {
    val start = stepPartsFrom.coerceIn(0, assistantMessage.parts.size)
    val stepParts = assistantMessage.parts.drop(start).map { part ->
        if (part is UIMessagePart.Tool) {
            val outputText = if (part.toolCallId == toolCallId) {
                rawToolPayload
            } else {
                OTHER_TOOL_STUB
            }
            part.copy(output = listOf(UIMessagePart.Text(outputText)))
        } else {
            part
        }
    }
    val hasTargetTool = stepParts.any { it is UIMessagePart.Tool && it.toolCallId == toolCallId }
    if (!hasTargetTool) {
        return stepRequest.messages + UIMessage.user("$distillationInstruction\n\n$rawToolPayload")
    }
    val syntheticStepMessage = UIMessage(
        role = MessageRole.ASSISTANT,
        parts = stepParts,
        modelId = assistantMessage.modelId,
    )
    return stepRequest.messages + syntheticStepMessage + UIMessage.user(distillationInstruction)
}

internal fun clipRawForDistillation(rawContent: String): String =
    if (rawContent.length > MAX_DISTILL_INPUT_CHARS) {
        rawContent.take(MAX_DISTILL_INPUT_CHARS) +
            "\n\n[Raw content truncated at $MAX_DISTILL_INPUT_CHARS characters for extraction]"
    } else {
        rawContent
    }

internal fun buildDistillationInstruction(request: SearchDistillationRequest, customPrompt: String = ""): String =
    (customPrompt.ifBlank { DEFAULT_SEARCH_DISTILLATION_PROMPT })
        .replace("{{kind}}", request.kind.name.lowercase())
        .replace("{{subject}}", request.subject)
        .replace("{{intent}}", request.intent)

private fun logDebug(message: String) {
    try {
        Log.d(TAG, message)
    } catch (_: Throwable) {
    }
}

private fun logWarn(message: String, cause: Throwable? = null) {
    try {
        if (cause != null) Log.w(TAG, message, cause) else Log.w(TAG, message)
    } catch (_: Throwable) {
    }
}

