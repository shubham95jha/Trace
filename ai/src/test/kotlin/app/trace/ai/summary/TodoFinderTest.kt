package app.trace.ai.summary

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The fixed checks on Gemma's task list (decision 381), with answers the real model gave on the PC. */
class TodoFinderTest {

    private val summary = """
        You discussed the car service and Mama ji's visit.

        - The car service is due on Thursday: drop the car at 9 AM and get the brake noise checked.
        - The electricity bill was paid yesterday.
        - Henna cones were bought for the guests.
        - Payment for Diwali is pending.
        - The upstairs room needs to be cleaned before he comes.
        - India won the cricket match.
    """.trimIndent()

    private fun find(answer: String) = runBlocking { TodoFinder { _, _ -> answer }.find(summary) }

    @Test
    fun keepsConcreteGroundedTasks() {
        val found = find("- Drop the car at 9 AM Thursday\n- Get the brake noise checked\n- Pay for Diwali\n- Clean the upstairs room")
        assertEquals(listOf("Drop the car at 9 AM Thursday", "Get the brake noise checked", "Pay for Diwali", "Clean the upstairs room"), found)
    }

    @Test
    fun dropsTasksTheSummarySaysAreDone() {
        assertEquals(emptyList<String>(), find("- Pay the electricity bill\n- Buy henna cones for the guests"))
    }

    @Test
    fun dropsInventedTasks() {
        // Only "cricket match" is in the summary; the tickets are made up.
        assertEquals(emptyList<String>(), find("- Buy cricket match tickets"))
    }

    @Test
    fun dropsNonActionsVagueAndLongItems() {
        val found = find(
            """
            1. Discuss the car service later
            2. Order some information
            3. Go to the cricket match
            4. **Check** the car service and the brake noise and the room and the Diwali payment and more
            """.trimIndent(),
        )
        assertEquals(emptyList<String>(), found)
    }

    @Test
    fun noneMeansNothingAndRepeatsAreMerged() {
        assertEquals(emptyList<String>(), find("NONE"))
        assertEquals(listOf("Pay for Diwali"), find("- Pay for Diwali.\n- Pay the Diwali payment"))
    }

    @Test
    fun atMostFive() {
        val many = (1..8).joinToString("\n") { "- Clean the upstairs room $it" }
        assertTrue(find(many).size <= TodoFilter.MAX_ITEMS)
    }

    @Test
    fun devanagariIsDropped() {
        assertEquals(emptyList<String>(), find("- Pay दिवाली payment"))
    }
}
