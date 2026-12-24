package app.trace.android

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Decision 820: the build number follows the database versions, so Android refuses to put an older build, which
 * can't read the newer database, over a newer one.
 */
class BuildNumberTest {

    /** The newest version Room described in app/schemas/ (written at every build). */
    private fun newestSchema(database: String): Int =
        File("schemas/$database").listFiles()!!.maxOf { it.nameWithoutExtension.toInt() }

    @Test
    fun `the build number is made of the two database versions`() {
        val expected = newestSchema("app.trace.android.data.TraceDatabase") * 100 +
            newestSchema("app.trace.android.watcher.InboxDatabase")
        assertEquals(expected, System.getProperty("trace.buildNumber").toInt())
    }
}
