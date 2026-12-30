package me.rerere.ai.util

import kotlinx.serialization.json.JsonObject
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import java.io.File
import java.io.FilterOutputStream
import java.net.URI
import java.util.Base64
import kotlin.uuid.Uuid

private val jsonType = "application/json".toMediaType()

/** Request loggers must not buffer or persist raw recordings and videos. */
abstract class StreamingMediaBody : RequestBody()

/**
 * Send local media directly from disk. Keep only a request-specific marker in the JSON tree
 * so serialization, logging and retries don't make multiple full-size copies of a video.
 */
internal class MediaRequest(messages: List<UIMessage>) {
    private val files = mutableMapOf<String, File>()
    val messages = messages.map { message ->
        val parts = prepareParts(message.parts)
        if (parts === message.parts) message else message.copy(parts = parts)
    }

    private fun prepareParts(parts: List<UIMessagePart>): List<UIMessagePart> {
        var updated: MutableList<UIMessagePart>? = null
        for ((index, part) in parts.withIndex()) {
            val prepared = when (part) {
                is UIMessagePart.Audio -> part.copy(url = prepare(part.url, "audio"))
                is UIMessagePart.Video -> part.copy(url = prepare(part.url, "video"))
                is UIMessagePart.Tool -> {
                    val output = prepareParts(part.output)
                    if (output === part.output) part else part.copy(output = output)
                }
                else -> part
            }
            if (prepared !== part) {
                if (updated == null) updated = parts.toMutableList()
                updated[index] = prepared
            }
        }
        return updated ?: parts
    }

    private fun prepare(url: String, kind: String): String {
        if (!url.startsWith("file:")) return url
        val file = File(URI(url))
        require(file.isFile && file.length() > 0) { "Missing or empty $kind attachment: ${file.name}" }
        val marker = Uuid.random().toString()
        files[marker] = file
        return "data:${mediaMimeType(kind, file.extension)};base64,$marker"
    }

    fun body(request: JsonObject): RequestBody {
        val encoded = json.encodeToString(request)
        if (files.isEmpty()) return encoded.toRequestBody(jsonType)

        val segments = mutableListOf<Pair<ByteArray, File>>()
        var offset = 0
        for (match in Regex(files.keys.joinToString("|")).findAll(encoded)) {
            segments += encoded.substring(offset, match.range.first).toByteArray() to files.getValue(match.value)
            offset = match.range.last + 1
        }
        val tail = encoded.substring(offset).toByteArray()
        return object : StreamingMediaBody() {
            override fun contentType() = jsonType

            override fun contentLength() = tail.size + segments.sumOf { (prefix, file) ->
                prefix.size + ((file.length() + 2) / 3) * 4
            }

            override fun writeTo(sink: BufferedSink) {
                // Closing each encoder writes its padding. Keep the shared HTTP sink open.
                val output = object : FilterOutputStream(sink.outputStream()) {
                    override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
                    override fun close() = Unit
                }
                for ((prefix, file) in segments) {
                    sink.write(prefix)
                    Base64.getEncoder().wrap(output).use { base64 ->
                        file.inputStream().use { it.copyTo(base64) }
                    }
                }
                sink.write(tail)
            }
        }
    }
}

internal fun mediaMimeType(kind: String, extension: String): String = when (val ext = extension.lowercase()) {
    "mp3" -> "audio/mpeg"
    "m4a" -> "audio/mp4"
    "opus", "oga" -> "audio/ogg"
    "m4v" -> "video/mp4"
    "mov" -> "video/quicktime"
    "mkv" -> "video/x-matroska"
    "avi" -> "video/x-msvideo"
    "3gp" -> "$kind/3gpp"
    "mpg" -> "video/mpeg"
    else -> "$kind/$ext"
}

internal data class InlineMedia(val mimeType: String, val data: String) {
    val audioFormat: String
        get() = when (mimeType) {
            "audio/mpeg" -> "mp3"
            "audio/mp4", "audio/x-m4a" -> "m4a"
            "audio/x-wav" -> "wav"
            else -> mimeType.substringAfter('/')
        }
}

internal fun UIMessagePart.inlineMedia(): InlineMedia {
    val url = when (this) {
        is UIMessagePart.Audio -> url
        is UIMessagePart.Video -> url
        else -> error("Expected audio or video")
    }
    val kind = if (this is UIMessagePart.Audio) "audio" else "video"
    require(url.startsWith("data:$kind/") && ";base64," in url) { "Expected inline $kind" }
    return InlineMedia(url.substringAfter("data:").substringBefore(';'), url.substringAfter(";base64,"))
}
