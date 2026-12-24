package com.ezhou.rotblock.data

import com.ezhou.rotblock.policy.ChangeDirection

private const val DIAL_ID_PREFIX = "setting:"

/**
 * A setting that decides how hard it is to get past a rule.
 *
 * Only [PendingChangeQueue] may write one. A loosened dial that applied at once would undo the wait
 * on every rule: set the delay to nothing, then edit freely.
 */
enum class Dial(
    private val key: String,
    val label: String,
    val range: IntRange,
    private val loosens: (old: Int, new: Int) -> Boolean,
) {
    PAUSE_COOLDOWN("pause_cooldown", "Cooldown before a pause starts", 0..600, { old, new -> new < old }),
    PAUSES_PER_DAY("pauses_per_day", "Pauses allowed per day", 0..50, ::raisesCap),
    PAUSE_MINUTES_PER_DAY("pause_minutes_per_day", "Pause minutes per day", 0..24 * 60, ::raisesCap),

    /** Every move loosens: whichever way the hour goes, a budget already spent can come back early. */
    DAY_START_HOUR("day_start_hour", "Day resets at", 0..23, { old, new -> new != old }),
    LOOSENING_DELAY("loosening_delay", "Wait before a loosening applies", 0..7 * 24 * 60, { old, new -> new < old });

    /** What the queue and the audit log file this dial under, beside the target ids of rules. */
    val id: String get() = DIAL_ID_PREFIX + key

    fun read(settings: RotblockSettings): Int = when (this) {
        PAUSE_COOLDOWN -> settings.cooldownSeconds
        PAUSES_PER_DAY -> settings.maxPausesPerDay
        PAUSE_MINUTES_PER_DAY -> settings.maxPauseMinutesPerDay
        DAY_START_HOUR -> settings.dayStartHour
        LOOSENING_DELAY -> settings.weakeningDelayMinutes
    }

    fun classify(old: Int, new: Int): ChangeDirection = when {
        old == new -> ChangeDirection.NEUTRAL
        loosens(old, new) -> ChangeDirection.WEAKENING
        else -> ChangeDirection.STRENGTHENING
    }

    fun format(value: Int): String = when (this) {
        PAUSE_COOLDOWN -> if (value == 0) "off" else "${value}s"
        PAUSES_PER_DAY -> if (value == 0) "unlimited" else "$value"
        PAUSE_MINUTES_PER_DAY -> if (value == 0) "unlimited" else "$value min"
        DAY_START_HOUR -> "$value:00"
        LOOSENING_DELAY -> when (value) {
            0 -> "off"
            in 1..59 -> "$value min"
            else -> "${value / 60}h ${value % 60}m".removeSuffix(" 0m")
        }
    }

    fun describe(old: Int, new: Int): String = "$label: ${format(old)} to ${format(new)}"

    companion object {
        fun of(id: String): Dial? = entries.firstOrNull { it.id == id }
    }
}

/** For a cap where 0 means there is none. */
private fun raisesCap(old: Int, new: Int): Boolean = old != 0 && (new == 0 || new > old)
