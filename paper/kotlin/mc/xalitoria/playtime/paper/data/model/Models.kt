package mc.xalitoria.playtime.paper.data.model

import com.xalitoria.util.time.Period
import net.xalitoria.playtime.PlaytimeEntry
import net.xalitoria.playtime.PlaytimePeriod
import net.xalitoria.playtime.PlaytimeStats
import net.xalitoria.playtime.ServerPlaytime
import java.util.UUID

/** A player the plugin has seen. */
data class Profile(val uuid: UUID, val name: String)

/** What the database holds of one player for a scope (whole network or one server); [periods] and [afkPeriods] hold each [Period]. */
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
    val afkPeriods: Map<Period, Long> = mapOf(Period.ALL to afkMillis),
) : PlaytimeStats {
    override val totalMillis: Long get() = activeMillis + afkMillis
    override val activeTodayMillis: Long get() = of(Period.DAY)
    override val activeWeekMillis: Long get() = of(Period.WEEK)
    override val activeMonthMillis: Long get() = of(Period.MONTH)
    override val activeYearMillis: Long get() = of(Period.YEAR)

    override fun activeIn(period: PlaytimePeriod): Long = of(Period.valueOf(period.name))

    override fun afkIn(period: PlaytimePeriod): Long = afkOf(Period.valueOf(period.name))

    /** The active time of [period]: what the database held when this was read. */
    fun of(period: Period): Long = periods[period] ?: 0

    /** The AFK time of [period]: what the database held when this was read. */
    fun afkOf(period: Period): Long = afkPeriods[period] ?: 0

    /** The same with what an online player has earned that is not written yet. */
    fun plus(active: Long, afk: Long, connected: Long) = copy(
        activeMillis = activeMillis + active,
        afkMillis = afkMillis + afk,
        connectedMillis = connectedMillis + connected,
        // What was earned since is in the present, so it is in every period (a rolling one and the current calendar one).
        periods = periods.mapValues { it.value + active },
        afkPeriods = afkPeriods.mapValues { it.value + afk },
    )
}

/** A player's play time on one specific server of the network. */
data class ServerBreakdown(
    override val server: String,
    override val activeMillis: Long,
    override val connectedMillis: Long,
    override val afkMillis: Long = 0,
) : ServerPlaytime {
    override val totalMillis: Long get() = activeMillis + afkMillis
}

/** Both whole-network and local-server stats of one player, plus their breakdown across every server. */
data class ScopedStats(
    val network: Stats,
    val server: Stats,
    val servers: List<ServerBreakdown>,
) {
    /** Adds live unsaved time earned on [localServer] to the network, local server, and per-server breakdown. */
    fun plus(active: Long, afk: Long, connected: Long, localServer: String): ScopedStats {
        if (active == 0L && afk == 0L && connected == 0L) return this
        var matched = false
        val updated = servers.map { entry ->
            if (entry.server == localServer) {
                matched = true
                entry.copy(
                    activeMillis = entry.activeMillis + active,
                    connectedMillis = entry.connectedMillis + connected,
                    afkMillis = entry.afkMillis + afk,
                )
            } else entry
        }.toMutableList()
        if (!matched) updated.add(ServerBreakdown(localServer, active, connected, afk))
        updated.sortWith(compareByDescending<ServerBreakdown> { it.activeMillis }.thenBy { it.server })
        return ScopedStats(
            network = network.plus(active, afk, connected),
            server = server.plus(active, afk, connected),
            servers = updated,
        )
    }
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
