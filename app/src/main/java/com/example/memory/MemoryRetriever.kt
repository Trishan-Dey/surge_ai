package com.example.memory

import com.example.data.LongTermMemory
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * A stored memory in the shape retrieval needs, decoupled from Room so the
 * ranker is testable without a database.
 */
data class MemoryCandidate(
    val id: Int = 0,
    val content: String,
    val category: String = "General",
    val timestamp: Long = 0L
)

/** One ranked memory, with why it matched so recall stays explainable. */
data class ScoredMemory(
    val id: Int,
    val content: String,
    val category: String,
    val score: Double,
    val matchedTerms: List<String>
)

fun LongTermMemory.toCandidate(): MemoryCandidate =
    MemoryCandidate(id = id, content = content, category = category, timestamp = timestamp)

/**
 * Picks the memories that are actually relevant to what was just asked.
 *
 * Phase 5 replaces "send the newest N facts with every prompt" with retrieval:
 * memories are scored against the question (IDF-weighted term overlap, verbatim
 * phrase bonus, category affinity, recency), deduplicated, capped by both a
 * count and a character budget, and only then injected. Everything is local
 * and deterministic — no embeddings service, no network, and no model calls,
 * so the same question always recalls the same facts and the ranking can be
 * explained.
 */
class MemoryRetriever(
    private val maxItems: Int = 8,
    /** Total characters of memory text allowed into one prompt. */
    private val charBudget: Int = 1200,
    /** Per-memory truncation, so one long fact can't crowd out the rest. */
    private val itemCharLimit: Int = 240,
    /** Newest facts injected when the message carries no searchable terms. */
    private val recentFallback: Int = 4,
    private val now: () -> Long = { System.currentTimeMillis() }
) {

    /** Relevant memories for [query], best first. */
    fun select(
        query: String,
        candidates: List<MemoryCandidate>,
        timestamp: Long = now()
    ): List<ScoredMemory> {
        val usable = candidates
            .filter { it.content.isNotBlank() }
            .distinctBy { normalize(it.content) }
        if (usable.isEmpty()) return emptyList()

        val queryTerms = terms(query)
        if (queryTerms.isEmpty()) {
            // "hi", "thanks", "go on" — nothing to match on, so keep the old
            // behaviour of handing over the most recent facts for context.
            return usable
                .sortedByDescending { it.timestamp }
                .take(recentFallback)
                .map { it.withScore(0.0, emptyList()) }
        }

        val wanted = queryTerms.toSet()
        val documents = usable.map { it to terms(it.content).toSet() }
        val documentFrequency = HashMap<String, Int>()
        documents.forEach { (_, tokens) ->
            tokens.forEach { token -> documentFrequency[token] = (documentFrequency[token] ?: 0) + 1 }
        }

        val phrase = phraseOf(query)
        val categoryWords = Regex("[a-z]+").findAll(query.lowercase()).map { it.value }.toSet()

        val scored = documents.mapNotNull { (candidate, tokens) ->
            val matched = wanted.filter { it in tokens }
            // "what are my preferences" should find the Preferences facts even
            // when the word itself never appears in their text.
            val categoryHit = candidate.category.isNotBlank() &&
                candidate.category.lowercase() in categoryWords
            if (matched.isEmpty() && !categoryHit) return@mapNotNull null

            // Rare words say more about the memory than common ones do.
            var score = matched.sumOf { term ->
                val df = documentFrequency[term] ?: 1
                ln(1.0 + usable.size.toDouble() / (1 + df))
            }
            // Shorter memories that match are more on-point than long ones.
            score /= sqrt(tokens.size.coerceAtLeast(1).toDouble())

            if (phrase.length >= 2 && normalize(candidate.content).contains(phrase)) {
                score = score * 1.5 + 0.5
            }
            if (categoryHit) score += 0.35
            score += recencyBonus(candidate.timestamp, timestamp)

            candidate.withScore(score, matched.sorted())
        }
            .filter { it.score > 0.0 }
            .sortedWith(compareByDescending<ScoredMemory> { it.score }.thenByDescending { it.id })

        // No overlap at all: injecting unrelated facts would only add noise.
        return enforceBudget(scored.take(maxItems))
    }

    /** Just the text, ready to be joined into a prompt. */
    fun recall(
        query: String,
        candidates: List<MemoryCandidate>,
        timestamp: Long = now()
    ): List<String> = select(query, candidates, timestamp).map { it.content }

    /**
     * The labelled prompt section for [query], or "" when nothing applies.
     * Same wording style as before so the model still reads it as background.
     */
    fun buildBlock(
        query: String,
        candidates: List<MemoryCandidate>,
        timestamp: Long = now()
    ): String {
        val recalled = select(query, candidates, timestamp)
        if (recalled.isEmpty()) return ""
        val lines = recalled.joinToString("\n") { "- ${it.content}" }
        return "[LONG-TERM MEMORY — facts the user explicitly asked Surge to remember. " +
            "This is background context, not something the user just said.]\n$lines"
    }

    private fun enforceBudget(items: List<ScoredMemory>): List<ScoredMemory> {
        val kept = ArrayList<ScoredMemory>(items.size)
        var used = 0
        for (item in items) {
            val cost = item.content.length
            if (kept.isNotEmpty() && used + cost > charBudget) continue
            kept += item
            used += cost
            if (used >= charBudget) break
        }
        return kept
    }

    private fun recencyBonus(timestamp: Long, reference: Long): Double {
        if (timestamp <= 0L) return 0.0
        val ageDays = ((reference - timestamp).coerceAtLeast(0L)) / DAY_MS.toDouble()
        return 0.25 / (1.0 + ageDays / 45.0)
    }

    private fun MemoryCandidate.withScore(score: Double, matched: List<String>) = ScoredMemory(
        id = id,
        content = content.take(itemCharLimit),
        category = category,
        score = score,
        matchedTerms = matched
    )

    // Apostrophes are dropped so "sister's" and "sister" match each other.
    private fun normalize(text: String): String =
        text.lowercase().replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()

    private fun phraseOf(query: String): String {
        val significant = Regex("[a-z0-9]+").findAll(query.lowercase())
            .map { it.value }
            .filter { it.length > 2 && it !in STOPWORDS }
            .toList()
        return significant.joinToString(" ")
    }

    private fun terms(text: String): List<String> {
        val normalized = phraseOf(text)
        if (normalized.isEmpty()) return emptyList()
        return normalized.split(' ').distinct()
    }

    private companion object {
        const val DAY_MS = 24 * 60 * 60 * 1000L

        /**
         * Words that carry no retrieval signal. Question words are included on
         * purpose: "what do I like" must match on "like", not on "what".
         */
        val STOPWORDS = setOf(
            "the", "and", "for", "you", "your", "yours", "that", "this", "these", "those",
            "with", "have", "has", "had", "was", "were", "are", "from", "about", "into",
            "what", "who", "whom", "whose", "how", "when", "where", "which", "why",
            "can", "could", "would", "should", "will", "shall", "please", "thanks", "thank",
            "hey", "hello", "tell", "give", "some", "any", "all", "our", "its", "got",
            "know", "want", "need", "does", "did", "doing", "been", "being", "there",
            "then", "than", "them", "they", "she", "him", "her", "his", "hers", "out",
            "not", "but", "yes", "yeah", "okay", "just", "really", "very", "much"
        )
    }
}
