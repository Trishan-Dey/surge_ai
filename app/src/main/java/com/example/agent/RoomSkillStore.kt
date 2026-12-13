package com.example.agent

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * One learned skill, stored in a new additive table (database v12).
 * No existing table or row is changed.
 */
@Entity(tableName = "agent_skills")
data class AgentSkillEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val goal: String,
    val normalizedGoal: String,
    val stepsJson: String,
    val expectedPackage: String = "",
    val successCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val lastUsedAt: Long = System.currentTimeMillis()
)

@Dao
interface AgentSkillDao {
    @Query("SELECT * FROM agent_skills ORDER BY lastUsedAt DESC")
    suspend fun getAll(): List<AgentSkillEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(skill: AgentSkillEntity): Long

    @Query("DELETE FROM agent_skills WHERE normalizedGoal = :normalizedGoal")
    suspend fun deleteByNormalizedGoal(normalizedGoal: String)

    @Query("DELETE FROM agent_skills WHERE id = :id")
    suspend fun deleteById(id: Int)

    @Query(
        "DELETE FROM agent_skills WHERE id NOT IN " +
            "(SELECT id FROM agent_skills ORDER BY lastUsedAt DESC LIMIT :max)"
    )
    suspend fun trimTo(max: Int)
}

fun AgentSkillEntity.toSkill(): AgentSkill = AgentSkill(
    id = id,
    goal = goal,
    steps = AgentSkill.stepsFromJson(stepsJson),
    expectedPackage = expectedPackage,
    successCount = successCount,
    lastUsedAt = lastUsedAt,
    createdAt = createdAt
)

fun AgentSkill.toEntity(): AgentSkillEntity = AgentSkillEntity(
    id = id ?: 0,
    goal = goal,
    normalizedGoal = normalizedGoal,
    stepsJson = AgentSkill.stepsToJson(steps),
    expectedPackage = expectedPackage,
    successCount = successCount,
    createdAt = createdAt,
    lastUsedAt = lastUsedAt
)

/** Production [SkillStore] backed by Room. */
class RoomSkillStore(private val dao: AgentSkillDao) : SkillStore {

    override suspend fun all(): List<AgentSkill> = dao.getAll().map { it.toSkill() }

    override suspend fun upsert(skill: AgentSkill): AgentSkill {
        // One row per normalized goal: re-learning replaces the old macro.
        dao.deleteByNormalizedGoal(skill.normalizedGoal)
        val id = dao.insert(skill.toEntity()).toInt()
        return skill.copy(id = id)
    }

    override suspend fun delete(id: Int) = dao.deleteById(id)

    override suspend fun trim(max: Int) = dao.trimTo(max)
}
