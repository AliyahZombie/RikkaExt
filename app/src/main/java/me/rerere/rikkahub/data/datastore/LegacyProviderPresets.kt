package me.rerere.rikkahub.data.datastore

import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ProviderSetting
import java.security.MessageDigest
import kotlin.uuid.Uuid

// 旧版会将预设写入设置和备份。仅移除原样的预设，用户改过的作为自定义提供商保留。
private val legacyPresets = mapOf(
    Uuid.parse("e7277f61-a8e2-47ae-9591-4cd4872754e4") to ("新希望" to "https://www.xinxiwang.org/v1"),
    Uuid.parse("2a05506f-3a59-450a-a493-33a82bc85a81") to ("APIMart" to "https://api.apimart.ai/v1"),
    Uuid.parse("afbc54ad-807e-4455-9594-7d7a546356ad") to ("MaruCode" to "https://api.muteki.site/v1"),
    Uuid.parse("3de58b04-7ac6-4f25-8880-2e2638aeb1d6") to ("STA1N API🍪" to "https://sta1n.ai/v1"),
    Uuid.parse("66b91691-6ea3-43d5-9cbf-256adf719206") to ("小力孩文游AI" to "https://wen.ygxnhzy.cn/v1"),
    Uuid.parse("228e2443-f3bb-4222-970c-2c800aff514d") to ("钠API" to "https://naapi.cc/v1"),
    Uuid.parse("d8a0f36a-4b57-4d6d-9952-cf63bd2fc4e7") to ("Sean AI" to "https://api.seanaiai.org/v1"),
    Uuid.parse("12570f38-c170-4ef6-b92c-d02f5646902a") to ("砂糖酒馆" to "https://ai.ota1245.top/v1"),
)

internal fun ProviderSetting.isUnusedLegacyPreset(): Boolean {
    if (this !is ProviderSetting.OpenAI) return false
    val (presetName, presetUrl) = legacyPresets[id] ?: return false
    val trial = presetName == "Sean AI"
    if (trial && apiKey.isNotEmpty()) {
        // 只保留旧版公共试用密钥的指纹。
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(apiKey.toByteArray()).toHexString()
        if (fingerprint != "8704346e96c1c1e61b779d1027918fa1aabad2edbc01fd83328443415de54e6c") return false
    }
    return this == ProviderSetting.OpenAI(
        id = id,
        name = presetName,
        baseUrl = presetUrl,
        enabled = enabled,
        apiKey = if (trial) apiKey else "",
        models = if (trial) trialModels else emptyList(),
        useResponseApi = presetName == "MaruCode",
        builtIn = builtIn,
        description = description,
        shortDescription = shortDescription,
    )
}

private val trialModels = listOf(
    Model(
        id = Uuid.parse("cf44fe16-8dd3-4eef-9f8a-f5d1dd6dfa85"),
        modelId = "gemini-3.1-pro",
        displayName = "Gemini 3.1 Pro",
        inputModalities = listOf(Modality.TEXT, Modality.IMAGE),
        outputModalities = listOf(Modality.TEXT),
        abilities = listOf(ModelAbility.TOOL, ModelAbility.REASONING),
    ),
    Model(
        id = Uuid.parse("198ce89f-3ced-46e5-be84-0ad011081a9c"),
        modelId = "deepseek-v4.1-flash",
        displayName = "DeepSeek V4.1 Flash",
        inputModalities = listOf(Modality.TEXT),
        outputModalities = listOf(Modality.TEXT),
        abilities = listOf(ModelAbility.TOOL),
    ),
    Model(
        id = Uuid.parse("76744412-36ac-48a8-9f8c-1c4998ecfe58"),
        modelId = "deepseek-v4-pro",
        displayName = "DeepSeek V4 Pro",
        inputModalities = listOf(Modality.TEXT),
        outputModalities = listOf(Modality.TEXT),
        abilities = listOf(ModelAbility.TOOL, ModelAbility.REASONING),
    ),
    Model(
        id = Uuid.parse("3599ef7a-3e13-4950-aee3-974c1940cf63"),
        modelId = "入梦 Flash",
        displayName = "入梦 Flash",
        inputModalities = listOf(Modality.TEXT, Modality.IMAGE),
        outputModalities = listOf(Modality.TEXT),
        abilities = listOf(ModelAbility.TOOL, ModelAbility.REASONING),
    ),
)
