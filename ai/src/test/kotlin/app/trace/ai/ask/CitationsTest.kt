package app.trace.ai.ask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CitationsTest {

    @Test fun `valid markers are found with their positions`() {
        val c = Citations.check("He will pay by Friday [2]. GST is pending [1].", sourceCount = 3)
        assertEquals(listOf(2, 1), c.cited)
        assertEquals("[2]", c.text.substring(c.marks[0].range))
        assertFalse(c.uncited)
        assertFalse(c.notFound)
    }

    @Test fun `invented numbers are removed, with the space before the full stop`() {
        val c = Citations.check("He will pay by Friday [7].", sourceCount = 3)
        assertEquals("He will pay by Friday.", c.text)
        assertTrue(c.cited.isEmpty())
        assertTrue(c.uncited)
    }

    @Test fun `grouped markers are split and filtered`() {
        val c = Citations.check("Both notes agree [1, 4, 2].", sourceCount = 2)
        assertEquals("Both notes agree [1][2].", c.text)
        assertEquals(listOf(1, 2), c.cited)
    }

    @Test fun `the fixed not-found sentence is recognised, also with a curly apostrophe`() {
        assertTrue(Citations.check(AskPrompt.NOT_FOUND, 4).notFound)
        assertTrue(Citations.check("I couldn’t find that in your notes.", 4).notFound)
        assertFalse(Citations.check(AskPrompt.NOT_FOUND, 4).uncited) // not flagged as uncited
    }

    @Test fun `the one-note version of the sentence is recognised too`() {
        assertTrue(Citations.check(AskPrompt.NOT_FOUND_IN_NOTE, 1).notFound)
        assertTrue(Citations.check("I couldn’t find that in this note.", 1).notFound)
        assertFalse(Citations.check(AskPrompt.NOT_FOUND_IN_NOTE, 1).uncited)
    }

    @Test fun `zero is dropped and other bracketed text is left alone`() {
        val c = Citations.check("Item [0] and [abc] and [3]", sourceCount = 3)
        assertEquals("Item and [abc] and [3]", c.text)
        assertEquals(listOf(3), c.cited)
    }
}
