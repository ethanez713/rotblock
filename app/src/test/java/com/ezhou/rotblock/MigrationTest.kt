package com.ezhou.rotblock

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.ezhou.rotblock.data.MIGRATIONS
import java.io.File
import java.lang.reflect.Proxy
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

private data class Column(val type: String, val notNull: Boolean, val default: String?)

private val ADD_COLUMN =
    Regex("""ALTER TABLE (\w+) ADD COLUMN (\w+) (\w+)( NOT NULL)?(?: DEFAULT (.+))?""")

/**
 * Holds each migration to the schemas Room exported: the columns of the old file plus what the
 * migration adds have to be the columns the new version expects, or the app will not open the file.
 *
 * Added columns are also required to be nullable or carry a default, which is what keeps the rows
 * already in the file, queued changes among them.
 */
class MigrationTest {

    private fun schema(version: Int): Map<String, Map<String, Column>> {
        val file = File("schemas/com.ezhou.rotblock.data.RotblockDatabase/$version.json")
        val entities = JSONObject(file.readText()).getJSONObject("database").getJSONArray("entities")
        return (0 until entities.length()).map(entities::getJSONObject).associate { entity ->
            val fields = entity.getJSONArray("fields")
            entity.getString("tableName") to (0 until fields.length()).map(fields::getJSONObject).associate {
                it.getString("columnName") to Column(
                    it.getString("affinity"),
                    it.optBoolean("notNull"),
                    it.optString("defaultValue").takeIf { text -> text.isNotEmpty() },
                )
            }
        }
    }

    private fun statementsOf(migration: Migration): List<String> {
        val statements = mutableListOf<String>()
        val db = Proxy.newProxyInstance(
            javaClass.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
        ) { _, method, args ->
            check(method.name == "execSQL") { "unexpected ${method.name}" }
            statements += args[0] as String
            null
        } as SupportSQLiteDatabase
        migration.migrate(db)
        return statements
    }

    @Test
    fun `every version has a way to the next one`() {
        val latest = File("schemas/com.ezhou.rotblock.data.RotblockDatabase").list().orEmpty()
            .maxOf { it.removeSuffix(".json").toInt() }
        assertEquals((1 until latest).map { it to it + 1 }, MIGRATIONS.map { it.startVersion to it.endVersion })
    }

    @Test
    fun `an old file gains exactly the columns the next version expects`() {
        for (migration in MIGRATIONS) {
            val statements = statementsOf(migration)
            if (statements.any { it.startsWith("CREATE TABLE") }) continue
            val migrated = schema(migration.startVersion).mapValues { it.value.toMutableMap() }
            for (sql in statements) {
                val (table, name, type, notNull, default) = checkNotNull(ADD_COLUMN.matchEntire(sql)) { sql }.destructured
                check(notNull.isEmpty() || default.isNotEmpty()) { "existing rows have no value for $name" }
                migrated.getValue(table)[name] = Column(type, notNull.isNotEmpty(), default.ifEmpty { null })
            }
            assertEquals("to ${migration.endVersion}", schema(migration.endVersion), migrated)
        }
    }
}
