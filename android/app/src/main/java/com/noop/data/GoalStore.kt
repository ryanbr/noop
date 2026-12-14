package com.noop.data

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.time.ZoneId

@Entity(tableName = "workoutGoal")
data class WorkoutGoal(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val createdAt: Long,
    val zoneId: String,
)

@Entity(
    tableName = "workoutGoalTarget",
    primaryKeys = ["goalId", "effectiveAt"],
    foreignKeys = [ForeignKey(
        entity = WorkoutGoal::class,
        parentColumns = ["id"],
        childColumns = ["goalId"],
        onDelete = ForeignKey.CASCADE,
    )],
)
data class WorkoutGoalTarget(val goalId: Long, val effectiveAt: Long, val minimum: Int)

@Entity(
    tableName = "workoutGoalInterval",
    primaryKeys = ["goalId", "startedAt"],
    foreignKeys = [ForeignKey(
        entity = WorkoutGoal::class,
        parentColumns = ["id"],
        childColumns = ["goalId"],
        onDelete = ForeignKey.CASCADE,
    )],
)
data class WorkoutGoalInterval(val goalId: Long, val startedAt: Long, val endedAt: Long?)

data class TrackedWorkoutGoal(
    @Embedded val goal: WorkoutGoal,
    @Relation(parentColumn = "id", entityColumn = "goalId") val targets: List<WorkoutGoalTarget>,
    @Relation(parentColumn = "id", entityColumn = "goalId") val intervals: List<WorkoutGoalInterval>,
) {
    val paused: Boolean get() = intervals.none { it.endedAt == null }
}

@Dao
interface WorkoutGoalDao {
    @Transaction
    @Query("SELECT * FROM workoutGoal ORDER BY id DESC")
    fun observe(): Flow<List<TrackedWorkoutGoal>>

    @Transaction
    @Query("SELECT * FROM workoutGoal ORDER BY id DESC")
    suspend fun snapshot(): List<TrackedWorkoutGoal>

    @Transaction
    @Query("SELECT * FROM workoutGoal WHERE id = :id")
    suspend fun tracked(id: Long): TrackedWorkoutGoal?

    @Query("SELECT * FROM workoutGoal WHERE id = :id")
    suspend fun find(id: Long): WorkoutGoal?

    @Insert
    suspend fun insert(goal: WorkoutGoal): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(target: WorkoutGoalTarget)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun open(interval: WorkoutGoalInterval)

    @Query("SELECT EXISTS(SELECT 1 FROM workoutGoalInterval WHERE goalId = :id AND endedAt IS NULL)")
    suspend fun isTracking(id: Long): Boolean

    @Query("UPDATE workoutGoalInterval SET endedAt = MAX(startedAt, :now) WHERE goalId = :id AND endedAt IS NULL")
    suspend fun stop(id: Long, now: Long)

    @Query("DELETE FROM workoutGoal WHERE id = :id")
    suspend fun delete(id: Long)
}

internal class GoalStore(private val db: WhoopDatabase) {
    private val dao = db.workoutGoalDao()
    val goals = dao.observe()

    suspend fun create(minimum: Int, now: Instant, zone: ZoneId) = db.withTransaction {
        require(minimum > 0)
        val timestamp = now.toEpochMilli()
        val id = dao.insert(WorkoutGoal(createdAt = timestamp, zoneId = zone.id))
        dao.save(WorkoutGoalTarget(id, weekAt(now, zone).start.toEpochMilli(), minimum))
        dao.open(WorkoutGoalInterval(id, timestamp, null))
    }

    suspend fun edit(id: Long, minimum: Int, now: Instant) = db.withTransaction {
        require(minimum > 0)
        val goal = dao.find(id) ?: return@withTransaction
        val nextWeek = weekAt(now, ZoneId.of(goal.zoneId)).end.toEpochMilli()
        dao.save(WorkoutGoalTarget(id, nextWeek, minimum))
    }

    suspend fun setPaused(id: Long, paused: Boolean, now: Instant) = db.withTransaction {
        if (dao.find(id) == null) return@withTransaction
        val timestamp = now.toEpochMilli()
        if (paused) {
            dao.stop(id, timestamp)
        } else if (!dao.isTracking(id)) {
            dao.open(WorkoutGoalInterval(id, timestamp, null))
        }
    }

    suspend fun delete(id: Long) = dao.delete(id)
}
