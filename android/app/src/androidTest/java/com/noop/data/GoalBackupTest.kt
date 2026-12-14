package com.noop.data

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.noop.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class GoalBackupTest {
    @Test
    fun androidBackupRestoresTargetsIntervalsAndSourceWorkouts() = runBlocking {
        assumeTrue(
            BuildConfig.ENABLE_DEMO && InstrumentationRegistry.getArguments().getString("goalBackup") == "true",
        )
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val now = Instant.now()
        val zone = ZoneId.of("Europe/Berlin")
        val backup = File.createTempFile("008-goal-", ".noopbak", context.cacheDir)
        var fixtureId: Long? = null
        try {
            val database = WhoopDatabase.get(context)
            DemoSeeder.seedIfEmpty(WhoopRepository.from(context), context)
            val sourceRows = workoutCount(database)
            assertTrue(sourceRows > 0)

            val store = GoalStore(database)
            store.create(3, now.minusSeconds(240), zone)
            val id = store.goals.first().maxOf { it.goal.id }
            fixtureId = id
            store.edit(id, 4, now.minusSeconds(180))
            store.setPaused(id, true, now.minusSeconds(120))
            val expected = store.goals.first().single { it.goal.id == id }

            val uri = Uri.fromFile(backup)
            withContext(Dispatchers.IO) { DataBackup.exportTo(context, uri) }
            store.delete(id)
            assertTrue(store.goals.first().none { it.goal.id == id })
            assertEquals(sourceRows, workoutCount(database))

            val restore = withContext(Dispatchers.IO) { DataBackup.importFrom(context, uri) }
            assertEquals(DataBackup.ImportResult.NeedsRestart, restore)
            val restored = WhoopDatabase.get(context)
            assertEquals(expected, GoalStore(restored).goals.first().single { it.goal.id == id })
            assertEquals(sourceRows, workoutCount(restored))
        } finally {
            fixtureId?.let { GoalStore(WhoopDatabase.get(context)).delete(it) }
            backup.delete()
        }
    }

    private suspend fun workoutCount(database: WhoopDatabase): Int = withContext(Dispatchers.IO) {
        database.query("SELECT COUNT(*) FROM workout", null).use {
            check(it.moveToFirst())
            it.getInt(0)
        }
    }
}
