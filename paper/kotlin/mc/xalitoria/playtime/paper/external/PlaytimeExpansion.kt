package mc.xalitoria.playtime.paper.external

import mc.xalitoria.playtime.paper.XaliPlaytime
import mc.xalitoria.playtime.paper.tracking.PlaytimeTracker
import me.clip.placeholderapi.expansion.PlaceholderExpansion
import org.bukkit.OfflinePlayer

/**
 * `%xplaytime_...%`. Delegates all parsing and resolution to [PlaytimePlaceholders], reading only from in-memory sessions,
 * cached leaderboards, and the non-blocking offline cache so it is always safe on Folia region threads.
 */
class PlaytimeExpansion(private val plugin: XaliPlaytime) : PlaceholderExpansion() {
    private val resolver = PlaytimePlaceholders(
        serverName = { plugin.service.serverName },
        serverDisplayName = { plugin.service.serverDisplayName },
        sessionOf = { plugin.service.tracker.session(it) },
        offlineOf = { plugin.service.offline.get(it) },
        leaderboardOf = { period, scope -> plugin.service.leaderboard(period, scope) },
        positionOf = { uuid, period, scope -> plugin.service.positionOf(uuid, period, scope) },
        words = { plugin.service.words(it) },
        clock = { PlaytimeTracker.now() },
    )

    override fun getIdentifier() = "xplaytime"
    override fun getAuthor() = "Xalitoria"
    override fun getVersion() = plugin.pluginMeta.version
    override fun persist() = true

    override fun onRequest(player: OfflinePlayer?, params: String): String? = resolver.resolve(player?.uniqueId, params)
}
