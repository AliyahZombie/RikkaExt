package me.rerere.rikkahub.data.ai.tools

import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.common.http.await
import me.rerere.rikkahub.data.files.FilesManager
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import org.koin.java.KoinJavaComponent.getKoin
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

internal const val MAX_READ_FILE_BYTES = 8L * 1024 * 1024

internal fun createReadImageTool(
    load: suspend (HttpUrl) -> UIMessagePart.Image = ::loadWebImage,
) = Tool(
    name = "read_image",
    description = "View a public image directly in your visual context (up to 8 MiB). " +
        "Use a direct HTTP(S) image URL from the user or search results to inspect the actual picture. " +
        "HTML pages are not supported.",
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("url", buildJsonObject {
                    put("type", "string")
                    put("description", "Direct HTTP(S) image URL, including any query parameters.")
                })
            },
            required = listOf("url"),
        )
    },
    execute = { args ->
        val url = args.jsonObject["url"]?.jsonPrimitive?.contentOrNull?.toHttpUrlOrNull()
        require(url != null && url.isAllowedImageUrl()) {
            "Expected a public HTTP(S) image URL without credentials."
        }
        imageToolOutput("url", url.toString(), load(url))
    },
)

internal fun imageToolOutput(key: String, source: String, image: UIMessagePart.Image) = listOf(
    UIMessagePart.Text(buildJsonObject { put(key, source) }.toString()),
    image,
)

private suspend fun loadWebImage(url: HttpUrl): UIMessagePart.Image = withContext(Dispatchers.IO) {
    val client = getKoin().get<OkHttpClient>().newBuilder()
        .callTimeout(30, TimeUnit.SECONDS)
        .addNetworkInterceptor { chain ->
            // 每次重定向都检查实际连接，避免搜索结果中的链接读取设备本地或内网资源。
            val route = checkNotNull(chain.connection()).route()
            val privateConnection = route.proxy.type() == Proxy.Type.DIRECT && !route.socketAddress.address.isPublicImageHost()
            if (privateConnection || !chain.request().url.isAllowedImageUrl()) {
                throw IOException("read_image requires a public image URL.")
            }
            chain.proceed(chain.request())
        }
        .build()
    val request = Request.Builder().url(url).header("Accept", "image/*").build()
    val bytes = client.newCall(request).await().use { response ->
        check(response.isSuccessful) { "Image download failed (HTTP ${response.code})." }
        response.body.readImageBytes()
    }
    saveToolImage(bytes)
}

// 代理连接的远端地址是代理本身，仍应拒绝显式的本地地址。普通域名交给客户端解析。
private fun HttpUrl.isAllowedImageUrl(): Boolean {
    if (username.isNotEmpty() || password.isNotEmpty()) return false
    val name = host.trimEnd('.')
    if (name == "localhost" || name.endsWith(".localhost") || name.endsWith(".local")) return false
    return if (':' in name || name.all { it.isDigit() || it == '.' }) {
        InetAddress.getByName(name).isPublicImageHost()
    } else {
        true
    }
}

private fun InetAddress.isPublicImageHost(): Boolean {
    if (isAnyLocalAddress || isLoopbackAddress || isLinkLocalAddress || isSiteLocalAddress || isMulticastAddress) {
        return false
    }
    val bytes = address
    return if (bytes.size == 16) {
        bytes[0].toInt() and 0xfe != 0xfc // IPv6 unique local
    } else {
        val first = bytes[0].toInt() and 0xff
        first in 1..223 && !(first == 100 && bytes[1].toInt() in 64..127)
    }
}

internal fun ResponseBody.readImageBytes(): ByteArray {
    val source = source()
    // 也限制无 Content-Length、分块传输和解压后的实际大小。
    require(contentLength() <= MAX_READ_FILE_BYTES && !source.request(MAX_READ_FILE_BYTES + 1)) {
        "Image exceeds the 8 MiB limit. Try a smaller version."
    }
    return source.readByteArray()
}

/** 与聊天附件共用受管理的本地文件和各提供商的图片编码流程。 */
internal fun saveToolImage(bytes: ByteArray): UIMessagePart.Image {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val mime = bounds.outMimeType
    require(bounds.outWidth > 0 && bounds.outHeight > 0 && mime != null && mime.startsWith("image/")) {
        "Expected a decodable raster image, such as JPEG, PNG, GIF or WebP."
    }
    val uri = getKoin().get<FilesManager>().createChatFilesByByteArrays(
        listOf(bytes),
        displayName = "image.${mime.substringAfter('/')}",
        mimeType = mime,
    ).single()
    return UIMessagePart.Image(url = uri.toString())
}
