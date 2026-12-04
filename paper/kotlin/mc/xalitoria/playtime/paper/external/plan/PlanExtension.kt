package mc.xalitoria.playtime.paper.external.plan

import com.djrapitops.plan.extension.CallEvents
import com.djrapitops.plan.extension.DataExtension
import com.djrapitops.plan.extension.ElementOrder
import com.djrapitops.plan.extension.FormatType
import com.djrapitops.plan.extension.annotation.NumberProvider
import com.djrapitops.plan.extension.annotation.PluginInfo
import com.djrapitops.plan.extension.annotation.Tab
import com.djrapitops.plan.extension.annotation.TabInfo
import com.djrapitops.plan.extension.annotation.TableProvider
import com.djrapitops.plan.extension.icon.Color
import com.djrapitops.plan.extension.icon.Family
import com.djrapitops.plan.extension.icon.Icon
import com.djrapitops.plan.extension.table.Table
import com.xalitoria.playtime.storage.NetworkRepository
import kotlinx.coroutines.runBlocking
import mc.xalitoria.playtime.paper.XaliPlaytime
import mc.xalitoria.playtime.paper.XaliPlaytime.Companion.debug
import mc.xalitoria.playtime.paper.data.db.repository.PlaytimeRepository
import com.xalitoria.util.time.Period
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * What the play time adds to Plan: per player their active time (all of it, the week and the month), the time they were
 * AFK and their place, with a table of their latest days; per server the active time of everyone on it and its leaderboard.
 * The servers added up are on the proxy's page (the `velocity` module). Plan
 * has its own "playtime", which counts every second connected; this is the part of it that was active.
 *
 * Plan calls these methods off the server thread, so they read the database directly. Every Plan class is used only from here
 * and [PlanHook], which the plugin touches only once Plan is known to be installed.
 */
@PluginInfo(name = "XaliPlaytime", iconName = "hourglass-half", iconFamily = Family.SOLID, color = Color.LIGHT_GREEN)
@TabInfo(tab = "Days", iconName = "calendar-days", iconFamily = Family.SOLID, elementOrder = [ElementOrder.TABLE])
class PlanExtension(private val plugin: XaliPlaytime) : DataExtension {
    private class CachedStats<T>(val value: T, val at: Long)
    private val netCache = ConcurrentHashMap<UUID, CachedStats<mc.xalitoria.playtime.paper.data.model.Stats?>>()
    private val serverCache = ConcurrentHashMap<UUID, CachedStats<mc.xalitoria.playtime.paper.data.model.Stats?>>()

    private val server get() = plugin.config.data.serverName
    private val days get() = plugin.config.data.plan.days.coerceIn(1, 90)

    /** A player's page is refreshed when they join and leave, the server's every so often. */
    override fun callExtensionMethodsOn() = arrayOf(
        CallEvents.PLAYER_JOIN, CallEvents.PLAYER_LEAVE, CallEvents.SERVER_EXTENSION_REGISTER, CallEvents.SERVER_PERIODICAL,
    )

    @NumberProvider(text = "Active time", description = "Time spent playing, not AFK", iconName = "hourglass-half", iconFamily = Family.SOLID, iconColor = Color.LIGHT_GREEN, priority = 20, format = FormatType.TIME_MILLISECONDS)
    fun active(playerUUID: UUID): Long = stats(playerUUID)?.activeMillis ?: 0

    @NumberProvider(text = "Active time (this week)", description = "Time spent playing this calendar week", iconName = "calendar-week", iconFamily = Family.SOLID, iconColor = Color.LIGHT_GREEN, priority = 19, format = FormatType.TIME_MILLISECONDS)
    fun activeWeek(playerUUID: UUID): Long = stats(playerUUID)?.activeWeekMillis ?: 0

    @NumberProvider(text = "Active time (this month)", description = "Time spent playing this calendar month", iconName = "calendar", iconFamily = Family.SOLID, iconColor = Color.LIGHT_GREEN, priority = 18, format = FormatType.TIME_MILLISECONDS)
    fun activeMonth(playerUUID: UUID): Long = stats(playerUUID)?.activeMonthMillis ?: 0

    @NumberProvider(text = "Active time (this year)", description = "Time spent playing this calendar year", iconName = "calendar-days", iconFamily = Family.SOLID, iconColor = Color.LIGHT_GREEN, priority = 16, format = FormatType.TIME_MILLISECONDS)
    fun activeYear(playerUUID: UUID): Long = stats(playerUUID)?.activeYearMillis ?: 0

    @NumberProvider(text = "AFK time", description = "Time spent AFK", iconName = "bed", iconFamily = Family.SOLID, iconColor = Color.GREY, priority = 17, format = FormatType.TIME_MILLISECONDS)
    fun afk(playerUUID: UUID): Long = stats(playerUUID)?.afkMillis ?: 0

    @NumberProvider(text = "Active time (this server)", description = "Time spent playing on this server", iconName = "server", iconFamily = Family.SOLID, iconColor = Color.LIGHT_GREEN, priority = 15, format = FormatType.TIME_MILLISECONDS)
    fun activeHere(playerUUID: UUID): Long = serverStats(playerUUID)?.activeMillis ?: 0

    @NumberProvider(text = "AFK time (this server)", description = "Time spent AFK on this server", iconName = "bed", iconFamily = Family.SOLID, iconColor = Color.GREY, priority = 14, format = FormatType.TIME_MILLISECONDS)
    fun afkHere(playerUUID: UUID): Long = serverStats(playerUUID)?.afkMillis ?: 0

    @NumberProvider(text = "Place", description = "On the leaderboard of all time", iconName = "ranking-star", iconFamily = Family.SOLID, iconColor = Color.AMBER, priority = 13)
    fun place(playerUUID: UUID): Long = plugin.service.positionOf(playerUUID, Period.ALL).toLong()

    @Tab("Days")
    @TableProvider(tableColor = Color.LIGHT_GREEN)
    fun latestDays(playerUUID: UUID): Table {
        val table = Table.builder()
            .columnOne("Day", Icon(Family.SOLID, "calendar-day", Color.NONE))
            .columnTwo("Active", Icon(Family.SOLID, "hourglass-half", Color.NONE))
            .columnThree("AFK", Icon(Family.SOLID, "bed", Color.NONE))
            .columnFour("Total", Icon(Family.SOLID, "plug", Color.NONE))
        val onlyHere = if (plugin.service.isProxyMode) server else null
        query(emptyList()) { PlaytimeRepository.days(playerUUID, days, plugin.service.clock, server = onlyHere) }.forEach {
            table.addRow(DAY.format(LocalDate.ofEpochDay(it.day)), words(it.activeMillis), words(it.afkMillis), words(it.activeMillis + it.afkMillis))
        }
        return table.build()
    }

    @NumberProvider(text = "Active time (today)", description = "Played on this server today", iconName = "hourglass-half", iconFamily = Family.SOLID, iconColor = Color.LIGHT_GREEN, priority = 20, format = FormatType.TIME_MILLISECONDS)
    fun activeToday(): Long = query(0) { NetworkRepository.totalActive(server = server, from = plugin.service.clock.window(Period.DAY).from) }

    @NumberProvider(text = "Active time (total)", description = "Played on this server by everyone since counting began", iconName = "hourglass-half", iconFamily = Family.SOLID, iconColor = Color.LIGHT_GREEN, priority = 19, format = FormatType.TIME_MILLISECONDS)
    fun activeTotal(): Long = query(0) { NetworkRepository.totalActive(server = server) }

    @NumberProvider(text = "AFK time (today)", description = "Spent AFK on this server today", iconName = "bed", iconFamily = Family.SOLID, iconColor = Color.GREY, priority = 18, format = FormatType.TIME_MILLISECONDS)
    fun afkToday(): Long = query(0) { NetworkRepository.totalAfk(server = server, from = plugin.service.clock.window(Period.DAY).from) }

    @NumberProvider(text = "AFK time (total)", description = "Spent AFK on this server by everyone since counting began", iconName = "bed", iconFamily = Family.SOLID, iconColor = Color.GREY, priority = 17, format = FormatType.TIME_MILLISECONDS)
    fun afkTotal(): Long = query(0) { NetworkRepository.totalAfk(server = server) }

    @TableProvider(tableColor = Color.LIGHT_GREEN)
    fun mostActive(): Table {
        val table = Table.builder()
            .columnOne("Player", Icon(Family.SOLID, "user", Color.NONE))
            .columnTwo("Active", Icon(Family.SOLID, "hourglass-half", Color.NONE))
        query(emptyList()) { NetworkRepository.top(TOP, server) }.forEach { table.addRow(it.name, words(it.activeMillis)) }
        return table.build()
    }

    /** What the database has of the player, and what they have earned since it was written when they are online. */
    private fun stats(uuid: UUID): mc.xalitoria.playtime.paper.data.model.Stats? {
        val now = System.currentTimeMillis()
        netCache[uuid]?.takeIf { now - it.at < CACHE_TTL_MILLIS }?.let { return it.value }
        val loaded = query(null) { plugin.service.stats(uuid) }
        if (netCache.size > 256) netCache.entries.removeIf { now - it.value.at >= CACHE_TTL_MILLIS }
        netCache[uuid] = CachedStats(loaded, now)
        return loaded
    }

    private fun serverStats(uuid: UUID): mc.xalitoria.playtime.paper.data.model.Stats? {
        val now = System.currentTimeMillis()
        serverCache[uuid]?.takeIf { now - it.at < CACHE_TTL_MILLIS }?.let { return it.value }
        val loaded = query(null) { plugin.service.serverStats(uuid) }
        if (serverCache.size > 256) serverCache.entries.removeIf { now - it.value.at >= CACHE_TTL_MILLIS }
        serverCache[uuid] = CachedStats(loaded, now)
        return loaded
    }

    private fun words(millis: Long) = plugin.service.words(millis / 1000)

    /** Runs a database read; a failure shows [fallback] on the page and a line in the debug log, never an error in Plan. */
    private fun <T> query(fallback: T, read: suspend () -> T): T = try {
        runBlocking { read() }
    } catch (e: Exception) {
        debug("Plan could not read the play time: {0}", e)
        fallback
    }

    private companion object {
        const val TOP = 10
        const val CACHE_TTL_MILLIS = 5_000L
        val DAY: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE
    }
}
