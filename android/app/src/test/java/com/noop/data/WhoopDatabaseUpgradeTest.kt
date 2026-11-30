package com.noop.data

import android.content.Context
import androidx.room.Room
import androidx.room.migration.bundle.SchemaBundle
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Opens the last released Room schema through the production migration chain (#1803).
 *
 * The structural tests can prove that migration numbers are consecutive, but they cannot prove the
 * SQL produces the entity shape Room expects. That gap once shipped a staging build which crashed
 * every existing install on launch while fresh installs and the whole JVM suite stayed green.
 *
 * Exported schemas under `src/test/resources/roomSchemas` are release inputs, not generated test
 * answers. Starting from `SCHEMA_VERSION - 1` makes an entity edit under an unchanged version fail
 * Room's own identity check; after a legitimate version bump, the new previous-version export becomes
 * the next fixture.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class WhoopDatabaseUpgradeTest {

    private val databaseName = "noop-room-upgrade-${WhoopDatabase.SCHEMA_VERSION}.db"
    private val previousVersion = WhoopDatabase.SCHEMA_VERSION - 1

    @Test
    fun previousReleasedSchemaOpensThroughTheProductionMigrationChain() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val schema = committedSchema(previousVersion).use { SchemaBundle.deserialize(it).database }
        assertEquals(previousVersion, schema.version)
        context.openOrCreateDatabase(databaseName, Context.MODE_PRIVATE, null).use { previous ->
            schema.buildCreateQueries().forEach { previous.execSQL(it) }
            previous.version = schema.version
        }

        val migrated = Room.databaseBuilder(
            context,
            WhoopDatabase::class.java,
            databaseName,
        )
            .addMigrations(*WhoopDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()

        try {
            val db = migrated.openHelper.writableDatabase
            val cursor = db.query("PRAGMA user_version")
            cursor.use {
                check(it.moveToFirst()) { "PRAGMA user_version returned no row" }
                assertEquals(WhoopDatabase.SCHEMA_VERSION, it.getInt(0))
            }
        } finally {
            migrated.close()
        }
    }

    /** A version bump is not complete until its exact Room export is preserved for the next upgrade. */
    @Test
    fun currentGeneratedSchemaIsCommitted() {
        val version = WhoopDatabase.SCHEMA_VERSION
        val committed = committedSchema(version).bufferedReader().use { it.readText() }
        val generatedRoot = checkNotNull(System.getProperty("room.schemaLocation")) {
            "room.schemaLocation is not configured by app/build.gradle.kts"
        }
        val generated = File(generatedRoot, schemaPath(version)).readText()

        // Git can translate the committed fixture's line endings on checkout.
        assertEquals(
            "The committed v$version schema must match Room's export",
            generated.replace("\r\n", "\n"),
            committed.replace("\r\n", "\n"),
        )
    }

    private fun schemaPath(version: Int) = "${WhoopDatabase::class.java.canonicalName}/$version.json"

    private fun committedSchema(version: Int) =
        checkNotNull(javaClass.getResourceAsStream("/roomSchemas/${schemaPath(version)}")) {
            "committed Room schema missing: roomSchemas/${schemaPath(version)}"
        }
}
