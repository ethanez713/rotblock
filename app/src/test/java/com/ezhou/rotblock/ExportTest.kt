package com.ezhou.rotblock

import androidx.room.DatabaseConfiguration
import androidx.room.InvalidationTracker
import androidx.sqlite.db.SupportSQLiteOpenHelper
import com.ezhou.rotblock.audit.AuditEvent
import com.ezhou.rotblock.audit.AuditType
import com.ezhou.rotblock.data.DailyUsage
import com.ezhou.rotblock.data.PendingChangeDao
import com.ezhou.rotblock.data.RotblockDatabase
import com.ezhou.rotblock.data.RotblockSettings
import com.ezhou.rotblock.data.UsageSessionEntity
import com.ezhou.rotblock.data.buildExport
import com.ezhou.rotblock.policy.Policy
import com.ezhou.rotblock.policy.TargetKind
import java.lang.reflect.Modifier
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A real Room database is not reachable from a plain-JVM test: its SQLite driver needs an Android
 * runtime. So this wraps fake DAOs in a [RotblockDatabase] whose only working part is handing them out.
 */
class ExportTest {
    private fun fakeDb(
        policies: List<Policy> = emptyList(),
        sessions: List<UsageSessionEntity> = emptyList(),
        events: List<AuditEvent> = emptyList(),
        days: List<DailyUsage> = emptyList(),
    ): RotblockDatabase = object : RotblockDatabase() {
        override fun policyDao() = FakePolicyDao(*policies.toTypedArray())
        override fun usageDao() = FakeUsageDao().apply { sessions.forEach { runBlocking { insert(it) } } }
        override fun auditDao() = FakeAuditDao().apply { rows += events }
        override fun dailyUsageDao() = FakeDailyUsageDao().apply { rows += days }
        override fun pendingChangeDao(): PendingChangeDao = error("unused in export")

        override fun createOpenHelper(config: DatabaseConfiguration): SupportSQLiteOpenHelper = error("unused in export")
        // RoomDatabase's own constructor calls this eagerly, so it must return something rather
        // than throw -- buildExport never touches invalidation, only the dao getters above.
        override fun createInvalidationTracker(): InvalidationTracker = InvalidationTracker(this)
        override fun clearAllTables() = error("unused in export")
    }

    @Test
    fun `round-trips policies, audit events and usage sessions with correct counts`() = runBlocking {
        val policies = listOf(
            Policy(id = "app:com.reddit.frontpage", kind = TargetKind.APP, matcher = "com.reddit.frontpage", label = "Reddit"),
            Policy(id = "web:reddit.com", kind = TargetKind.WEBSITE, matcher = "reddit.com", label = "Reddit web", quotaSeconds = 180),
        )
        val sessions = listOf(
            UsageSessionEntity(targetId = "app:com.reddit.frontpage", startMs = 1_000, endMs = 2_000),
            UsageSessionEntity(targetId = "web:reddit.com", startMs = 3_000, endMs = 4_000),
        )
        val events = listOf(
            AuditEvent(tsMs = 1_000, type = AuditType.POLICY_CREATED, targetId = "app:com.reddit.frontpage", detail = "created"),
            AuditEvent(tsMs = 2_000, type = AuditType.PAUSE_STARTED, durationSeconds = 60, detail = "paused"),
            AuditEvent(tsMs = 3_000, type = AuditType.EMERGENCY_SKIP, userReason = "urgent", overBudget = true),
        )

        val json = JSONObject(buildExport(fakeDb(policies, sessions, events), RotblockSettings(), nowMs = 9_999))

        assertEquals(1, json.getInt("format"))
        assertEquals(9_999L, json.getLong("exportedAtMs"))
        assertEquals(2, json.getJSONArray("policies").length())
        assertEquals(2, json.getJSONArray("usageSessions").length())
        assertEquals(3, json.getJSONArray("auditEvents").length())

        val webPolicy = json.getJSONArray("policies").getJSONObject(1)
        assertEquals("web:reddit.com", webPolicy.getString("id"))
        assertEquals(180, webPolicy.getInt("quotaSeconds"))

        val hardBlock = json.getJSONArray("policies").getJSONObject(0)
        assertTrue(hardBlock.isNull("quotaSeconds"))

        val skipEvent = json.getJSONArray("auditEvents").getJSONObject(2)
        assertEquals("urgent", skipEvent.getString("userReason"))
        assertTrue(skipEvent.isNull("targetId"))
        assertTrue(skipEvent.isNull("durationSeconds"))
        assertEquals(true, skipEvent.getBoolean("overBudget"))
    }

    @Test
    fun `empty database produces empty arrays rather than nulls`() = runBlocking {
        val json = JSONObject(buildExport(fakeDb(), RotblockSettings(), nowMs = 0))

        assertEquals(0, json.getJSONArray("policies").length())
        assertEquals(0, json.getJSONArray("usageSessions").length())
        assertEquals(0, json.getJSONArray("auditEvents").length())
        assertTrue(json.has("settings"))
    }

    @Test
    fun `settings are carried through by name and value`() = runBlocking {
        val settings = RotblockSettings(pausedUntilMs = 42, cooldownSeconds = 90, hudEnabled = false)
        val json = JSONObject(buildExport(fakeDb(), settings, nowMs = 0)).getJSONObject("settings")

        assertEquals(42L, json.getLong("pausedUntilMs"))
        assertEquals(90, json.getInt("cooldownSeconds"))
        assertEquals(false, json.getBoolean("hudEnabled"))
    }

    /** The screen promises every setting, so one added later has to be added here too. */
    @Test
    fun `no setting is left out`() = runBlocking {
        val json = JSONObject(buildExport(fakeDb(), RotblockSettings(), nowMs = 0)).getJSONObject("settings")
        val declared = RotblockSettings::class.java.declaredFields
            .filterNot { it.isSynthetic || Modifier.isStatic(it.modifiers) }
            .map { it.name }
        assertEquals(declared.toSet(), json.keys().asSequence().toSet())
    }

    @Test
    fun `the rolled-up days go out, being the only copy of them`() = runBlocking {
        val days = listOf(DailyUsage(1_000, "app:com.example.game", 60_000))
        val json = JSONObject(buildExport(fakeDb(days = days), RotblockSettings(), nowMs = 0))
        val day = json.getJSONArray("dailyUsage").getJSONObject(0)
        assertEquals(1_000L, day.getLong("dayStartMs"))
        assertEquals("app:com.example.game", day.getString("key"))
        assertEquals(60_000L, day.getLong("ms"))
    }
}
