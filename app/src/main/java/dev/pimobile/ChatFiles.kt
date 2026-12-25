package dev.pimobile

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okio.BufferedSink
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal const val MaxChatFiles = 3
private const val MaxFileBytes = 20L * 1024 * 1024
internal data class DraftFile(val id:String,val name:String)
internal class UploadError(message:String): IOException(message)

internal suspend fun uploadChatFile(client:OkHttpClient, host:String, token:String, session:String,
                                    resolver:ContentResolver, uri:Uri):DraftFile {
    if (uri.scheme != ContentResolver.SCHEME_CONTENT) throw UploadError("No se pudo abrir el archivo")
    val name = withContext(Dispatchers.IO) {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE),null,null,null)?.use { row ->
            if (!row.moveToFirst()) null else {
                val size = row.getColumnIndex(OpenableColumns.SIZE)
                if (size >= 0 && !row.isNull(size) && row.getLong(size) > MaxFileBytes)
                    throw UploadError("El archivo supera 20 MiB")
                val col = row.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (col >= 0) row.getString(col) else null
            }
        }.orEmpty().take(200).ifBlank { "archivo" }
    }
    val body = object:RequestBody() {
        override fun contentType() = "application/octet-stream".toMediaType()
        override fun isOneShot() = true
        override fun writeTo(sink:BufferedSink) {
            val input = resolver.openInputStream(uri) ?: throw UploadError("No se pudo leer el archivo")
            input.use {
                val buffer = ByteArray(8192)
                var bytes = 0L
                while (true) {
                    val count = it.read(buffer)
                    if (count == -1) break
                    bytes += count
                    if (bytes > MaxFileBytes) throw UploadError("El archivo supera 20 MiB")
                    sink.write(buffer,0,count)
                }
            }
        }
    }
    val url = "https://$host/v1/uploads/$session".toHttpUrl().newBuilder().addQueryParameter("name",name).build()
    val request = Request.Builder().url(url).header("Authorization","Bearer $token").post(body).build()
    return suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        call.timeout().timeout(120,TimeUnit.SECONDS)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object:Callback {
            override fun onFailure(call:Call,e:IOException) = continuation.resumeWithException(
                if (e is UploadError) e else UploadError("No se pudo subir el archivo"))
            override fun onResponse(call:Call,response:Response) {
                val result = runCatching {
                    response.use {
                        if (it.code != 201) throw UploadError(when(it.code) {
                            413 -> "El archivo supera 20 MiB"
                            507 -> "El espacio de adjuntos del servidor está lleno"
                            409 -> "La conversación ha cambiado o no admite adjuntos ahora"
                            else -> "No se pudo subir el archivo"
                        })
                        val data = JSONObject(it.body?.string().orEmpty())
                        DraftFile(data.getString("id"),data.getString("name"))
                    }
                }
                continuation.resumeWith(result)
            }
        })
    }
}
