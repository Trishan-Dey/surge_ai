package com.example.memory

import com.example.data.LongTermMemory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryRetrievalTest {

    private val now = 1_700_000_000_000L
    private val day = 24 * 60 * 60 * 1000L
    private val retriever = MemoryRetriever()

    private fun memory(
        id: Int,
        content: String,
        category: String = "General",
        ageDays: Long = 0
    ) = MemoryCandidate(id = id, content = content, category = category, timestamp = now - ageDays * day)

    // ------------------------------------------------------------- relevance

    @Test
    fun `a relevant older memory outranks a newer unrelated one`() {
        val memories = listOf(
            memory(1, "My sister's name is Anika.", ageDays = 260),
            memory(2, "I love spicy food.", ageDays = 1)
        )

        val recalled = retriever.recall("What is my sister's name?", memories, now)

        assertEquals(listOf("My sister's name is Anika."), recalled)
    }

    @Test
    fun `a question with no overlap recalls nothing`() {
        val memories = listOf(
            memory(1, "My sister's name is Anika."),
            memory(2, "I love spicy food.")
        )

        assertTrue(retriever.recall("What is the capital of France?", memories, now).isEmpty())
        assertTrue(retriever.buildBlock("What is the capital of France?", memories, now).isEmpty())
    }

    @Test
    fun `a greeting keeps the newest facts as context`() {
        val memories = listOf(
            memory(1, "Old fact", ageDays = 90),
            memory(2, "Newest fact", ageDays = 0),
            memory(3, "Middle fact", ageDays = 10)
        )

        val recalled = retriever.recall("hey, thanks!", memories, now)

        assertEquals(listOf("Newest fact", "Middle fact", "Old fact"), recalled)
    }

    @Test
    fun `category words find facts whose text never uses them`() {
        val memories = listOf(
            memory(1, "I like short answers with no preamble.", category = "Preferences"),
            memory(2, "The quarterly report is due Friday.")
        )

        val recalled = retriever.recall("What are my preferences?", memories, now)

        assertEquals(listOf("I like short answers with no preamble."), recalled)
    }

    @Test
    fun `rarer words count for more than common ones`() {
        val memories = listOf(
            memory(1, "I use Kotlin for Android work."),
            memory(2, "I use the bus every day."),
            memory(3, "I use a standing desk.")
        )

        val recalled = retriever.recall("Which Android language do I use?", memories, now)

        assertEquals("I use Kotlin for Android work.", recalled.first())
    }

    // ---------------------------------------------------------- hygiene/limits

    @Test
    fun `duplicate memories are collapsed`() {
        val memories = listOf(
            memory(1, "I prefer tea."),
            memory(2, "  i prefer   TEA.  ")
        )

        assertEquals(1, retriever.recall("Do I prefer tea?", memories, now).size)
    }

    @Test
    fun `results are capped and long facts are truncated`() {
        val many = (1..12).map { memory(it, "Project note $it about the release plan.") }
        assertEquals(8, retriever.select("project release plan", many, now).size)

        val long = "release plan " + "x".repeat(600)
        val single = retriever.recall("release plan", listOf(memory(1, long)), now).single()
        assertTrue(single.length <= 240)
    }

    @Test
    fun `the character budget keeps the prompt bounded`() {
        val bulky = (1..8).map { memory(it, "release plan item $it " + "y".repeat(200)) }
        val selected = retriever.select("release plan", bulky, now)

        assertTrue(selected.isNotEmpty())
        assertTrue("budget exceeded: ${selected.sumOf { it.content.length }}",
            selected.sumOf { it.content.length } <= 1200)
    }

    @Test
    fun `scored matches carry the terms that matched`() {
        val memories = listOf(memory(1, "My sister's name is Anika."))
        val top = retriever.select("my sister's name", memories, now).first()

        assertTrue(top.score > 0.0)
        assertEquals(listOf("name", "sister"), top.matchedTerms)
    }

    // ----------------------------------------------------------------- block

    @Test
    fun `the prompt block is labelled and cased like background context`() {
        val block = retriever.buildBlock("my sister", listOf(memory(1, "My sister's name is Anika.")), now)

        assertTrue(block.startsWith("[LONG-TERM MEMORY"))
        assertTrue(block.contains("background context"))
        assertTrue(block.contains("- My sister's name is Anika."))
    }

    @Test
    fun `stored entities map onto retrieval candidates`() {
        val entity = LongTermMemory(
            id = 7,
            content = "I prefer concise answers.",
            timestamp = 42L,
            category = "Preferences"
        )
        val candidate = entity.toCandidate()

        assertEquals(7, candidate.id)
        assertEquals("I prefer concise answers.", candidate.content)
        assertEquals("Preferences", candidate.category)
        assertEquals(42L, candidate.timestamp)
    }
}
