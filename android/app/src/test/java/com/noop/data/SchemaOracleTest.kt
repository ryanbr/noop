package com.noop.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Compares Room's generated schema with the committed SQLite contract, including column
 * order, affinity, nullability, defaults, primary keys and indices.
 */
class SchemaOracleTest {

    // ---------------------------------------------------------------- fixtures

    private fun loadOracle(): JSONObject {
        val stream = javaClass.classLoader!!.getResourceAsStream("schema_oracle.json")
        assertNotNull("schema_oracle.json missing from test classpath", stream)
        return JSONObject(stream!!.bufferedReader().use { it.readText() })
    }

    /** Room's exported schema for the version the oracle pins, plus a check that it IS the newest one. */
    private fun loadRoomSchema(expectedVersion: Int): JSONObject {
        val location = System.getProperty("room.schemaLocation")
        assertNotNull(
            "room.schemaLocation system property not set — see the `ksp { arg(\"room.schemaLocation\", …) }` " +
                "and `tasks.withType<Test>` blocks in app/build.gradle.kts",
            location,
        )
        val dir = File(location, "com.noop.data.WhoopDatabase")
        assertTrue(
            "Room schema export directory missing at $dir. It is written by KSP from " +
                "@Database(exportSchema = true) + the room.schemaLocation arg and snapshotted by the " +
                "syncRoomSchemaSnapshot task; run ./gradlew :app:syncRoomSchemaSnapshot if this is a " +
                "stale build directory.",
            dir.isDirectory,
        )
        val versions = dir.listFiles { f -> f.name.endsWith(".json") }
            .orEmpty()
            .mapNotNull { it.name.removeSuffix(".json").toIntOrNull() }
        assertTrue("no Room schema JSON exported under $dir", versions.isNotEmpty())
        assertEquals(
            "schema_oracle.json pins roomVersion=$expectedVersion but the newest exported Room schema is " +
                "${versions.max()} — a @Database version bump needs the oracle updated in the same change.",
            expectedVersion,
            versions.max(),
        )
        val schema = JSONObject(File(dir, "$expectedVersion.json").readText()).getJSONObject("database")
        assertEquals("exported schema's own version field", expectedVersion, schema.getInt("version"))
        return schema
    }

    /**
     * SQLite type affinity from a declared column type (datatype3 §3.1). Identical to the Swift half's
     * `sqliteAffinity`. GRDB writes DOUBLE where Room writes REAL — both REAL affinity, so the rule
     * collapses a spelling difference that is not drift, while keeping BOOLEAN (NUMERIC) distinct from
     * INTEGER, which genuinely is.
     */
    private fun sqliteAffinity(declaredType: String): String {
        val t = declaredType.uppercase()
        return when {
            t.contains("INT") -> "INTEGER"
            t.contains("CHAR") || t.contains("CLOB") || t.contains("TEXT") -> "TEXT"
            t.contains("BLOB") || t.isEmpty() -> "BLOB"
            t.contains("REAL") || t.contains("FLOA") || t.contains("DOUB") -> "REAL"
            else -> "NUMERIC"
        }
    }

    private data class Col(val name: String, val affinity: String, val notNull: Boolean, val default: String?)
    private data class Idx(val name: String, val unique: Boolean, val columns: List<String>)
    private data class Tbl(val columns: List<Col>, val primaryKey: List<String>, val indices: List<Idx>)

    private fun roomTables(schema: JSONObject): Map<String, Tbl> {
        val entities = schema.getJSONArray("entities")
        return (0 until entities.length()).associate { i ->
            val e = entities.getJSONObject(i)
            val fields = e.getJSONArray("fields")
            val cols = (0 until fields.length()).map { j ->
                val f = fields.getJSONObject(j)
                Col(
                    name = f.getString("columnName"),
                    affinity = sqliteAffinity(f.getString("affinity")),
                    notNull = f.getBoolean("notNull"),
                    default = if (f.has("defaultValue")) f.getString("defaultValue") else null,
                )
            }
            val indices = e.optJSONArray("indices").orEmptyArray().let { arr ->
                (0 until arr.length()).map { j ->
                    val idx = arr.getJSONObject(j)
                    Idx(idx.getString("name"), idx.getBoolean("unique"), idx.getJSONArray("columnNames").strings())
                }.sortedBy { it.name }
            }
            e.getString("tableName") to Tbl(cols, e.getJSONObject("primaryKey").getJSONArray("columnNames").strings(), indices)
        }
    }

    /** The columns the oracle expects ANDROID to have: canonical shape + every declared override. */
    private fun androidExpectedColumns(table: JSONObject): List<Col> {
        val columns = table.getJSONArray("columns")
        val byName = LinkedHashMap<String, Col>()
        for (i in 0 until columns.length()) {
            val c = columns.getJSONObject(i)
            if (c.optBoolean("androidAbsent", false)) continue
            var col = Col(
                name = c.getString("name"),
                affinity = c.getString("affinity"),
                notNull = c.getBoolean("notNull"),
                default = if (c.isNull("default")) null else c.getString("default"),
            )
            c.optJSONObject("android")?.let { ov ->
                col = col.copy(
                    affinity = if (ov.has("affinity")) ov.getString("affinity") else col.affinity,
                    notNull = if (ov.has("notNull")) ov.getBoolean("notNull") else col.notNull,
                    default = if (ov.has("default")) (if (ov.isNull("default")) null else ov.getString("default")) else col.default,
                )
            }
            byName[col.name] = col
        }
        val order = table.optJSONArray("androidColumnOrder")?.strings() ?: return byName.values.toList()
        return order.map { byName.getValue(it) }
    }

    // ---------------------------------------------------------------- tests

    /**
     * Every Room table matches the oracle: column names **in order**, affinity, NOT NULL, DEFAULT,
     * primary-key composition and explicit indices — after applying the declared divergences. Column
     * ORDER is asserted because CLAUDE.md's parity contract calls it out specifically: Room's generated
     * `CREATE TABLE` follows entity field order, while a GRDB `ALTER TABLE ADD COLUMN` can only append.
     */
    @Test
    fun roomSchemaMatchesOracle() {
        val oracle = loadOracle()
        val tables = oracle.getJSONObject("tables")
        val room = roomTables(loadRoomSchema(oracle.getInt("roomVersion")))
        val problems = mutableListOf<String>()

        for (name in tables.keys().asSequence().sorted()) {
            val spec = tables.getJSONObject(name)
            if (spec.getString("platform") == "ios_only") {
                if (room.containsKey(name)) {
                    problems += "$name: declared ios_only in schema_oracle.json but Room now declares an " +
                        "entity for it — it gained a twin: move it to platform \"both\" and pin its columns."
                }
                continue
            }
            val actual = room[name]
            if (actual == null) {
                problems += "$name: pinned by schema_oracle.json but no Room entity declares it"
                continue
            }

            val expected = androidExpectedColumns(spec)
            if (expected.map { it.name } != actual.columns.map { it.name }) {
                problems += "$name: Room column ORDER/SET differs from schema_oracle.json\n" +
                    "      oracle: ${expected.map { it.name }}\n" +
                    "      room:   ${actual.columns.map { it.name }}"
            }
            for ((want, got) in expected.zip(actual.columns)) {
                if (want.name != got.name) continue
                if (want.affinity != got.affinity) {
                    problems += "$name.${want.name}: type affinity — oracle ${want.affinity}, room ${got.affinity}"
                }
                if (want.notNull != got.notNull) {
                    problems += "$name.${want.name}: NOT NULL — oracle ${want.notNull}, room ${got.notNull}"
                }
                if (want.default != got.default) {
                    problems += "$name.${want.name}: DEFAULT — oracle ${want.default ?: "none"}, " +
                        "room ${got.default ?: "none"}"
                }
            }
            val wantPk = spec.getJSONArray("primaryKey").strings()
            if (wantPk != actual.primaryKey) {
                problems += "$name: PRIMARY KEY — oracle $wantPk, room ${actual.primaryKey}"
            }
            val wantIdx = spec.getJSONArray("indices").let { arr ->
                (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    Idx(o.getString("name"), o.getBoolean("unique"), o.getJSONArray("columns").strings())
                }.sortedBy { it.name }
            }
            if (wantIdx != actual.indices) {
                problems += "$name: indices — oracle $wantIdx, room ${actual.indices}"
            }
        }
        assertTrue(
            "Room schema drifted from schema_oracle.json (${problems.size}). A divergence must be either " +
                "fixed on the drifted side or written down in the fixture with a divergenceReasons entry:\n" +
                "  - " + problems.joinToString("\n  - "),
            problems.isEmpty(),
        )
    }

    /**
     * The oracle cannot quietly stop covering a table: every Room entity must be pinned. This is what
     * fails when a new entity lands on Android with no GRDB twin and no explicit `android_only` entry.
     */
    @Test
    fun oracleCoversEveryRoomTable() {
        val oracle = loadOracle()
        val pinned = oracle.getJSONObject("tables").keys().asSequence().toSet()
        val unpinned = (roomTables(loadRoomSchema(oracle.getInt("roomVersion"))).keys - pinned).sorted()
        assertTrue(
            "Room tables missing from schema_oracle.json: $unpinned. A new table needs a GRDB twin (or " +
                "an explicit android_only entry) before it can land.",
            unpinned.isEmpty(),
        )
    }

    /**
     * Room's version is pinned alongside the GRDB migration identifiers, so neither store can gain a
     * migration without the author opening this fixture and looking at the other side. GRDB keys
     * migrations by NAME and applies them in registration order; Room keys by integer version, so the
     * only thing that can be compared mechanically is the RESULTING schema — which is what the tests
     * above do. Pinning the two identifier spaces is what forces them to be re-checked together.
     */
    @Test
    fun pinnedMigrationIdentifiersAreCoherent() {
        val oracle = loadOracle()
        val grdb = oracle.getJSONArray("grdbMigrations").strings()
        assertEquals("duplicate GRDB migration identifier in schema_oracle.json", grdb.size, grdb.toSet().size)
        grdb.forEachIndexed { i, id ->
            val n = id.removePrefix("v").takeWhile { it.isDigit() }.toIntOrNull()
            assertEquals(
                "GRDB migration '$id' claims v$n but is #${i + 1} in registration order — two migrations " +
                    "claiming the same vN, or a gap, makes the GRDB-name <-> Room-version mapping ambiguous.",
                i + 1,
                n,
            )
        }
        // loadRoomSchema asserts the exported version equals this; call it so the check is not vacuous.
        loadRoomSchema(oracle.getInt("roomVersion"))
    }

}

private fun JSONArray?.orEmptyArray(): JSONArray = this ?: JSONArray()
private fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }
