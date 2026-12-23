package app.trace.android.search

import org.junit.Assert.assertEquals
import org.junit.Test

class TaskMatcherTest {

    private data class T(val title: String, val done: Boolean = false)

    private val tasks = listOf(
        T("Book train tickets", done = true),
        T("Buy cake for Asha"),
        T("Passport papers"),
        T("किताब वापस करना"),
        T("Print train tickets"),
    )

    private fun search(vararg words: String) = TaskMatcher.search(tasks, words.toList(), { it.title }, { it.done }).map { it.title }

    @Test fun `every word must be in the title, open tasks first`() {
        assertEquals(listOf("Buy cake for Asha"), search("cake", "asha"))
        assertEquals(emptyList<String>(), search("cake", "ravi"))
        assertEquals(listOf("Print train tickets", "Book train tickets"), search("train"))
    }

    @Test fun `the words task and reminder are not looked for`() {
        assertEquals(listOf("Passport papers"), search("passport", "reminder"))
        assertEquals(emptyList<String>(), search("reminder"))
        assertEquals(emptyList<String>(), search())
    }

    @Test fun `loose spelling finds a Devanagari title`() {
        assertEquals(listOf("किताब वापस करना"), search("kitab"))
    }
}
