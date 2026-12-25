package com.nuvio.app.features.player

/**
 * Night mode turned on by the clock (N8): between [startMinute] and [endMinute] (minutes after local midnight; the
 * window may run past midnight) the player uses [level] while the saved night mode is Off. Off by default.
 */
data class NightModeSchedule(
    val enabled: Boolean = false,
    val startMinute: Int = 22 * 60,
    val endMinute: Int = 7 * 60,
    val level: NightMode = NightMode.MEDIUM,
) {
    /** Whether [minuteOfDay] falls in the window. A window that starts where it ends covers nothing. */
    fun covers(minuteOfDay: Int): Boolean = when {
        !enabled || startMinute == endMinute -> false
        startMinute < endMinute -> minuteOfDay in startMinute until endMinute
        else -> minuteOfDay >= startMinute || minuteOfDay < endMinute
    }

    /** This schedule starting at [minute], or null when that is its end: such a window would never run. */
    fun withStart(minute: Int): NightModeSchedule? = if (minute == endMinute) null else copy(startMinute = minute)

    /** This schedule ending at [minute], or null when that is its start: such a window would never run. */
    fun withEnd(minute: Int): NightModeSchedule? = if (minute == startMinute) null else copy(endMinute = minute)

    /** "1;1320;420;medium": enabled, start, end, level. */
    fun encode(): String =
        listOf(if (enabled) "1" else "0", startMinute, endMinute, level.settingValue).joinToString(";")

    companion object {
        val Levels = listOf(NightMode.LIGHT, NightMode.MEDIUM, NightMode.STRONG)

        fun decode(raw: String?): NightModeSchedule {
            val parts = raw?.split(';') ?: return NightModeSchedule()
            if (parts.size != 4) return NightModeSchedule()
            val minutes = 0 until MinutesPerDay
            val start = parts[1].toIntOrNull()?.takeIf { it in minutes } ?: return NightModeSchedule()
            val end = parts[2].toIntOrNull()?.takeIf { it in minutes } ?: return NightModeSchedule()
            val level = NightMode.fromSettingValue(parts[3]).takeIf { it != NightMode.OFF } ?: NightMode.MEDIUM
            return NightModeSchedule(enabled = parts[0] == "1", startMinute = start, endMinute = end, level = level)
        }
    }
}

internal const val MinutesPerDay = 24 * 60

/**
 * The night mode the player uses at [minuteOfDay]: a choice made in the player this session wins ([sessionOverride],
 * even Off); else the scheduled level inside the window while the saved mode is Off; else the saved mode.
 */
internal fun effectiveNightMode(
    saved: NightMode,
    schedule: NightModeSchedule,
    minuteOfDay: Int,
    sessionOverride: NightMode?,
): NightMode = sessionOverride ?: if (saved == NightMode.OFF && schedule.covers(minuteOfDay)) schedule.level else saved

/** "22:00" for a minute of the day. */
internal fun formatMinuteOfDay(minute: Int): String {
    val hours = (minute / 60).toString().padStart(2, '0')
    val minutes = (minute % 60).toString().padStart(2, '0')
    return "$hours:$minutes"
}

/** The local wall-clock minute of the day (0 until 1440). */
internal expect fun localMinuteOfDay(): Int
