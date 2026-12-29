package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Test

class ConversationExportTest {
    @Test
    fun `low density watch screen exports at fixed high density`() {
        val watch200Dpi = exportImageDensity(Density(density = 1.25f, fontScale = 1f))
        assertEquals(3f, watch200Dpi.density, 0.0001f)
        assertEquals(1f, watch200Dpi.fontScale, 0.0001f)

        val watch80Dpi = exportImageDensity(Density(density = 0.5f, fontScale = 0.85f))
        assertEquals(3f, watch80Dpi.density, 0.0001f)
        assertEquals(1f, watch80Dpi.fontScale, 0.0001f)
    }

    @Test
    fun `high density phone keeps consistent density and preserves large font scale`() {
        val largeFontPhone = exportImageDensity(Density(density = 4f, fontScale = 1.3f))
        assertEquals(3f, largeFontPhone.density, 0.0001f)
        assertEquals(1.3f, largeFontPhone.fontScale, 0.0001f)
    }
}
