package com.example.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * A memorized, previously successful action sequence for a goal — a
 * "macro" replayed without asking the model again. Ported from Jarvis'
 * `Skill` model (`lib/models/skill.dart`).
 *
 * Learned only after a run reaches [AgentStatus.COMPLETED]. The terminal
 * `done` step is stripped: replay ends when the list is exhausted.
 * [expectedPackage] records the app the sequence was learned on, so replay
 * can refuse to run it against a different app.
 */
data class AgentSkill(
    val id: Int? = null,
    val goal: String,
    val steps: List<AgentStep>,
    val expectedPackage: String = "",
    val successCount: Int = 0,
    val lastUsedAt: Long = System.currentTimeMillis(),
    val createdAt: Long = System.currentTimeMillis()
) {
    val normalizedGoal: String get() = normalize(goal)

    companion object {
        /** Minimum goal similarity (Jaccard over significant words) to replay. */
        const val MATCH_THRESHOLD = 0.75

        fun normalize(input: String): String =
            input.trim().lowercase().replace(Regex("\\s+"), " ")

        private fun tokens(input: String): Set<String> =
            normalize(input).split(' ').filter { it.length > 2 }.toSet()

        /** Jaccard similarity between the significant words of two goals. */
        fun similarity(a: String, b: String): Double {
            val left = tokens(a)
            val right = tokens(b)
            if (left.isEmpty() || right.isEmpty()) return 0.0
            val union = left + right
            return left.count { it in right }.toDouble() / union.size
        }

        fun stepsToJson(steps: List<AgentStep>): String {
            val array = JSONArray()
            steps.forEach { array.put(it.toJson()) }
            return array.toString()
        }

        fun stepsFromJson(raw: String): List<AgentStep> {
            if (raw.isBlank()) return emptyList()
            return runCatching {
                val array = JSONArray(raw)
                (0 until array.length()).mapNotNull { index ->
                    array.optJSONObject(index)?.let { AgentStep.parse(it.toString()) }
                }
            }.getOrDefault(emptyList())
        }
    }
}

/**
 * Persistence seam for learned skills, so replay is testable without Room.
 */
interface SkillStore {
    suspend fun all(): List<AgentSkill>
    suspend fun upsert(skill: AgentSkill): AgentSkill
    suspend fun delete(id: Int)
    suspend fun trim(max: Int)
}

/**
 * Skill memory ("macro replay"), ported from Jarvis'
 * `SkillMemoryService`: a completed run is stored as goal + ordered steps,
 * and the next similar goal replays those steps instead of calling the
 * model again.
 *
 * Replay is never blind — [AgentOrchestrator] re-reads the screen before
 * and after every step and aborts back to model planning when the learned
 * sequence no longer matches the live app.
 */
class SkillMemory(
    private val store: SkillStore,
    private val threshold: Double = AgentSkill.MATCH_THRESHOLD,
    private val maxSkills: Int = 100
) {
    /** Exact normalized match first, then the most similar goal above [threshold]. */
    suspend fun findMatch(goal: String): AgentSkill? {
        val normalized = AgentSkill.normalize(goal)
        if (normalized.isEmpty()) return null
        val skills = store.all()

        skills.firstOrNull { it.normalizedGoal == normalized }?.let { return it }

        var best: AgentSkill? = null
        var bestScore = 0.0
        for (skill in skills) {
            val score = AgentSkill.similarity(normalized, skill.normalizedGoal)
            val better = score > bestScore ||
                (score == bestScore && score > 0.0 && skill.successCount > (best?.successCount ?: -1))
            if (better) {
                bestScore = score
                best = skill
            }
        }
        return if (bestScore >= threshold) best else null
    }

    /**
     * Stores the steps of a successful run. Returns null when nothing
     * replayable was recorded (e.g. the goal completed with no actions).
     */
    suspend fun saveOrUpdate(
        goal: String,
        steps: List<AgentStep>,
        expectedPackage: String = ""
    ): AgentSkill? {
        // Device tools are deliberately excluded: re-creating an event or an
        // alarm on replay would duplicate it, and their outcome depends on
        // permissions rather than screen state. Screen macros stay replayable.
        val replayable = steps.filter { it.action.isReplayable }
        if (replayable.isEmpty()) return null

        val saved = store.upsert(
            AgentSkill(
                goal = goal.trim(),
                steps = replayable,
                expectedPackage = expectedPackage
            )
        )
        store.trim(maxSkills)
        return saved
    }

    /** A successful replay increments the counter; a failed one is dropped. */
    suspend fun recordOutcome(skill: AgentSkill, success: Boolean) {
        val id = skill.id ?: return
        if (success) {
            store.upsert(
                skill.copy(
                    successCount = skill.successCount + 1,
                    lastUsedAt = System.currentTimeMillis()
                )
            )
        } else {
            store.delete(id)
        }
    }
}
