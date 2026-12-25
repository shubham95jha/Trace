package app.trace.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Why a screen must not hand a local function on as `::name`. Compose keeps the button it has when its new action
 * equals the old one, and these do, although each works on its own note. A lambda is a new one each time.
 */
class LocalFunctionReferenceTest {
    private fun reference(note: String): () -> String {
        fun save() = note
        return ::save
    }

    private fun lambda(note: String): () -> String {
        fun save() = note
        return { save() }
    }

    @Test
    fun `references to a local function are equal, whatever note they work on`() {
        assertEquals(reference("before"), reference("after"))
        assertNotEquals(reference("before")(), reference("after")())
    }

    @Test
    fun `lambdas are not`() {
        assertNotEquals(lambda("before"), lambda("after"))
    }
}
