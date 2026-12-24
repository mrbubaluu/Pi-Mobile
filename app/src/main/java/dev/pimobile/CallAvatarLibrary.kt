package dev.pimobile

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.drawable.Animatable
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.annotation.DrawableRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.math.roundToInt

internal data class CallAvatar(
    val id: String,
    val name: String,
    @DrawableRes val art: Int = 0,
    val gif: File? = null,
    val crop: AvatarCrop? = null
)

internal data class AvatarGifImage(val drawable: Drawable, val aspect: Float)
internal class PreparedAvatarGif(val file: File, val name: String, val image: AvatarGifImage) {
    fun discard() { file.delete() }
}

internal val ChatOnlyAvatar = CallAvatar("off", "Solo chat")
internal val CallAvatarPresets = listOf(
    CallAvatar("orbit", "Órbita azul", R.drawable.avatar_orbit),
    CallAvatar("cloud", "Nube", R.drawable.avatar_cloud),
    CallAvatar("bot", "Pi Bot", R.drawable.avatar_bot),
    CallAvatar("ember", "Brasa", R.drawable.avatar_ember),
    ChatOnlyAvatar
)
internal const val MaxAvatarGifs = 12
private const val MaxGifBytes = 8 * 1024 * 1024
private const val MaxGifSide = 1024
private val gifId = Regex("[a-f0-9-]{36}")

internal class AvatarImportException(message: String) : IOException(message)

/** Device-local gallery. Neither the source URI nor the GIF goes into a chat or to the server. */
internal class CallAvatarLibrary(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("call-avatars", Context.MODE_PRIVATE)
    private val folder = File(app.noBackupFilesDir, "call-avatars")
    var gifs by mutableStateOf(loadGifs())
        private set
    var selected by mutableStateOf(avatar(prefs.getString("selected", null)))
        private set

    fun avatar(id: String?): CallAvatar = CallAvatarPresets.find { it.id == id }
        ?: gifs.find { it.id == id } ?: CallAvatarPresets.first()

    fun select(id: String) {
        selected = avatar(id)
        prefs.edit().putString("selected", selected.id).apply()
    }

    suspend fun prepareGif(uri: Uri): PreparedAvatarGif {
        checkSpace()
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) throw AvatarImportException("Elige un archivo GIF del dispositivo.")
        var staged: File? = null
        try {
            return withContext(Dispatchers.IO) {
                val resolver = app.contentResolver
                val temp = File.createTempFile("avatar-", ".part", app.cacheDir).also { staged = it }
                val source = resolver.openInputStream(uri) ?: throw IOException("No se pudo leer el GIF")
                source.use { input ->
                    temp.outputStream().use { output ->
                        val buffer = ByteArray(8192)
                        var total = 0
                        while (true) {
                            ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            total += n
                            if (total > MaxGifBytes) throw AvatarImportException("El GIF supera los 8 MB.")
                            output.write(buffer, 0, n)
                        }
                    }
                }
                // Validate the GIF and prepare the animated crop preview from the private copy.
                val image = try {
                    loadAvatarGif(app, temp, edge = 512, animate = true)
                } catch (e: AvatarImportException) { throw e }
                catch (_: IOException) { throw AvatarImportException("No se pudo leer ese GIF. Prueba con otro archivo.") }
                PreparedAvatarGif(temp, displayName(resolver, uri), image)
            }
        } catch (e: Exception) {
            // Even cancellation after decoding but before delivery to the editor discards the draft.
            withContext(NonCancellable + Dispatchers.IO) { staged?.delete() }
            throw e
        }
    }

    fun saveGif(draft: PreparedAvatarGif, crop: AvatarCrop): CallAvatar {
        checkSpace()
        val id = UUID.randomUUID().toString()
        val target = File(folder, "$id.gif")
        if ((!folder.isDirectory && !folder.mkdirs()) || !draft.file.renameTo(target)) {
            throw AvatarImportException("No se pudo guardar el GIF. Vuelve a importarlo si el problema continúa.")
        }
        val entry = CallAvatar(id, draft.name, gif = target, crop = crop.constrained(draft.image.aspect))
        gifs = gifs + entry
        saveGallery()
        return entry
    }

    private fun checkSpace() {
        if (gifs.size >= MaxAvatarGifs) throw AvatarImportException("Elimina un GIF para añadir otro (máximo $MaxAvatarGifs).")
    }

    fun delete(entry: CallAvatar): Boolean {
        if (entry !in gifs) return false
        if (entry.gif?.let { it.exists() && !it.delete() } == true) return false
        gifs = gifs - entry
        if (selected == entry) selected = CallAvatarPresets.first()
        saveGallery()
        return true
    }

    private fun loadGifs(): List<CallAvatar> {
        val entries = runCatching { JSONArray(prefs.getString("gifs", "[]")) }.getOrElse { JSONArray() }
        return (0 until minOf(entries.length(), MaxAvatarGifs)).mapNotNull { index ->
            val item = entries.optJSONObject(index) ?: return@mapNotNull null
            val id = item.optString("id")
            if (!gifId.matches(id)) return@mapNotNull null
            val file = File(folder, "$id.gif")
            if (!file.isFile) return@mapNotNull null
            val crop = item.optJSONObject("crop")?.let {
                AvatarCrop(it.optDouble("zoom", 1.0).toFloat(), it.optDouble("x", .5).toFloat(), it.optDouble("y", .5).toFloat())
            }
            CallAvatar(id, item.optString("name").ifBlank { "GIF personal" }, gif = file, crop = crop)
        }
    }

    private fun saveGallery() {
        val entries = JSONArray(gifs.map { avatar ->
            JSONObject().put("id", avatar.id).put("name", avatar.name).apply {
                avatar.crop?.let { put("crop", JSONObject().put("zoom", it.zoom).put("x", it.x).put("y", it.y)) }
            }
        })
        prefs.edit().putString("gifs", entries.toString()).putString("selected", selected.id).apply()
    }
}

private fun displayName(resolver: ContentResolver, uri: Uri): String {
    val fileName = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst() && it.columnCount > 0) it.getString(0) else null
        }
    }.getOrNull().orEmpty().take(256).filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }.trim()
    val name = if (fileName.endsWith(".gif", ignoreCase = true)) fileName.dropLast(4) else fileName
    return name.take(48).ifBlank { "GIF personal" }
}

internal fun loadAvatarGif(context: Context, file: File, edge: Int, animate: Boolean): AvatarGifImage {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, options)
    val w = options.outWidth
    val h = options.outHeight
    if (options.outMimeType != "image/gif" || w <= 0 || h <= 0) throw AvatarImportException("El archivo no es un GIF válido.")
    if (maxOf(w, h) > MaxGifSide) throw AvatarImportException("Usa un GIF de hasta $MaxGifSide píxeles por lado.")
    val aspect = w.toFloat() / h
    if (animate) {
        val ratio = (edge.toFloat() / maxOf(w, h)).coerceAtMost(1f)
        val width = (w * ratio).roundToInt().coerceAtLeast(1)
        val height = (h * ratio).roundToInt().coerceAtLeast(1)
        if (Build.VERSION.SDK_INT >= 28) {
            val drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { decoder, _, _ ->
                decoder.setTargetSize(width, height)
            }.also { if (it is AnimatedImageDrawable) it.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE }
            return AvatarGifImage(drawable, aspect)
        }
        legacyGif(file, width, height)?.let { return AvatarGifImage(it, aspect) }
    }
    options.inJustDecodeBounds = false
    options.inSampleSize = 1
    while (maxOf(w, h) / options.inSampleSize > edge) options.inSampleSize *= 2
    val bitmap = BitmapFactory.decodeFile(file.path, options) ?: throw AvatarImportException("El archivo no es un GIF válido.")
    return AvatarGifImage(BitmapDrawable(context.resources, bitmap), aspect)
}

@Suppress("DEPRECATION") // Android 8 has no AnimatedImageDrawable.
private fun legacyGif(file: File, width: Int, height: Int): Drawable? {
    val movie = android.graphics.Movie.decodeFile(file.path) ?: return null
    val duration = movie.duration()
    return if (duration > 0 && movie.width() > 0 && movie.height() > 0) LegacyGifDrawable(movie, duration, width, height) else null
}

@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
private class LegacyGifDrawable(private val movie: android.graphics.Movie, private val duration: Int, width: Int, height: Int) : Drawable(), Animatable {
    // Movie draws into software; only the resulting small frame reaches the UI canvas.
    private val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val buffer = Canvas(bitmap).apply { scale(width.toFloat() / movie.width(), height.toFloat() / movie.height()) }
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val nextFrame = Runnable { invalidateSelf() }
    private var started: Long? = null
    private var drawn = false

    override fun draw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        val start = started
        val time = if (start == null) 0 else ((now - start) % duration).toInt()
        if (movie.setTime(time) || !drawn) {
            bitmap.eraseColor(Color.TRANSPARENT)
            movie.draw(buffer, 0f, 0f)
            drawn = true
        }
        canvas.drawBitmap(bitmap, null, bounds, paint)
        if (start != null) {
            unscheduleSelf(nextFrame)
            scheduleSelf(nextFrame, now + 33)
        }
    }

    override fun getIntrinsicWidth() = bitmap.width
    override fun getIntrinsicHeight() = bitmap.height
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(filter: android.graphics.ColorFilter?) { paint.colorFilter = filter; invalidateSelf() }
    override fun isRunning() = started != null
    override fun start() { if (!isRunning) { started = SystemClock.uptimeMillis(); invalidateSelf() } }
    override fun stop() { started = null; unscheduleSelf(nextFrame) }
}
