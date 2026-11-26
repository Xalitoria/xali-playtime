package mc.xalitoria.playtime.paper.data.model

import com.xalitoria.util.time.Period
import net.xalitoria.playtime.PlaytimeEntry
import net.xalitoria.playtime.PlaytimePeriod
import net.xalitoria.playtime.PlaytimeStats
import java.util.UUID

/** A player the plugin has seen. */
data class Profile(val uuid: UUID, val name: String)

/** What the database holds of one player; [periods] has the active time of every [Period]. */
data class Stats(
    override val player: UUID,
    override val name: String,
    override val activeMillis: Long,
    override val connectedMillis: Long,
    override val afkMillis: Long,
    val periods: Map<Period, Long>,
    override val joins: Int,
    override val firstSeen: Long,
    override val lastSeen: Long,
) : PlaytimeStats {
    override val totalMillis: Long get() = activeMillis + afkMillis
    override val activeTodayMillis: Long get() = of(Period.DAY)
    override val activeWeekMillis: Long get() = of(Period.WEEK)
    override val activeMonthMillis: Long get() = of(Period.MONTH)
    override val activeYearMillis: Long get() = of(Period.YEAR)

    override fun activeIn(period: PlaytimePeriod): Long = of(Period.valueOf(period.name))

    /** The active time of [period]: what the database held when this was read. */
    fun of(period: Period): Long = periods[period] ?: 0

    /** The same with what an online player has earned that is not written yet. */
    fun plus(active: Long, afk: Long, connected: Long) = copy(
        activeMillis = activeMillis + active,
        afkMillis = afkMillis + afk,
        connectedMillis = connectedMillis + connected,
        // What was earned since is in the present, so it is in every period (a rolling one and the current calendar one).
        periods = periods.mapValues { it.value + active },
    )
}

/** A place on a leaderboard; equal times share a place. */
data class Ranked(
    override val position: Int,
    override val player: UUID,
    override val name: String,
    override val activeMillis: Long,
) : PlaytimeEntry

/** One day of a player: [day] is the number of days since 1970-01-01 of the day on the server's clock (`PeriodClock.dayOf`). */
data class Day(val day: Long, val activeMillis: Long, val connectedMillis: Long, val afkMillis: Long = 0)
