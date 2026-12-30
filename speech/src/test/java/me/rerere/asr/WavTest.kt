package me.rerere.asr

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavTest {
    @Test
    fun `streamed recording header describes mono 16 kHz PCM`() {
        val header = wavHeader(dataSize = 32000, sampleRate = 16000)
        assertEquals(44, header.size)
        val bytes = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(32036, bytes.getInt(4))
        assertEquals(1, bytes.getShort(22).toInt())
        assertEquals(16000, bytes.getInt(24))
        assertEquals(32000, bytes.getInt(28))
        assertEquals(16, bytes.getShort(34).toInt())
        assertEquals(32000, bytes.getInt(40))
        val pcm = ByteArray(32000) { it.toByte() }
        assertArrayEquals(header + pcm, pcm16ToWav(pcm, 16000))
    }
}
