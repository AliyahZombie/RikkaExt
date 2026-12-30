package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.registry.ModelRegistry
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import java.io.File
import java.net.URI

/** 兼容引入音视频模态前已经保存的 Gemini 和 Astra 配置。 */
internal fun Model.effectiveInputModalities(provider: ProviderSetting?): List<Modality> {
    if (customInputModalities || Modality.AUDIO in inputModalities || Modality.VIDEO in inputModalities) {
        return inputModalities
    }
    return if (provider is ProviderSetting.Google) {
        inputModalities + listOf(Modality.AUDIO, Modality.VIDEO)
    } else {
        inputModalities + ModelRegistry.mediaInputs(modelId)
    }
}

internal fun Model.supportsMediaInput(provider: ProviderSetting?, modality: Modality): Boolean =
    provider != null && provider !is ProviderSetting.Claude && modality in effectiveInputModalities(provider)

/** 只改请求副本。本地工作区可以读取原件，切换到文本模型后也能继续处理。 */
internal fun List<UIMessage>.withMediaInputs(
    model: Model,
    provider: ProviderSetting?,
    uploadDir: File?,
    unsupportedMessage: () -> String,
): List<UIMessage> {
    val latest = indexOfLast { it.role == MessageRole.USER && !it.isSynthetic }
    return mapIndexed { index, message ->
        if (message.role != MessageRole.USER ||
            message.parts.none { it is UIMessagePart.Audio || it is UIMessagePart.Video }
        ) {
            return@mapIndexed message
        }
        message.copy(parts = buildList {
            for (part in message.parts) {
                val (modality, url) = when (part) {
                    is UIMessagePart.Audio -> Modality.AUDIO to part.url
                    is UIMessagePart.Video -> Modality.VIDEO to part.url
                    else -> {
                        add(part)
                        continue
                    }
                }
                val native = model.supportsMediaInput(provider, modality)
                val path = uploadDir?.let { mountedUploadPath(it, url) }
                if (path != null) {
                    add(UIMessagePart.Text("[${modality.name.lowercase()} attachment: `$path`]"))
                } else if (!native) {
                    require(index != latest, unsupportedMessage)
                    add(UIMessagePart.Text("[${modality.name.lowercase()} attachment unavailable]"))
                }
                if (native) add(part)
            }
        })
    }
}

internal fun mountedUploadPath(uploadDir: File, url: String): String? {
    if (!url.startsWith("file:")) return null
    val file = runCatching { File(URI(url)).canonicalFile }.getOrNull() ?: return null
    if (file.parentFile != uploadDir.canonicalFile || !file.isFile) return null
    return "/upload/${file.name}"
}
