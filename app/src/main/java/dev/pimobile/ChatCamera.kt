package dev.pimobile

import android.content.Context
import androidx.core.content.FileProvider
import java.io.File

internal object ChatCamera {
    private val namePattern = Regex("photo-[0-9]+\\.jpg")
    private fun directory(context:Context) = File(context.cacheDir,"chat-camera")

    fun create(context:Context):File {
        val dir = directory(context)
        dir.mkdirs()
        val cutoff = System.currentTimeMillis()-24*60*60*1000L
        dir.listFiles()?.filter { namePattern.matches(it.name) && it.lastModified() < cutoff }?.forEach { it.delete() }
        return File.createTempFile("photo-",".jpg",dir)
    }

    fun find(context:Context,name:String):File? = name.takeIf(namePattern::matches)?.let { File(directory(context),it) }

    fun uri(context:Context,file:File) = FileProvider.getUriForFile(context,"${context.packageName}.chat-camera",file)
}
