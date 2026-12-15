package app.trace.android.conversation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Notes that mention Papa" on a person's page (decision 394). */
class PeopleTextTest {

    @Test
    fun mentions_wholeWordsOnly_ignoringCase() {
        assertTrue(PeopleText.mentions("kal papa ne kaha", "Papa"))
        assertTrue(PeopleText.mentions("Call Papa's doctor", "papa"))
        assertTrue(PeopleText.mentions("PAPA", "Papa"))
        assertFalse(PeopleText.mentions("papad lana", "Papa"))
        assertFalse(PeopleText.mentions("grandpapa", "Papa"))
        assertFalse(PeopleText.mentions("anything", "  "))
    }

    @Test
    fun mentions_severalWords_inOrder_withAnySpaces() {
        assertTrue(PeopleText.mentions("met Vivek   sir today", "Vivek Sir"))
        assertFalse(PeopleText.mentions("sir Vivek", "Vivek sir"))
        // Regex characters in a name are plain text.
        assertTrue(PeopleText.mentions("ask A.K. tomorrow", "A.K."))
        assertFalse(PeopleText.mentions("ask AXKX tomorrow", "A.K."))
    }
}
