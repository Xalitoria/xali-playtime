package mc.xalitoria.playtime.paper.external

import com.xalitoria.util.cache.OfflineCache
import com.xalitoria.util.time.Period
import mc.xalitoria.playtime.paper.data.model.Ranked
import mc.xalitoria.playtime.paper.data.model.ScopedStats
import mc.xalitoria.playtime.paper.tracking.Session
import net.xalitoria.playtime.PlaytimeScope
import java.util.Locale
import java.util.UUID

/**
 * Pure placeholder resolver for `%xplaytime_...%`, separated from [PlaytimeExpansion] so it has no PlaceholderAPI dependency
 * and can be unit-tested without a server.
 */
internal class PlaytimePlaceholders(
    private val serverName: () -> String,
    private val serverDisplayName: () -> String = serverName,
    private val sessionOf: (UUID) -> Session?,
    private val offlineOf: (UUID) -> OfflineCache.Read<ScopedStats>?,
    private val leaderboardOf: (Period, PlaytimeScope) -> List<Ranked>,
    private val positionOf: (UUID, Period, PlaytimeScope) -> Int,
    private val words: (Long) -> String,
    private val clock: () -> Long,
) {
    fun resolve(player: UUID?, params: String): String? {
        val key = params.lowercase(Locale.ROOT)
        if (key == "server_name") return serverName()
        if (key == "server_display_name") return serverDisplayName()
        if (key.startsWith("top_")) return top(key.removePrefix("top_"), PlaytimeScope.NETWORK)
        if (key.startsWith("network_top_")) return top(key.removePrefix("network_top_"), PlaytimeScope.NETWORK)
        if (key.startsWith("server_top_")) return top(key.removePrefix("server_top_"), PlaytimeScope.SERVER)

        val uuid = player ?: return ""
        val session = sessionOf(uuid)
        val now = clock()

        if (key == "is_afk") return (session?.isAfk(now) ?: false).toString()
        if (key == "network_servers") return serverCount(uuid, session, now)

        if (key.startsWith("network_")) {
            return scoped(uuid, session, now, key.removePrefix("network_"), PlaytimeScope.NETWORK)
        }
        if (key.startsWith("server_")) {
            val rest = key.removePrefix("server_")
            scoped(uuid, session, now, rest, PlaytimeScope.SERVER)?.let { return it }
            return namedServer(uuid, session, now, rest)
        }
        return scoped(uuid, session, now, key, PlaytimeScope.NETWORK)
    }

    private fun scoped(uuid: UUID, session: Session?, now: Long, key: String, scope: PlaytimeScope): String? = when (key) {
        "active" -> active(uuid, session, now, scope)?.let { (it / 1000).toString() }.orEmpty()
        "active_formatted" -> active(uuid, session, now, scope)?.let { words(it / 1000) }.orEmpty()
        "afk" -> afk(uuid, session, now, scope)?.let { (it / 1000).toString() }.orEmpty()
        "afk_formatted" -> afk(uuid, session, now, scope)?.let { words(it / 1000) }.orEmpty()
        "total" -> total(uuid, session, now, scope)?.let { (it / 1000).toString() }.orEmpty()
        "total_formatted" -> total(uuid, session, now, scope)?.let { words(it / 1000) }.orEmpty()
        "connected" -> connected(uuid, session, now, scope)?.let { (it / 1000).toString() }.orEmpty()
        "connected_formatted" -> connected(uuid, session, now, scope)?.let { words(it / 1000) }.orEmpty()
        "position" -> position(uuid, Period.ALL, scope)
        else -> when {
            key.startsWith("position_") -> Period.parse(key.removePrefix("position_"))?.let { position(uuid, it, scope) }
            key.startsWith("active_") -> activeInPeriod(uuid, session, now, key.removePrefix("active_"), scope)
            key.startsWith("afk_") -> afkInPeriod(uuid, session, now, key.removePrefix("afk_"), scope)
            else -> null
        }
    }

    /** `server_<name>_<metric>` for any server on the network (case-insensitive match on server name). */
    private fun namedServer(uuid: UUID, session: Session?, now: Long, rest: String): String? {
        val parsed = parseNamedServer(rest) ?: return null
        val [targetServer, metric, formatted] = parsed
        val here = serverName()
        val millis: Long = if (targetServer.equals(here, ignoreCase = true) && session != null) {
            when (metric) {
                Metric.ACTIVE -> session.serverEstimate(now)
                Metric.AFK -> session.serverAfk(now)
                Metric.TOTAL -> session.serverPlayed(now)
                Metric.CONNECTED -> session.serverConnected(now)
            }
        } else {
            val read = offlineOf(uuid) ?: return ""
            val entry = read.value?.servers?.firstOrNull { it.server.equals(targetServer, ignoreCase = true) }
            val extra = if (targetServer.equals(here, ignoreCase = true)) session else null
            when (metric) {
                Metric.ACTIVE -> (entry?.activeMillis ?: 0) + (extra?.pending(now) ?: 0)
                Metric.AFK -> (entry?.afkMillis ?: 0) + (extra?.pendingAfk(now) ?: 0)
                Metric.TOTAL -> (entry?.totalMillis ?: 0) + (extra?.pending(now) ?: 0) + (extra?.pendingAfk(now) ?: 0)
                Metric.CONNECTED -> (entry?.connectedMillis ?: 0) + (extra?.unsavedConnected(now) ?: 0)
            }
        }
        return format(millis, formatted)
    }

    private fun serverCount(uuid: UUID, session: Session?, now: Long): String {
        val read = offlineOf(uuid) ?: return ""
        val servers = read.value?.servers.orEmpty()
        var count = servers.count { it.activeMillis > 0 || it.afkMillis > 0 || it.connectedMillis > 0 }
        val here = serverName()
        if (session != null && servers.none { it.server.equals(here, ignoreCase = true) && (it.activeMillis > 0 || it.afkMillis > 0 || it.connectedMillis > 0) }) {
            if (session.pending(now) > 0 || session.pendingAfk(now) > 0 || session.unsavedConnected(now) > 0) count++
        }
        return count.toString()
    }

    private fun activeInPeriod(uuid: UUID, session: Session?, now: Long, rest: String, scope: PlaytimeScope): String? {
        val split = Period.split(rest) ?: return null
        val asWords = when (split.rest) {
            "" -> false
            "formatted" -> true
            else -> return null
        }
        val millis: Long = if (split.period == Period.ALL) {
            active(uuid, session, now, scope) ?: return ""
        } else {
            val read = offlineOf(uuid) ?: return ""
            val stats = if (scope == PlaytimeScope.SERVER) read.value?.server else read.value?.network
            (stats?.of(split.period) ?: 0) + (session?.pending(now) ?: 0)
        }
        return format(millis, asWords)
    }

    private fun afkInPeriod(uuid: UUID, session: Session?, now: Long, rest: String, scope: PlaytimeScope): String? {
        val split = Period.split(rest) ?: return null
        val asWords = when (split.rest) {
            "" -> false
            "formatted" -> true
            else -> return null
        }
        val millis: Long = if (split.period == Period.ALL) {
            afk(uuid, session, now, scope) ?: return ""
        } else {
            val read = offlineOf(uuid) ?: return ""
            val stats = if (scope == PlaytimeScope.SERVER) read.value?.server else read.value?.network
            (stats?.afkOf(split.period) ?: 0) + (session?.pendingAfk(now) ?: 0)
        }
        return format(millis, asWords)
    }

    private fun format(millis: Long, asWords: Boolean): String =
        if (asWords) words(millis / 1000) else (millis / 1000).toString()

    private fun active(uuid: UUID, session: Session?, now: Long, scope: PlaytimeScope): Long? =
        if (session != null) {
            if (scope == PlaytimeScope.SERVER) session.serverEstimate(now) else session.estimate(now)
        } else {
            offlineOf(uuid)?.let { read ->
                val stats = if (scope == PlaytimeScope.SERVER) read.value?.server else read.value?.network
                stats?.activeMillis ?: 0
            }
        }

    private fun afk(uuid: UUID, session: Session?, now: Long, scope: PlaytimeScope): Long? =
        if (session != null) {
            if (scope == PlaytimeScope.SERVER) session.serverAfk(now) else session.afk(now)
        } else {
            offlineOf(uuid)?.let { read ->
                val stats = if (scope == PlaytimeScope.SERVER) read.value?.server else read.value?.network
                stats?.afkMillis ?: 0
            }
        }

    private fun total(uuid: UUID, session: Session?, now: Long, scope: PlaytimeScope): Long? =
        if (session != null) {
            if (scope == PlaytimeScope.SERVER) session.serverPlayed(now) else session.played(now)
        } else {
            offlineOf(uuid)?.let { read ->
                val stats = if (scope == PlaytimeScope.SERVER) read.value?.server else read.value?.network
                stats?.totalMillis ?: 0
            }
        }

    private fun connected(uuid: UUID, session: Session?, now: Long, scope: PlaytimeScope): Long? =
        if (session != null) {
            if (scope == PlaytimeScope.SERVER) session.serverConnected(now) else session.connected(now)
        } else {
            offlineOf(uuid)?.let { read ->
                val stats = if (scope == PlaytimeScope.SERVER) read.value?.server else read.value?.network
                stats?.connectedMillis ?: 0
            }
        }

    private fun position(uuid: UUID, period: Period, scope: PlaytimeScope): String =
        positionOf(uuid, period, scope).takeIf { it > 0 }?.toString().orEmpty()

    private fun top(rest: String, scope: PlaytimeScope): String? {
        val split = Period.split(rest)
        val after = split?.rest ?: rest
        val place = after.substringBefore('_').toIntOrNull() ?: return null
        val entry = leaderboardOf(split?.period ?: Period.ALL, scope).getOrNull(place - 1)
        return when (after.substringAfter('_', "")) {
            "name" -> entry?.name.orEmpty()
            "time" -> entry?.let { (it.activeMillis / 1000).toString() }.orEmpty()
            "time_formatted" -> entry?.let { words(it.activeMillis / 1000) }.orEmpty()
            "position" -> entry?.position?.toString().orEmpty()
            else -> null
        }
    }

    /** Playtime metric selector parsed from `%xplaytime_server_<server>_<metric>%` placeholders. */
    internal enum class Metric { ACTIVE, AFK, TOTAL, CONNECTED }

    companion object {
        private val SUFFIXES: List<Triple<String, Metric, Boolean>> = listOf(
            Triple("_active_formatted", Metric.ACTIVE, true),
            Triple("_active", Metric.ACTIVE, false),
            Triple("_afk_formatted", Metric.AFK, true),
            Triple("_afk", Metric.AFK, false),
            Triple("_total_formatted", Metric.TOTAL, true),
            Triple("_total", Metric.TOTAL, false),
            Triple("_connected_formatted", Metric.CONNECTED, true),
            Triple("_connected", Metric.CONNECTED, false),
        )

        /** Parses `<server>_<metric>` from the tail after `server_`; returns null when there is no known metric suffix or no server name. */
        internal fun parseNamedServer(rest: String): Triple<String, Metric, Boolean>? {
            for ([suffix, metric, formatted] in SUFFIXES) {
                if (rest.endsWith(suffix)) {
                    val server = rest.removeSuffix(suffix)
                    if (server.isNotEmpty()) return Triple(server, metric, formatted)
                }
            }
            return null
        }
    }
}
