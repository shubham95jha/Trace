package app.trace.android.conversation

import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceprintStoreTest {

    @Test
    fun savesLoadsAndDeletes() {
        val dir = Files.createTempDirectory("speaker").toFile()
        try {
            val store = VoiceprintStore(dir)
            assertNull(store.load())
            val print = FloatArray(512) { it / 512f - 0.5f }
            store.save(print)
            assertTrue(store.exists())
            assertArrayEquals(print, store.load(), 0f)
            store.save(FloatArray(512) { 1f }) // enrolling again replaces it
            assertArrayEquals(FloatArray(512) { 1f }, store.load(), 0f)
            store.delete()
            assertFalse(store.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun refusesDamagedFiles() {
        val good = VoiceprintStore.encode(floatArrayOf(1f, 2f))
        assertThrows(IOException::class.java) { VoiceprintStore.decode(good.copyOf(good.size - 1)) }
        assertThrows(IOException::class.java) { VoiceprintStore.decode("nope".toByteArray()) }
    }
}
