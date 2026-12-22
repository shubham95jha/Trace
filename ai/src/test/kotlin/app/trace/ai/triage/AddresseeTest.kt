package app.trace.ai.triage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AddresseeTest {

    private val members = Addressee.memberNames(listOf("Rohit", "Neha Didi", "Ritu", "Mr. Gupta", "+91 98xxxxxx21"))

    private fun other(text: String, owner: String? = "Aman", group: Boolean = true) = Addressee.toSomeoneElse(text, group, owner, members)

    @Test fun `member names are first names, lower case`() {
        // "Mr. Gupta" is gupta; a phone number is nobody's name.
        assertEquals(setOf("rohit", "neha", "ritu", "gupta"), members)
    }

    @Test fun `owner names split on commas`() {
        assertEquals(setOf("aman", "amu"), Addressee.ownerNames("Aman, Amu"))
        assertTrue(Addressee.ownerNames(null).isEmpty())
    }

    @Test fun `a group message that starts with another member's name is for them`() {
        assertTrue(other("Ritu can you update the tracker before EOD?"))
        assertTrue(other("Rohit tu ball le aana"))
        assertTrue(other("Neha, Riya ka sweater le liya?"))
        assertTrue(other("@Ritu please send me the invoice copy"))
    }

    @Test fun `a name with a comma counts only when your name is known`() {
        assertTrue(other("Rahul, tum station se mujhe pick kar lena kal"))
        assertFalse(other("Rahul, tum station se mujhe pick kar lena kal", owner = null))
    }

    @Test fun `messages to you, to everyone, or about someone stay`() {
        assertFalse(other("Aman tu mithai le aana"))
        assertFalse(other("Aman, papa ke liye BP machine order kar de"))
        assertFalse(other("@Aman @Rohit tumhara pending hai"))
        assertFalse(other("Rohit and Aman, please bring the tent"))
        assertFalse(other("Team, standup moved to 10:30"))
        assertFalse(other("Reminder: forms due Monday"))
        assertFalse(other("Sab log Sunday aa jana"))
        assertFalse(other("Rohit ne bola tum aa rahe ho"))
        assertFalse(other("Ritu is on leave, can you take the demo?"))
    }

    @Test fun `one-to-one chats are never someone else's`() {
        assertFalse(other("Rohit tu ball le aana", group = false))
    }
}
