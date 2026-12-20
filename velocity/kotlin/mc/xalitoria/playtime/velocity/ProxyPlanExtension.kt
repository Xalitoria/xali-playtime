package mc.xalitoria.playtime.velocity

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
import com.xalitoria.playtime.storage.NetworkRepository.PlayerServer
import com.xalitoria.playtime.storage.NetworkRepository.ServerTotal
import com.xalitoria.util.time.Period
import mc.xalitoria.playtime.velocity.ProxyConfig.Plan
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * XaliPlaytime's card on Plan's network pages: the active time of every server that shares the database, added up, and what
 * each server and each of the most active players has contributed. On a player's page: their time over the whole network and
 * on each server. The servers' own XaliPlaytime adds the same for itself on its server page.
 *
 * Plan calls these off the proxy's threads, so they read the database directly; a read that fails shows 0 and a line in the
 * debug log.
 */
@PluginInfo(name = "XaliPlaytime", iconName = "hourglass-half", iconFamily = Family.SOLID, color = Color.LIGHT_GREEN)
@TabInfo(tab = "Servers", iconName = "server", iconFamily = Family.SOLID, elementOrder = [ElementOrder.TABLE])
class ProxyPlanExtension(
    private val config: () -> Plan,
    private val displayNames: () -> Map<String, String> = { emptyMap() },
    private val debug: (String) -> Unit,
) : DataExtension {
    private class Cached<T>(val value: T, val at: Long)

    private val playerServersCache = ConcurrentHashMap<UUID, Cached<List<PlayerServer>>>()

    @Volatile
    private var serverListCache: Cached<Pair<Int, List<ServerTotal>>>? = null

    @Volatile
    private var displayNamesCache: Cached<Map<String, String>>? = null

    override fun callExtensionMethodsOn() = arrayOf(
        CallEvents.PLAYER_JOIN, CallEvents.PLAYER_LEAVE, CallEvents.SERVER_EXTENSION_REGISTER, CallEvents.SERVER_PERIODICAL,
    )

    @NumberProvider(text = "Active time (today)", description = "Played on every server today", iconName = "hourglass-half", iconFamily = Family.SOLID, iconColor = Color.LIGHT_GREEN, priority = 20, format = FormatType.TIME_MILLISECONDS)
    fun activeToday(): Long = read(0) { NetworkRepository.totalActive(from = ProxyTime.clock.window(Period.DAY).from) }

    @NumberProvider(text = "Active time (this week)", description = "Played on every server this calendar week", iconName = "calendar-week", iconFamily = Family.SOLID, iconColor = Color.LIGHT_GREEN, priority = 19, format = FormatType.TIME_MILLISECONDS)
    fun activeWeek(): Long = read(0) { NetworkRepository.totalActive(from = ProxyTime.clock.window(Period.WEEK).from) }

    @NumberProvider(text = "Active time (total)", description = "Played on every server since counting began", iconName = "hourglass-half", iconFamily = Family.SOLID, iconColor = Color.LIGHT_GREEN, priority = 18, format = FormatType.TIME_MILLISECONDS)
    fun activeTotal(): Long = read(0) { NetworkRepository.totalActive() }

    @NumberProvider(text = "Servers counting", description = "Servers that have added play time", iconName = "server", iconFamily = Family.SOLID, iconColor = Color.GREY, priority = 17)
    fun serversCounting(): Long = cachedServers(config().days).size.toLong()

    @Tab("Servers")
    @TableProvider(tableColor = Color.LIGHT_GREEN)
    fun servers(): Table {
        val days = config().days
        val table = Table.builder()
            .columnOne("Server", Icon(Family.SOLID, "server", Color.NONE))
            .columnTwo("Active", Icon(Family.SOLID, "hourglass-half", Color.NONE))
            .columnThree("Active ($days days)", Icon(Family.SOLID, "calendar-week", Color.NONE))
            .columnFour("Players", Icon(Family.SOLID, "users", Color.NONE))
        val names = resolveDisplayNames()
        cachedServers(days).forEach {
            table.addRow(displayNameOf(it.server, names), words(it.activeMillis), words(it.recentMillis), it.players)
        }
        return table.build()
    }

    @TableProvider(tableColor = Color.LIGHT_GREEN)
    fun mostActive(): Table {
        val table = Table.builder()
            .columnOne("Player", Icon(Family.SOLID, "user", Color.NONE))
            .columnTwo("Active", Icon(Family.SOLID, "hourglass-half", Color.NONE))
        read(emptyList()) { NetworkRepository.top(config().top) }.forEach { table.addRow(it.name, words(it.activeMillis)) }
        return table.build()
    }

    @NumberProvider(text = "Active time (network)", description = "Played on every server", iconName = "hourglass-half", iconFamily = Family.SOLID, iconColor = Color.LIGHT_GREEN, priority = 20, format = FormatType.TIME_MILLISECONDS)
    fun playerActive(playerUUID: UUID): Long = cachedPlayerServers(playerUUID).sumOf { it.activeMillis }

    @NumberProvider(text = "Active time (network, this week)", description = "Played on every server this calendar week", iconName = "calendar-week", iconFamily = Family.SOLID, iconColor = Color.LIGHT_GREEN, priority = 19, format = FormatType.TIME_MILLISECONDS)
    fun playerActiveWeek(playerUUID: UUID): Long = read(0) { NetworkRepository.playerActive(playerUUID, ProxyTime.clock.window(Period.WEEK).from) }

    @NumberProvider(text = "AFK time (network)", description = "Time spent AFK on any server", iconName = "bed", iconFamily = Family.SOLID, iconColor = Color.GREY, priority = 18, format = FormatType.TIME_MILLISECONDS)
    fun playerAfk(playerUUID: UUID): Long = cachedPlayerServers(playerUUID).sumOf { it.afkMillis }

    @Tab("Servers")
    @TableProvider(tableColor = Color.LIGHT_GREEN)
    fun playerServers(playerUUID: UUID): Table {
        val table = Table.builder()
            .columnOne("Server", Icon(Family.SOLID, "server", Color.NONE))
            .columnTwo("Active", Icon(Family.SOLID, "hourglass-half", Color.NONE))
            .columnThree("AFK", Icon(Family.SOLID, "bed", Color.NONE))
            .columnFour("Total", Icon(Family.SOLID, "plug", Color.NONE))
        val names = resolveDisplayNames()
        cachedPlayerServers(playerUUID).forEach {
            table.addRow(displayNameOf(it.server, names), words(it.activeMillis), words(it.afkMillis), words(it.activeMillis + it.afkMillis))
        }
        return table.build()
    }

    private fun cachedPlayerServers(playerUUID: UUID): List<PlayerServer> {
        val now = System.currentTimeMillis()
        playerServersCache[playerUUID]?.takeIf { now - it.at < CACHE_TTL_MILLIS }?.let { return it.value }
        val loaded = read(emptyList()) { NetworkRepository.playerServers(playerUUID) }
        if (playerServersCache.size > 256) playerServersCache.entries.removeIf { now - it.value.at >= CACHE_TTL_MILLIS }
        playerServersCache[playerUUID] = Cached(loaded, now)
        return loaded
    }

    private fun cachedServers(days: Int): List<ServerTotal> {
        val now = System.currentTimeMillis()
        serverListCache?.takeIf { it.value.first == days && now - it.at < CACHE_TTL_MILLIS }?.let { return it.value.second }
        val loaded = read(emptyList()) {
            NetworkRepository.servers(recentFrom = ProxyTime.clock.let { it.startOf(it.dayOf(now) - days + 1) })
        }
        serverListCache = Cached(days to loaded, now)
        return loaded
    }

    private fun resolveDisplayNames(): Map<String, String> {
        val now = System.currentTimeMillis()
        displayNamesCache?.takeIf { now - it.at < CACHE_TTL_MILLIS }?.let { return it.value }
        val merged = HashMap<String, String>()
        for ((key, value) in read(emptyMap()) { NetworkRepository.serverDisplayNames() }) if (value.isNotBlank()) merged[key.lowercase()] = value
        for ((key, value) in displayNames()) if (value.isNotBlank()) merged[key.lowercase()] = value
        displayNamesCache = Cached(merged, now)
        return merged
    }

    private fun displayNameOf(server: String, names: Map<String, String>): String =
        names[server.lowercase()]?.takeIf { it.isNotBlank() } ?: server

    private fun <T> read(fallback: T, query: () -> T): T = try {
        query()
    } catch (e: Exception) {
        debug("Plan could not read the play time: $e")
        fallback
    }

    companion object {
        private const val CACHE_TTL_MILLIS = 5_000L

        /** `1d 2h 3m` for [millis]: the two largest units that are not zero, the way Plan's tables are read. */
        fun words(millis: Long): String {
            var seconds = millis / 1000
            if (seconds < 60) return "${seconds}s"
            val days = seconds / 86_400
            seconds %= 86_400
            val hours = seconds / 3600
            seconds %= 3600
            val minutes = seconds / 60
            return buildList {
                if (days > 0) add("${days}d")
                if (hours > 0) add("${hours}h")
                if (minutes > 0) add("${minutes}m")
            }.take(2).joinToString(" ")
        }
    }
}
