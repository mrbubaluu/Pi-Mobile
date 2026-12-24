package dev.pimobile

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.buffer
import okio.source
import org.commonmark.node.AbstractVisitor
import org.commonmark.node.Link
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

internal const val MaxChatImages = 3
private const val MaxUploadBytes = 800 * 1024
private const val MaxDownloadBytes = 5L * 1024 * 1024
private const val MaxSourceBytes = 24L * 1024 * 1024
internal val privateImagePath = Regex("/v1/images/[A-Za-z0-9_-]{24}")
private val imageTypes = setOf("image/jpeg", "image/png", "image/gif", "image/webp")

internal class DraftImage(val jpeg: ByteArray, val thumbnail: Bitmap) {
    fun rpcContent(): JSONObject = JSONObject().put("type", "image").put("mimeType", "image/jpeg")
        .put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))
}

private fun scaledSize(width: Int, height: Int, edge: Int): Pair<Int, Int> {
    val factor = (edge.toDouble() / maxOf(width, height)).coerceAtMost(1.0)
    return (width * factor).toInt().coerceAtLeast(1) to (height * factor).toInt().coerceAtLeast(1)
}

private fun decodePreview(data: ByteArray, edge: Int): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(data, 0, data.size, options)
    if (options.outMimeType !in imageTypes || options.outWidth <= 0 || options.outHeight <= 0) return null
    val largest = maxOf(options.outWidth, options.outHeight)
    options.inSampleSize = 1
    while (largest / options.inSampleSize > edge) options.inSampleSize *= 2
    options.inJustDecodeBounds = false
    return BitmapFactory.decodeByteArray(data, 0, data.size, options)?.let { bitmap ->
        val (w,h) = scaledSize(bitmap.width, bitmap.height, edge)
        if (w == bitmap.width && h == bitmap.height) bitmap
        else Bitmap.createScaledBitmap(bitmap, w, h, true).also { bitmap.recycle() }
    }
}

internal fun prepareChatImage(resolver: ContentResolver, uri: Uri): DraftImage {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
    val data = resolver.openInputStream(uri)?.source()?.buffer()?.use {
        require(!it.request(MaxSourceBytes + 1))
        it.readByteArray()
    } ?: throw IOException("No se pudo leer la imagen")
    val bitmap = if (Build.VERSION.SDK_INT >= 28) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(data))) { decoder, info, _ ->
            val (w,h) = scaledSize(info.size.width, info.size.height, 1600)
            decoder.setTargetSize(w,h)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } else decodePreview(data, 1600) ?: throw IOException("No se pudo decodificar la imagen")
    try {
        val out = ByteArrayOutputStream()
        for (quality in listOf(88, 72, 55, 38)) {
            out.reset()
            if (bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out) && out.size() <= MaxUploadBytes) {
                val jpeg = out.toByteArray()
                return DraftImage(jpeg, checkNotNull(decodePreview(jpeg, 180)))
            }
        }
        throw IOException("La imagen supera el tamaño máximo")
    } finally { bitmap.recycle() }
}

internal data class ExternalChatImage(val url: HttpUrl, val description: String)
private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "gif")

internal fun imageLinks(document: org.commonmark.node.Node): List<ExternalChatImage> {
    val links = linkedMapOf<HttpUrl, ExternalChatImage>()
    fun add(destination: String, markdownImage: Boolean) {
        if (links.size >= 4 || destination.length > 4096 || !destination.startsWith("https://", true) ||
            destination.any { it.isISOControl() || it.isWhitespace() || it == '\\' }) return
        val url = destination.toHttpUrlOrNull()?.newBuilder()?.fragment(null)?.build() ?: return
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return
        if (!markdownImage && url.encodedPath.substringAfterLast('.', "").lowercase() !in imageExtensions) return
        links[url] = ExternalChatImage(url, "Imagen de ${url.host}")
    }
    document.accept(object : AbstractVisitor() {
        override fun visit(image: org.commonmark.node.Image) = add(image.destination, true)
        private var inLink = false
        override fun visit(link: Link) {
            add(link.destination, false)
            inLink = true
            super.visit(link)
            inLink = false
        }
        override fun visit(text: org.commonmark.node.Text) {
            if (!inLink) webLinks(text.literal) { url, _, _ -> add(url, false) }
        }
    })
    return links.values.toList()
}

private val imageWebClient by lazy {
    OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .callTimeout(15, TimeUnit.SECONDS).build()
}

internal data class ChatImageResult(val bitmap: Bitmap? = null, val expired: Boolean = false)

internal suspend fun downloadChatImage(client: OkHttpClient, request: Request): ChatImageResult =
    suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        call.timeout().timeout(15, TimeUnit.SECONDS)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resume(ChatImageResult())
            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use {
                        if (response.code == 404) return@use ChatImageResult(expired = true)
                        val body = response.body
                        val mime = body?.contentType()?.let { "${it.type}/${it.subtype}" }
                        if (!response.isSuccessful || body == null || mime !in imageTypes ||
                            body.contentLength() > MaxDownloadBytes || body.source().request(MaxDownloadBytes + 1)) {
                            return@use ChatImageResult()
                        }
                        ChatImageResult(decodePreview(body.source().readByteArray(), 1440))
                    }
                } catch (_: IOException) { ChatImageResult() }
                catch (_: IllegalArgumentException) { ChatImageResult() }
                continuation.resume(result)
            }
        })
    }

@Composable
internal fun PrivateChatImages(vm: Chat, paths: List<String>) {
    if (!vm.ready) return
    paths.filter(privateImagePath::matches).distinct().take(4).forEach { path ->
        key(vm, vm.current, path) {
            ChatImagePreview("Imagen del chat", autoLoad = true) { vm.loadImage(path) }
        }
    }
}

@Composable
internal fun ExternalChatImages(links: List<ExternalChatImage>) {
    links.forEach { link ->
        key(link.url) {
            ChatImagePreview(link.description, autoLoad = false) {
                downloadChatImage(imageWebClient, Request.Builder().url(link.url).header("Accept", "image/*").build())
            }
        }
    }
}

@Composable
private fun ChatImagePreview(label: String, autoLoad: Boolean, load: suspend () -> ChatImageResult) {
    var requested by remember { mutableStateOf(autoLoad) }
    var result by remember { mutableStateOf<ChatImageResult?>(null) }
    LaunchedEffect(requested) { if (requested) result = load() }
    val image = result
    when {
        !requested -> TextButton(onClick = { requested = true }) { Text("Ver ${label.replaceFirstChar { it.lowercase() }}") }
        image == null -> Box(Modifier.fillMaxWidth().height(72.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(21.dp), strokeWidth = 2.dp)
        }
        image.bitmap != null -> {
            val bitmap = remember(image.bitmap) { image.bitmap.asImageBitmap() }
            Image(bitmap, label, Modifier.padding(vertical = 5.dp).fillMaxWidth().heightIn(max = 380.dp)
                .clip(RoundedCornerShape(12.dp)))
        }
        else -> Text(if (image.expired && autoLoad) "La vista previa de esta imagen ha caducado" else "No se pudo cargar la imagen",
            color = Muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 5.dp))
    }
}
