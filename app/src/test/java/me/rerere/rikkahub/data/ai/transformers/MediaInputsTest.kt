package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MediaInputsTest {
    @get:Rule val dir = TemporaryFolder()
    private val astra = Model(modelId = "gpt-6.3-astra")
    private val provider = ProviderSetting.OpenAI(useResponseApi = true)

    @Test
    fun `local mount includes exact paths and retains only natively supported media`() {
        val upload = dir.newFolder("upload")
        val audio = UIMessagePart.Audio(upload.resolve("voice.wav").apply { createNewFile() }.toURI().toString())
        val video = UIMessagePart.Video(upload.resolve("clip.mp4").apply { createNewFile() }.toURI().toString())
        val input = listOf(UIMessage(role = MessageRole.USER, parts = listOf(audio, video)))
        val result = input.withMediaInputs(astra, provider, upload) { error("unsupported") }.single()
        assertTrue(result.toText().contains("/upload/voice.wav"))
        assertTrue(result.toText().contains("/upload/clip.mp4"))
        assertTrue(audio in result.parts)
        assertFalse(video in result.parts)
        assertEquals(listOf(audio, video), input.single().parts)
        assertEquals(2, upload.listFiles()!!.size)
        assertNull(mountedUploadPath(upload, dir.newFile("outside.wav").toURI().toString()))
    }

    @Test
    fun `no local mount means no device paths and no silent loss of unsupported current inputs`() {
        val audio = UIMessagePart.Audio("file:///data/upload/voice.wav")
        val messages = listOf(UIMessage(role = MessageRole.USER, parts = listOf(audio)))
        assertEquals(messages, messages.withMediaInputs(astra, provider, null) { "unsupported" })
        assertThrows(IllegalArgumentException::class.java) {
            messages.withMediaInputs(Model(), provider, null) { "unsupported" }
        }
        val history = messages + UIMessage.user("continue")
        assertFalse(history.withMediaInputs(Model(), provider, null) { "unsupported" }.first().toText().contains("/upload"))
        assertFalse(astra.copy(customInputModalities = true).supportsMediaInput(provider, Modality.AUDIO))
        assertTrue(Model(inputModalities = listOf(Modality.VIDEO)).supportsMediaInput(provider, Modality.VIDEO))
    }
}
