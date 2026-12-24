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
        val draft = library.prepareGif(source)
        assertTrue(library.gifs.isEmpty())
        assertTrue(draft.file.exists())
        val added = library.saveGif(draft, AvatarCrop(2f, .3f, .6f))
        assertFalse(draft.file.exists())
        assertEquals(AvatarCrop(2f, .3f, .6f), added.crop)
        val file = checkNotNull(added.gif)
        assertEquals(CallAvatarPresets.first(), library.selected)
        assertArrayEquals(bytes, file.readBytes())
        assertTrue(file.parentFile == folder)
        provide(byteArrayOf()) // Only the private copy is needed once imported.
        val drawable = loadAvatarGif(context, file, edge = 100, animate = true).drawable as AnimatedImageDrawable
        assertEquals(AnimatedImageDrawable.REPEAT_INFINITE, drawable.repeatCount)
        assertEquals(8, drawable.intrinsicWidth)
        assertTrue(loadAvatarGif(context, file, edge = 100, animate = false).drawable is BitmapDrawable)

        library.select(added.id)
        val restored = CallAvatarLibrary(context)
        assertEquals(added, restored.selected)
        assertEquals(listOf(added), restored.gifs)
        assertTrue(restored.delete(added))
        assertFalse(file.exists())
        assertEquals(CallAvatarPresets.first(), CallAvatarLibrary(context).selected)
        assertTrue(CallAvatarLibrary(context).gifs.isEmpty())
        restored.select(ChatOnlyAvatar.id)
        assertEquals(ChatOnlyAvatar, CallAvatarLibrary(context).selected)
    }

    @Test fun discardingACropDoesNotImportTheGif() = runBlocking {
        val library = CallAvatarLibrary(context)
        provide(avatarGifFixture())
        val draft = library.prepareGif(source)
        draft.discard()
        assertFalse(draft.file.exists())
        assertTrue(CallAvatarLibrary(context).gifs.isEmpty())
        assertTrue(folder.listFiles().orEmpty().isEmpty())
    }

    @Test fun legacyGifWithNoCropCanStillBeDeleted() {
        folder.mkdirs()
        val id = "ecb4f114-c2f3-4f23-b2c5-b3c22ce16c2f"
        val file = File(folder, "$id.gif")
        file.writeBytes(avatarGifFixture())
        context.getSharedPreferences("call-avatars", Context.MODE_PRIVATE).edit()
            .putString("gifs", """[{"id":"$id","name":"Viejo"}]""").putString("selected", id).apply()
        val library = CallAvatarLibrary(context)
        assertEquals(id, library.selected.id)
        assertNull(library.selected.crop)
        assertTrue(library.delete(library.selected))
        assertFalse(file.exists())
        assertEquals(CallAvatarPresets.first(), CallAvatarLibrary(context).selected)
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
            assertTrue(runCatching { library.prepareGif(source) }.exceptionOrNull() is AvatarImportException)
            assertTrue(folder.listFiles().orEmpty().isEmpty())
            assertFalse(context.cacheDir.listFiles().orEmpty().any { it.name.startsWith("avatar-") && it.name.endsWith(".part") })
        }
        assertTrue(library.gifs.isEmpty())
    }
}
