package me.rerere.ai.util

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.providers.openai.ResponseAPI
import me.rerere.ai.provider.providers.openai.ResponseProviderCapabilities
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Base64

class MediaRequestTest {
    @get:Rule val dir = TemporaryFolder()

    @Test
    fun `Responses sends actual local audio bytes in Codex audio_url format`() {
        val audio = dir.newFile("voice.wav").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = request.body!!
            val bytes = Buffer().also { body.writeTo(it) }
            val input = json.parseToJsonElement(bytes.readUtf8()).jsonObject.getValue("input").jsonArray
            val part = input.single().jsonObject.getValue("content").jsonArray.single().jsonObject
            assertEquals("input_audio", part.getValue("type").jsonPrimitive.content)
            assertEquals("data:audio/wav;base64,AQIDBA==", part.getValue("audio_url").jsonPrimitive.content)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"output":[]}""".toResponseBody()).build()
        }.build()
        val part = UIMessagePart.Audio(audio.toURI().toString())
        val media = MediaRequest(listOf(UIMessage(role = MessageRole.USER, parts = listOf(part))))
        val payload = ResponseAPI(client).buildRequestBody(
            ResponseProviderCapabilities(),
            media.messages,
            TextGenerationParams(model = Model(modelId = "gpt-6.3-astra")),
            stream = true,
        )
        val request = Request.Builder().url("https://example.invalid/responses").post(media.body(payload)).build()
        client.newCall(request).execute().close()
    }

    @Test
    fun `streamed uploads have exact padding and length across retries`() {
        val audio = dir.newFile("sample one.m4a").apply { writeBytes(ByteArray(8194) { it.toByte() }) }
        val video = dir.newFile("sample.webm").apply { writeBytes(ByteArray(32000) { it.toByte() }) }
        val media = MediaRequest(listOf(UIMessage(
            role = MessageRole.USER,
            parts = listOf(
                UIMessagePart.Audio(audio.toURI().toString()),
                UIMessagePart.Video(video.toURI().toString()),
            ),
        )))
        val (a, v) = media.messages.single().parts
        val request = media.body(buildJsonObject {
            put("text", "描述视频")
            put("video_url", (v as UIMessagePart.Video).url)
            put("data", a.inlineMedia().data)
        })
        val expected = buildJsonObject {
            put("text", "描述视频")
            put("video_url", "data:video/webm;base64," + Base64.getEncoder().encodeToString(video.readBytes()))
            put("data", Base64.getEncoder().encodeToString(audio.readBytes()))
        }
        assertEquals("m4a", a.inlineMedia().audioFormat)
        repeat(2) {
            val buffer = Buffer()
            request.writeTo(buffer)
            assertEquals(request.contentLength(), buffer.size)
            assertEquals(expected, json.parseToJsonElement(buffer.readUtf8()))
        }
    }
}
