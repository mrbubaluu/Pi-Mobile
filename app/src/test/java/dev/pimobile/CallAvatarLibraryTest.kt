package dev.pimobile

import android.content.Context
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

// Two 8×6 frames of different colors, 200 ms each.
internal fun avatarGifFixture() = Base64.decode(
    "R0lGODlhCAAGAPAAAOEdSAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQAFAAAACwAAAAACAAGAAACBoSPqct9BQAh+QQAFAAAACwAAAAACAAGAIAOpekAAAACBoSPqct9BQA7",
    Base64.DEFAULT
)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class CallAvatarLibraryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val source = Uri.parse("content://example.test/avatar")
    private val folder get() = File(context.noBackupFilesDir, "call-avatars")
    private fun provide(bytes: ByteArray) {
        shadowOf(context.contentResolver).registerInputStreamSupplier(source) { bytes.inputStream() }
    }

    @Test fun galleryCopiesRealAnimationAndPersistsSelection() = runBlocking {
        val library = CallAvatarLibrary(context)
        val bytes = avatarGifFixture()
        provide(bytes)
        val added = library.importGif(source)
        val file = checkNotNull(added.gif)
        assertEquals(CallAvatarPresets.first(), library.selected)
        assertArrayEquals(bytes, file.readBytes())
        assertTrue(file.parentFile == folder)
        provide(byteArrayOf()) // Only the private copy is needed once imported.
        val drawable = loadAvatarGif(context, file, edge = 100, animate = true) as AnimatedImageDrawable
        assertEquals(AnimatedImageDrawable.REPEAT_INFINITE, drawable.repeatCount)
        assertEquals(8, drawable.intrinsicWidth)
        assertTrue(loadAvatarGif(context, file, edge = 100, animate = false) is BitmapDrawable)

        library.select(added.id)
        val restored = CallAvatarLibrary(context)
        assertEquals(added, restored.selected)
        assertEquals(listOf(added), restored.gifs)
        restored.delete(added)
        assertFalse(file.exists())
        assertEquals(CallAvatarPresets.first(), CallAvatarLibrary(context).selected)
        assertTrue(CallAvatarLibrary(context).gifs.isEmpty())
        restored.select(ChatOnlyAvatar.id)
        assertEquals(ChatOnlyAvatar, CallAvatarLibrary(context).selected)
    }

    @Test fun invalidAndOversizedImportsDoNotLeaveFiles() = runBlocking {
        val library = CallAvatarLibrary(context)
        for (bytes in listOf(
            "no es un gif".toByteArray(),
            avatarGifFixture().copyOf(10),
            ByteArray(8 * 1024 * 1024 + 1),
            avatarGifFixture().apply { this[6] = 0x10; this[7] = 0x04 } // 1040px canvas
        )) {
            provide(bytes)
            assertTrue(runCatching { library.importGif(source) }.exceptionOrNull() is AvatarImportException)
            assertTrue(folder.listFiles().orEmpty().isEmpty())
        }
        assertTrue(library.gifs.isEmpty())
    }
}
