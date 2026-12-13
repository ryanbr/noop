package com.noop.data

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class LiftPlanStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val press = LiftPlanStore.Target("Press", 3, 8, 10, 20.0, 90)
    private val row = LiftPlanStore.Target("Custom row", 2, 6, 6, null, null)

    @Test
    fun planNamesTemplatePositionsAndExerciseTargetsPersist() = runBlocking {
        val name = "lift-plan-persistence-test.db"
        context.deleteDatabase(name)
        try {
            var id = ""
            val prefs = context.getSharedPreferences("$name-draft", 0)
            open(name).let { db ->
                try {
                    val store = LiftPlanStore(db, prefs)
                    id = store.savePlan(null, "Strength")
                    store.saveTemplate(id, null, "Upper A", listOf(press, row))
                    store.saveTemplate(id, null, "Upper B", listOf(row))
                    val templates = store.templates(id).first()
                    store.moveTemplate(id, templates[1].id, -1)
                    store.saveTemplate(id, templates[0].id, "Upper A", listOf(row, press))
                    store.savePlan(id, "New strength")
                } finally {
                    db.close()
                }
            }
            open(name).let { db ->
                try {
                    val store = LiftPlanStore(db, prefs)
                    assertEquals("New strength", store.plans().first().single().name)
                    val templates = store.templates(id).first()
                    assertEquals(listOf("Upper B", "Upper A"), templates.map { it.name })
                    assertEquals(listOf(row, press), store.targets(templates[1].id))
                    assertEquals(listOf("Custom row", "Press"), store.exerciseNames())
                    store.removeTemplate(id, templates[0].id)
                    assertEquals(listOf("Upper A"), store.templates(id).first().map { it.name })
                } finally {
                    db.close()
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
        Unit
    }

    @Test
    fun draftAndSavedPerformanceStayIndependentOfTemplateChanges() = runBlocking {
        val name = "lift-plan-draft-test.db"
        context.deleteDatabase(name)
        val prefs = context.getSharedPreferences("$name-draft", 0)
        check(prefs.edit().clear().commit())
        var time = 600L
        var planId = ""
        var programId = ""
        var draftId = ""
        try {
            open(name).let { db ->
                try {
                    val store = LiftPlanStore(db, prefs) { time }
                    planId = store.savePlan(null, "Strength")
                    store.saveTemplate(planId, null, "Upper A", listOf(press, row))
                    programId = store.templates(planId).first().single().id
                    val draft = store.start(planId, programId)
                    draftId = draft.id
                    store.log(draftId, LiftPlanStore.Actual(0, 7, 17.5))
                    store.log(draftId, LiftPlanStore.Actual(1, 5, null))
                    store.saveTemplate(planId, programId, "Renamed", listOf(row, press))
                    assertTrue(store.completed().first().isEmpty())
                } finally {
                    db.close()
                }
            }
            open(name).let { db ->
                try {
                    val store = LiftPlanStore(db, prefs) { time }
                    val restored = checkNotNull(store.activeDraft())
                    assertEquals(draftId, restored.id)
                    assertEquals("Upper A", restored.name)
                    assertEquals(listOf(press, row), restored.targets)
                    assertEquals(listOf(row, press), store.targets(programId))
                    time += 90
                    val first = async { store.finish(draftId) }
                    val second = async { store.finish(draftId) }
                    assertEquals(first.await(), second.await())
                    assertNull(store.activeDraft())
                    val saved = store.completed().first().single()
                    assertEquals("Upper A", saved.programName)
                    val sets = store.actualSets(saved.id)
                    assertEquals(listOf("Press", "Custom row"), sets.map { it.exercise })
                    assertEquals(listOf(7, 5), sets.map { it.reps })
                    assertEquals(listOf(17.5, null), sets.map { it.weightKg })
                    store.editActual(sets[0].id, 9, 18.0)
                    assertEquals(9, store.actualSets(saved.id).first().reps)
                    assertEquals(listOf(row, press), store.targets(programId))
                    val discarded = store.start(planId, programId)
                    assertNotEquals(draftId, discarded.id)
                    store.log(discarded.id, LiftPlanStore.Actual(0, 3, null))
                    store.discard(discarded.id)
                    store.deletePlan(planId)
                    assertTrue(store.plans().first().isEmpty())
                    assertTrue(store.templates(planId).first().isEmpty())
                    assertEquals(saved, store.completed().first().single())
                    assertEquals(2, store.actualSets(saved.id).size)
                } finally {
                    db.close()
                }
            }
            open(name).let { db ->
                try {
                    val store = LiftPlanStore(db, prefs) { time }
                    assertNull(store.activeDraft())
                    assertTrue(store.plans().first().isEmpty())
                    val saved = store.completed().first().single()
                    assertEquals(draftId, saved.id)
                    assertEquals("Upper A", saved.programName)
                    assertEquals(listOf(9, 5), store.actualSets(saved.id).map { it.reps })
                } finally {
                    db.close()
                }
            }
        } finally {
            check(prefs.edit().clear().commit())
            context.deleteDatabase(name)
        }
        Unit
    }

    private fun open(name: String): WhoopDatabase =
        Room.databaseBuilder(context, WhoopDatabase::class.java, name).build()
}
