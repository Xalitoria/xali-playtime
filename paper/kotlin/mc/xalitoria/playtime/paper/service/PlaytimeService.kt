package mc.xalitoria.playtime.paper.service

import com.xalitoria.playtime.storage.AdminRepository
import com.xalitoria.playtime.storage.PlaytimeStorage
import com.xalitoria.util.cache.OfflineCache
import com.xalitoria.util.message.fail
import com.xalitoria.util.time.Period
import com.xalitoria.util.time.PeriodClock
import com.xalitoria.util.time.Snapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import mc.xalitoria.playtime.paper.XaliPlaytime
import mc.xalitoria.playtime.paper.XaliPlaytime.Companion.debug
import mc.xalitoria.playtime.paper.data.db.repository.PlaytimeRepository
import mc.xalitoria.playtime.paper.data.model.Profile
import mc.xalitoria.playtime.paper.data.model.Ranked
import mc.xalitoria.playtime.paper.data.model.ScopedStats
import mc.xalitoria.playtime.paper.data.model.ServerBreakdown
import mc.xalitoria.playtime.paper.data.model.Stats
import mc.xalitoria.playtime.paper.tracking.PlaytimeTracker
import mc.xalitoria.playtime.paper.tracking.Rules
import mc.xalitoria.playtime.paper.tracking.Session
import net.xalitoria.playtime.PlaytimeListener
import net.xalitoria.playtime.PlaytimeScope
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

/**
 * What play time goes through: a player joins ([arrive]), the [PlaytimeTracker] counts their active time, [save] writes it
 * down and tells the listeners of other plugins, and they leave ([leave]). The leaderboards are kept in memory and brought
 * up to date now and then, so that a placeholder never waits for the database.
 */
class PlaytimeService(private val plugin: XaliPlaytime) {
    val tracker = PlaytimeTracker(plugin, Rules.of(plugin.config.data.counting))

    private val networkBoards = AtomicReference<Map<Period, Snapshot<Ranked>>>(emptyMap())
    private val serverBoards = AtomicReference<Map<Period, Snapshot<Ranked>>>(emptyMap())

    /** Whether proxy mode is enabled (local server tracking + whole-network retrieval). */
    val isProxyMode: Boolean get() = config.proxy.enabled

    /** The configured name of this server (`server-name`). */
    val serverName: String get() = PlaytimeStorage.server

    /** The server's clock, which says what today, this week and the rest are; made again by [configure]. */
    @Volatile
    var clock: PeriodClock = config.leaderboard.clock()
        private set
    private val listeners = CopyOnWriteArrayList<Pair<Plugin, PlaytimeListener>>()

    /** What the database holds of players (both network and local server), kept for the placeholders; see [OfflineCache]. */
    val offline = OfflineCache<UUID, _>(plugin.scope, { OFFLINE_MAX_AGE_MILLIS }, { player, e -> plugin.logger.warning("Could not read the play time of $player: ${e.message}") }) {
        PlaytimeRepository.scopedStats(it, clock, serverName, splitLocal = isProxyMode)
    }

    /** Set while the database is being replaced: saves wait, or are skipped when the next one will do. */
    @Volatile
    private var paused = false

    private val config get() = plugin.config.data
    private val msg get() = plugin.messageConfig.data

    /** Brings the rules up to date after the configuration changed. Players being watched keep the rules they started with. */
    fun configure() {
        tracker.rules = Rules.of(config.counting)
        clock = config.leaderboard.clock()
    }

    /** Re-reads network and local-server totals for every online session, for when `proxy.enabled` or the database changed on reload. */
    suspend fun resyncSessions() {
        for (session in tracker.tracked) {
            val scoped = PlaytimeRepository.scopedStats(session.player, clock, serverName, splitLocal = isProxyMode) ?: continue
            val net = scoped.network
            val local = scoped.server
            session.synced(net.activeMillis, net.afkMillis, net.connectedMillis, local.activeMillis, local.afkMillis, local.connectedMillis)
        }
    }

    fun start() {
        configure()
        // Both loops read their interval anew each time, so a reload changes them without restarting anything.
        plugin.scope.launch {
            while (isActive) {
                delay(config.counting.saveInterval())
                tracker.tracked.forEach { session -> plugin.scope.launch { save(session) } }
            }
        }
        plugin.scope.launch {
            while (isActive) {
                refreshBoards()
                offline.sweep()
                // Not past midnight, when today's and this week's boards have to start over.
                val now = System.currentTimeMillis()
                delay(minOf(config.leaderboard.refresh().inWholeMilliseconds, clock.nextBoundary(now) - now + BOUNDARY_GRACE_MILLIS))
            }
        }
    }

    // --- Playing ---------------------------------------------------------------------------------------------

    /** A player comes in: their row, their network and local totals so far, and from now on their time is counted. */
    suspend fun arrive(player: Player, history: History = History.NONE) {
        var totals = PlaytimeRepository.joined(player.uniqueId, player.name)
        if (history.millis > 0 && config.importing.enable) {
            // Put when they first played, so it counts in the time of all and in the years they played in.
            PlaytimeRepository.importHistory(player.uniqueId, history.millis, history.firstPlayed.coerceAtLeast(0))?.let {
                totals = it
                plugin.logger.info("Brought in ${words(history.millis / 1000)} that ${player.name} played on this server before XaliPlaytime")
            }
        }
        val net = totals.network
        val local = if (isProxyMode) totals.server else totals.network
        if (tracker.start(player, net.active, net.connected, net.afk, local.active, local.connected, local.afk) != null) {
            debug("{0} is counted from {1} ms network active ({2} ms on {3})", player.name, net.active, local.active, serverName)
        }
    }

    /** What a player had played on this server before the plugin: [millis] since [firstPlayed] (milliseconds since the epoch, 0 if unknown). */
    data class History(val millis: Long, val firstPlayed: Long) {
        companion object {
            val NONE = History(0, 0)
        }
    }

    /** The player leaves: their time is judged one last time and saved. Runs on the player's thread. */
    fun leave(player: Player) {
        val session = tracker.stop(player.uniqueId, player) ?: return
        plugin.scope.launch {
            save(session, final = true)
            // What was read of them while they were away is older than what they have now.
            offline.invalidate(session.player)
        }
    }

    /**
     * Writes down the time [session] has earned and tells the listeners. One save at a time per player. A second one asked for
     * meanwhile is skipped, as the next one carries what it would have; but a [final] one (the player left, the server
     * stops) has no next one, so it waits its turn.
     */
    suspend fun save(session: Session, final: Boolean = false) {
        while (paused) {
            if (!final) return
            delay(FINAL_SAVE_WAIT_MILLIS)
        }
        if (final) {
            while (!session.saving.compareAndSet(false, true)) delay(FINAL_SAVE_WAIT_MILLIS)
        } else if (!session.saving.compareAndSet(false, true)) return
        try {
            val now = PlaytimeTracker.now()
            val active = session.take()
            val afk = session.takeAfk()
            val connected = session.takeConnected(now)
            if (active == 0L && afk == 0L && connected == 0L) return
            val totals = try {
                PlaytimeRepository.add(session.player, active, connected, System.currentTimeMillis(), afk = afk)
            } catch (e: Exception) {
                session.giveBack(active)
                session.giveBackAfk(afk)
                session.giveBackConnected(connected)
                plugin.logger.fail("Failed to save the play time of ${session.player}", e)
                return
            }
            val net = totals.network
            val local = if (isProxyMode) totals.server else totals.network
            session.synced(net.active, net.afk, net.connected, local.active, local.afk, local.connected)
            if (active > 0) notify(session.player, active)
        } finally {
            session.saving.set(false)
        }
    }

    /** Saves every player being watched, for [XaliPlaytime.onDisable] and `/xaliplaytime admin save`. Returns how many there were. */
    suspend fun saveAll(): Int {
        val sessions = tracker.tracked.toList()
        sessions.forEach { save(it, final = true) }
        return sessions.size
    }

    /**
     * Saves everyone now, then runs [block] while no save starts and none is under way; for what replaces the database. Saves
     * that are asked for meanwhile wait ([save] with `final`) or are left to the next one.
     */
    suspend fun <T> whileSaved(block: suspend () -> T): T {
        saveAll()
        paused = true
        try {
            withTimeoutOrNull(PAUSE_WAIT_MILLIS) { while (tracker.tracked.any { it.saving.get() }) delay(FINAL_SAVE_WAIT_MILLIS) }
            return block()
        } finally {
            paused = false
        }
    }

    // --- Changes by an admin ---------------------------------------------------------------------------------

    /** What an admin command changed: the amount, and what the player has afterwards (network and this server). */
    data class Changed(
        val applied: Long,
        val activeMillis: Long,
        val afkMillis: Long = 0,
        val connectedMillis: Long = 0,
        val serverActiveMillis: Long = activeMillis,
        val serverAfkMillis: Long = afkMillis,
        val serverConnectedMillis: Long = connectedMillis,
    )

    /** Adds [delta] milliseconds (or takes them away, when negative) from the player's time on this server. */
    suspend fun give(profile: Profile, delta: Long): Changed = settled(profile.uuid) {
        PlaytimeRepository.adjust(profile.uuid, delta, System.currentTimeMillis()).let {
            Changed(it.applied, it.totals.active, it.totals.afk, it.totals.connected, it.serverTotals.active, it.serverTotals.afk, it.serverTotals.connected)
        }
    }

    /** Sets the player's time on this server to [target] milliseconds. */
    suspend fun set(profile: Profile, target: Long): Changed = settled(profile.uuid) {
        PlaytimeRepository.setServerActive(profile.uuid, target, System.currentTimeMillis()).let {
            Changed(it.applied, it.totals.active, it.totals.afk, it.totals.connected, it.serverTotals.active, it.serverTotals.afk, it.serverTotals.connected)
        }
    }

    /** Takes all the time the player has on this server, active and AFK. Their time on the other servers of the network stays. */
    suspend fun reset(profile: Profile): Changed = settled(profile.uuid, discard = true) {
        withContext(Dispatchers.IO) { AdminRepository.resetPlayer(profile.uuid, PlaytimeStorage.server, System.currentTimeMillis()) }
        val totals = PlaytimeRepository.stats(profile.uuid, clock)
        Changed(0, totals?.activeMillis ?: 0, totals?.afkMillis ?: 0, totals?.connectedMillis ?: 0, 0, 0, 0)
    }

    /**
     * Takes all the time of every player on this server, and returns how many players had any. Online players are saved first and
     * what they have unjudged or pending is dropped, so that they start again from nothing like the rest.
     */
    suspend fun purgeServer(): Int = whileSaved {
        val tracked = tracker.tracked.toList()
        val now = PlaytimeTracker.now()
        for (session in tracked) session.discardPending(now)
        val count = withContext(Dispatchers.IO) { AdminRepository.purgeServer(PlaytimeStorage.server, System.currentTimeMillis()) }
        for (session in tracked) {
            val totals = PlaytimeRepository.stats(session.player, clock)
            val active = totals?.activeMillis ?: 0
            val afk = totals?.afkMillis ?: 0
            val connected = totals?.connectedMillis ?: 0
            // In proxy mode this server's own time is gone; standalone, both scopes are what remains under other server names.
            if (isProxyMode) session.synced(active, afk, connected, 0, 0, 0)
            else session.synced(active, afk, connected, active, afk, connected)
        }
        offline.invalidateAll()
        refreshBoards()
        count
    }

    /** Deletes the player from the database. Returns whether they were in it; a player who is online starts again from nothing. */
    suspend fun purge(profile: Profile): Boolean {
        val session = tracker.session(profile.uuid)
        // What was earned or unjudged is theirs no longer.
        session?.discardPending(PlaytimeTracker.now())
        val found = PlaytimeRepository.purge(profile.uuid)
        if (session != null) {
            PlaytimeRepository.joined(profile.uuid, profile.name)
            session.synced(0, 0, 0, 0, 0, 0)
        }
        offline.invalidate(profile.uuid)
        if (found) refreshBoards()
        return found
    }

    /** How many players have not been seen for [days] days, and with [delete] they are deleted. Players online are never. */
    suspend fun purgeInactive(days: Int, delete: Boolean): Int {
        val before = System.currentTimeMillis() - days * PlaytimeRepository.MILLIS_PER_DAY
        val count = PlaytimeRepository.purgeInactive(before, delete, plugin.server.onlinePlayers.map { it.uniqueId }.toSet())
        if (delete && count > 0) refreshBoards()
        return count
    }

    /** Runs [change] with what an online player has earned saved first, and brings their session and boards in line with what it left. */
    private suspend fun settled(uuid: UUID, discard: Boolean = false, change: suspend () -> Changed): Changed {
        val session = tracker.session(uuid)
        if (session != null) {
            save(session, final = true)
            if (discard) session.discardPending(PlaytimeTracker.now())
        }
        val changed = change()
        val localActive = if (isProxyMode) changed.serverActiveMillis else changed.activeMillis
        val localAfk = if (isProxyMode) changed.serverAfkMillis else changed.afkMillis
        val localConnected = if (isProxyMode) changed.serverConnectedMillis else changed.connectedMillis
        session?.synced(changed.activeMillis, changed.afkMillis, changed.connectedMillis, localActive, localAfk, localConnected)
        offline.invalidate(uuid)
        refreshBoards()
        return changed
    }

    // --- What others ask -------------------------------------------------------------------------------------

    fun addListener(owner: Plugin, listener: PlaytimeListener) {
        listeners += owner to listener
    }

    fun removeListeners(owner: Plugin) {
        listeners.removeIf { it.first == owner }
    }

    private fun notify(player: UUID, active: Long) {
        for ([owner, listener] in listeners) {
            if (!owner.isEnabled) continue
            try {
                listener.credited(player, active)
            } catch (e: Throwable) {
                plugin.logger.fail("${owner.name} failed to take the play time of $player", e)
            }
        }
    }

    /** Whole-network stats of [uuid], with what an online player has earned since it was written; null for a player not seen. */
    suspend fun stats(uuid: UUID): Stats? {
        val stats = PlaytimeRepository.stats(uuid, clock) ?: return null
        val session = tracker.session(uuid) ?: return stats
        val now = PlaytimeTracker.now()
        return stats.plus(session.pending(now), session.pendingAfk(now), session.unsavedConnected(now))
    }

    /** Stats of [uuid] strictly on [server] (default: this server), with live unsaved time if [server] is this server and they are online here. */
    suspend fun serverStats(uuid: UUID, server: String = serverName): Stats? {
        val stats = PlaytimeRepository.stats(uuid, clock, server = server) ?: return null
        if (server != serverName) return stats
        val session = tracker.session(uuid) ?: return stats
        val now = PlaytimeTracker.now()
        return stats.plus(session.pending(now), session.pendingAfk(now), session.unsavedConnected(now))
    }

    /** Both whole-network and local-server stats of [uuid] plus per-server breakdown, including live unsaved time on this server. */
    suspend fun scopedStats(uuid: UUID): ScopedStats? {
        val scoped = PlaytimeRepository.scopedStats(uuid, clock, serverName, splitLocal = isProxyMode) ?: return null
        val session = tracker.session(uuid) ?: return scoped
        val now = PlaytimeTracker.now()
        return scoped.plus(session.pending(now), session.pendingAfk(now), session.unsavedConnected(now), serverName)
    }

    /** Every server on the network where [uuid] has play time, including live unsaved time on this server. */
    suspend fun playerServers(uuid: UUID): List<ServerBreakdown> = scopedStats(uuid)?.servers.orEmpty()

    // --- The leaderboards ------------------------------------------------------------------------------------

    /**
     * The places of [period] for [scope] (network or this server) as of the last refresh; empty for a calendar period that has
     * ended since (yesterday's top is not today's) until the board is read again, which happens at midnight.
     */
    fun leaderboard(period: Period, scope: PlaytimeScope = PlaytimeScope.NETWORK): List<Ranked> {
        val map = if (scope == PlaytimeScope.SERVER) serverBoards.get() else networkBoards.get()
        return map[period]?.at().orEmpty()
    }

    fun positionOf(uuid: UUID, period: Period, scope: PlaytimeScope = PlaytimeScope.NETWORK): Int =
        leaderboard(period, scope).firstOrNull { it.player == uuid }?.position ?: 0

    suspend fun refreshBoards() {
        try {
            val clock = clock
            val now = System.currentTimeMillis()
            val network = Period.entries.associateWith { Snapshot(clock.window(it, now), PlaytimeRepository.top(it, config.leaderboard.size, clock, now)) }
            networkBoards.set(network)
            if (isProxyMode) {
                val local = Period.entries.associateWith {
                    Snapshot(clock.window(it, now), PlaytimeRepository.top(it, config.leaderboard.size, clock, now, server = serverName))
                }
                serverBoards.set(local)
            } else {
                serverBoards.set(network)
            }
        } catch (e: Exception) {
            plugin.logger.fail("Failed to refresh the leaderboards", e)
        }
    }

    /** [seconds] in the words of the language. */
    fun words(seconds: Long): String = msg.words.duration(seconds)

    private companion object {
        const val BOUNDARY_GRACE_MILLIS = 1_000L
        const val FINAL_SAVE_WAIT_MILLIS = 10L
        const val PAUSE_WAIT_MILLIS = 5_000L
        const val OFFLINE_MAX_AGE_MILLIS = 30_000L
    }
}
