package mc.xalitoria.playtime.paper.api

import com.xalitoria.util.time.Period
import kotlinx.coroutines.future.future
import mc.xalitoria.playtime.paper.PlaytimeRuntime
import mc.xalitoria.playtime.paper.tracking.PlaytimeTracker
import net.xalitoria.playtime.PlaytimeEntry
import net.xalitoria.playtime.PlaytimeListener
import net.xalitoria.playtime.PlaytimePeriod
import net.xalitoria.playtime.PlaytimeScope
import net.xalitoria.playtime.PlaytimeStats
import net.xalitoria.playtime.ServerPlaytime
import net.xalitoria.playtime.XaliPlaytimeApi
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.concurrent.CompletableFuture

/** What other plugins reach through the services manager. */
class PlaytimeApiImpl(private val runtime: PlaytimeRuntime) : XaliPlaytimeApi {
    private val service get() = runtime.service

    override fun isProxyMode(): Boolean = service.isProxyMode

    override fun serverName(): String = service.serverName

    override fun cachedActive(player: UUID): Long = cachedActive(player, PlaytimeScope.NETWORK)

    override fun cachedActive(player: UUID, scope: PlaytimeScope): Long {
        val session = service.tracker.session(player) ?: return -1
        val now = PlaytimeTracker.now()
        return if (scope == PlaytimeScope.SERVER) session.serverEstimate(now) else session.estimate(now)
    }

    override fun cachedServerActive(player: UUID): Long = cachedActive(player, PlaytimeScope.SERVER)

    override fun cachedConnected(player: UUID): Long = cachedConnected(player, PlaytimeScope.NETWORK)

    override fun cachedConnected(player: UUID, scope: PlaytimeScope): Long {
        val session = service.tracker.session(player) ?: return -1
        val now = PlaytimeTracker.now()
        return if (scope == PlaytimeScope.SERVER) session.serverConnected(now) else session.connected(now)
    }

    override fun cachedServerConnected(player: UUID): Long = cachedConnected(player, PlaytimeScope.SERVER)

    override fun cachedAfk(player: UUID): Long = cachedAfk(player, PlaytimeScope.NETWORK)

    override fun cachedAfk(player: UUID, scope: PlaytimeScope): Long {
        val session = service.tracker.session(player) ?: return -1
        val now = PlaytimeTracker.now()
        return if (scope == PlaytimeScope.SERVER) session.serverAfk(now) else session.afk(now)
    }

    override fun cachedServerAfk(player: UUID): Long = cachedAfk(player, PlaytimeScope.SERVER)

    override fun cachedTotal(player: UUID): Long = cachedTotal(player, PlaytimeScope.NETWORK)

    override fun cachedTotal(player: UUID, scope: PlaytimeScope): Long {
        val session = service.tracker.session(player) ?: return -1
        val now = PlaytimeTracker.now()
        return if (scope == PlaytimeScope.SERVER) session.serverPlayed(now) else session.played(now)
    }

    override fun cachedServerTotal(player: UUID): Long = cachedTotal(player, PlaytimeScope.SERVER)

    override fun pendingActive(player: UUID): Long = service.tracker.session(player)?.pending(PlaytimeTracker.now()) ?: 0

    override fun isAfk(player: UUID): Boolean = service.tracker.session(player)?.isAfk(PlaytimeTracker.now()) ?: false

    override fun stats(player: UUID): CompletableFuture<PlaytimeStats?> = stats(player, PlaytimeScope.NETWORK)

    override fun stats(player: UUID, scope: PlaytimeScope): CompletableFuture<PlaytimeStats?> = runtime.scope.future {
        if (scope == PlaytimeScope.SERVER) service.serverStats(player) else service.stats(player)
    }

    override fun serverStats(player: UUID): CompletableFuture<PlaytimeStats?> = stats(player, PlaytimeScope.SERVER)

    override fun serverStats(player: UUID, server: String): CompletableFuture<PlaytimeStats?> = runtime.scope.future {
        service.serverStats(player, server)
    }

    override fun playerServers(player: UUID): CompletableFuture<List<ServerPlaytime>> = runtime.scope.future {
        service.playerServers(player)
    }

    override fun top(period: PlaytimePeriod, limit: Int): List<PlaytimeEntry> = top(period, limit, PlaytimeScope.NETWORK)

    override fun top(period: PlaytimePeriod, limit: Int, scope: PlaytimeScope): List<PlaytimeEntry> =
        service.leaderboard(Period.valueOf(period.name), scope).take(limit.coerceAtLeast(0))

    override fun position(player: UUID, period: PlaytimePeriod): Int = position(player, period, PlaytimeScope.NETWORK)

    override fun position(player: UUID, period: PlaytimePeriod, scope: PlaytimeScope): Int =
        service.positionOf(player, Period.valueOf(period.name), scope)

    override fun addListener(plugin: Plugin, listener: PlaytimeListener) = service.addListener(plugin, listener)

    override fun removeListeners(plugin: Plugin) = service.removeListeners(plugin)
}
