package me.rerere.rikkahub.data.datastore

import androidx.datastore.preferences.core.mutablePreferencesOf
import me.rerere.ai.provider.CustomHeader
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import kotlin.uuid.Uuid

class LegacyProviderPresetsTest {
    private val preset = ProviderSetting.OpenAI(
        id = Uuid.parse("2a05506f-3a59-450a-a493-33a82bc85a81"),
        name = "APIMart",
        baseUrl = "https://api.apimart.ai/v1",
        builtIn = true,
    )

    @Test
    fun `loading old settings drops unused presets without readding them`() {
        val preferences = mutablePreferencesOf()
        val disabledPreset = preset.copy(
            id = Uuid.parse("afbc54ad-807e-4455-9594-7d7a546356ad"),
            name = "MaruCode",
            baseUrl = "https://api.muteki.site/v1",
            useResponseApi = true,
            enabled = false,
        )
        preferences.putSettings(Settings(providers = listOf(preset, disabledPreset)))
        val restored = preferences.toSettings().normalized().normalized()
        assertEquals(DEFAULT_PROVIDERS.map { it.id }, restored.providers.map { it.id })
    }

    @Test
    fun `new settings contain no sponsored providers`() {
        val removed = setOf("APIMart", "MaruCode", "新希望", "Sean AI", "STA1N API🍪", "钠API", "小力孩文游AI", "砂糖酒馆")
        assertFalse(Settings().normalized().providers.any { it.name in removed })
    }

    @Test
    fun `customized presets and manually created providers stay editable`() {
        listOf(
            preset.copy(id = Uuid.random()),
            preset.copy(apiKey = "user-key"),
            preset.copy(baseUrl = "https://example.com/v1"),
            preset.copy(name = "My provider"),
            preset.copy(models = listOf(Model(modelId = "custom"))),
            preset.copy(customHeaders = listOf(CustomHeader("X-Test", "value"))),
        ).forEach { provider ->
            val preferences = mutablePreferencesOf()
            preferences.putSettings(Settings(providers = listOf(provider)))
            val saved = preferences.toSettings()
            val restored = saved.normalized().providers.single { it.id == provider.id }
            assertEquals(saved.providers.single(), restored)
            assertFalse(restored.builtIn)
            assertEquals(ProviderCategory.CUSTOM, restored.category)
        }
    }
}
