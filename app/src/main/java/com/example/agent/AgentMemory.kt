package com.example.agent

/** Memory tiers. Only [TEMPORARY] is allowed to expire automatically. */
enum class MemoryTier { PROFILE, CONVERSATION, TASK, SKILL, TEMPORARY }

data class MemoryEntry(
    val tier: MemoryTier,
    val key: String,
    val value: String,
    val updatedAtMs: Long,
    val expiresAtMs: Long? = null
)

/**
 * In-memory tiered memory used by Phase 1 tools.
 *
 * Deliberately separate from Room: the existing long-term memory tables are
 * preserved untouched. A later phase can back PROFILE/CONVERSATION/SKILL with
 * Room and keep [TEMPORARY] in memory. All access is synchronized and bounded.
 */
class AgentMemory(
    private val now: () -> Long = System::currentTimeMillis,
    private val maxEntries: Int = 500
) {
    private val lock = Any()
    private val entries = LinkedHashMap<String, MemoryEntry>()

    fun remember(
        tier: MemoryTier,
        key: String,
        value: String,
        ttlMs: Long? = null
    ) {
        val normalizedKey = normalizeKey(key)
        require(normalizedKey.isNotBlank()) { "Memory key is blank" }
        require(value.isNotBlank()) { "Memory value is blank" }
        require(value.length <= 4000) { "Memory value is too long" }

        val stamp = now()
        val id = idOf(tier, normalizedKey)
        synchronized(lock) {
            purgeLocked(stamp)
            entries.remove(id)
            entries[id] = MemoryEntry(
                tier = tier,
                key = normalizedKey,
                value = value.trim(),
                updatedAtMs = stamp,
                expiresAtMs = ttlMs?.takeIf { it > 0 }?.let { stamp + it }
            )
            while (entries.size > maxEntries) {
                val oldest = entries.minByOrNull { it.value.updatedAtMs } ?: break
                entries.remove(oldest.key)
            }
        }
    }

    fun recall(query: String, tier: MemoryTier? = null, limit: Int = 5): List<MemoryEntry> {
        val needle = normalizeQuery(query)
        val stamp = now()
        synchronized(lock) {
            purgeLocked(stamp)
            return entries.values
                .asSequence()
                .filter { tier == null || it.tier == tier }
                .map { it to score(needle, it) }
                .filter { (_, score) -> needle.isEmpty() || score > 0 }
                .sortedWith(
                    compareByDescending<Pair<MemoryEntry, Int>> { it.second }
                        .thenByDescending { it.first.updatedAtMs }
                )
                .take(limit.coerceIn(1, 50))
                .map { it.first }
                .toList()
        }
    }

    fun forget(key: String, tier: MemoryTier? = null): Boolean {
        val normalizedKey = normalizeKey(key)
        synchronized(lock) {
            if (tier != null) {
                return entries.remove(idOf(tier, normalizedKey)) != null
            }
            val ids = entries.keys.filter { it.endsWith(":$normalizedKey") }
            var removed = false
            for (id in ids) {
                entries.remove(id)
                removed = true
            }
            return removed
        }
    }

    fun clear(tier: MemoryTier? = null) {
        synchronized(lock) {
            if (tier == null) entries.clear()
            else entries.entries.removeAll { it.value.tier == tier }
        }
    }

    fun snapshot(): List<MemoryEntry> {
        val stamp = now()
        synchronized(lock) {
            purgeLocked(stamp)
            return entries.values.toList()
        }
    }

    private fun score(needle: String, entry: MemoryEntry): Int {
        if (needle.isEmpty()) return 1
        var score = 0
        if (entry.key == needle) score += 100
        if (entry.key.contains(needle)) score += 30

        val haystack = entry.value.lowercase()
        if (haystack.contains(needle)) score += 10
        val tokens = needle.split(Regex("\\s+")).filter { it.length > 2 }
        score += tokens.count { haystack.contains(it) } * 3
        return score
    }

    private fun purgeLocked(stamp: Long) {
        entries.entries.removeAll { (_, entry) ->
            entry.expiresAtMs?.let { it <= stamp } ?: false
        }
    }

    private fun idOf(tier: MemoryTier, key: String): String =
        "${tier.name.lowercase()}:$key"

    private fun normalizeKey(key: String): String = key.trim().lowercase()

    private fun normalizeQuery(query: String): String = query.trim().lowercase()
}
