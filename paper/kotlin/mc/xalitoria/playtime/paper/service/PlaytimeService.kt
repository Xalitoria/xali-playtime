package mc.xalitoria.playtime.paper.service

import com.xalitoria.playtime.redis.RedisPlaytimeEvent
import com.xalitoria.playtime.storage.AdminRepository
import com.xalitoria.playtime.storage.NetworkRepository
import com.xalitoria.playtime.storage.PlaytimeStorage
import com.xalitoria.util.cache.OfflineCache
import com.xalitoria.util.message.fail
import com.xalitoria.util.serial.toUuidOrNull
import com.xalitoria.util.strings.SafeFiller
import com.xalitoria.util.strings.localeOf
import com.xalitoria.util.time.Period
import com.xalitoria.util.time.PeriodClock
import com.xalitoria.util.time.Snapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import mc.xalitoria.playtime.paper.PlaytimeRuntime
import mc.xalitoria.playtime.paper.data.constants.Permissions
import mc.xalitoria.playtime.paper.data.db.repository.PlaytimeRepository
import mc.xalitoria.playtime.paper.data.db.repository.PlaytimeRepository.BatchDelta
import mc.xalitoria.playtime.paper.data.db.repository.PlaytimeRepository.OfflineImportResult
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
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.writeText
import kotlin.math.abs

/** Reactive domain events emitted by [PlaytimeService.events]. */
sealed interface PlaytimeEvent {
    /** Active time was flushed to storage for [player]. */
    data class Credited(val player: UUID, val activeMillis: Long, val totalActiveMillis: Long) : PlaytimeEvent

    /** [player] transitioned into or out of AFK state. */
    data class AfkChanged(val player: UUID, val name: String, val afk: Boolean) : PlaytimeEvent

    /** An administrator added, removed, or set playtime for [player]. */
    data class AdminAdjusted(val player: UUID, val name: String, val appliedMillis: Long, val totalActiveMillis: Long, val kind: String) : PlaytimeEvent

    /** Playtime for [player] on [server] was reset to zero. */
    data class PlayerReset(val player: UUID, val name: String, val server: String) : PlaytimeEvent

    /** All records for [server] were purged ([count] rows affected). */
    data class ServerPurged(val server: String, val count: Int) : PlaytimeEvent

    /** All records for [player] were permanently purged. */
    data class PlayerPurged(val player: UUID, val name: String) : PlaytimeEvent

    /** Players inactive for at least [days] days were purged ([count] players). */
    data class InactivePurged(val days: Int, val count: Int) : PlaytimeEvent

    /** Offline player playtime was bulk-imported into [server]. */
    data class ServerImported(val server: String, val count: Int, val totalMillis: Long) : PlaytimeEvent

    /** Network and per-server leaderboard snapshots were refreshed. */
    data object BoardsRefreshed : PlaytimeEvent
}

/**
 * What play time goes through: a player joins ([arrive]), the [PlaytimeTracker] counts their active time, [save] writes it
 * down and tells the listeners of other plugins, and they leave ([leave]). Leaderboards are exposed as [StateFlow]s and
 * domain changes as a [SharedFlow] of [PlaytimeEvent]s, with bounded save concurrency, cross-server Redis invalidation,
 * server display names, JSON export, and offline EssentialsX bulk import.
 */
class PlaytimeService(private val runtime: PlaytimeRuntime) {
    val tracker = PlaytimeTracker(
        plugin = runtime.plugin,
        rules = Rules.of(runtime.config.data.counting),
        isVanished = { runtime.vanish.isVanished(it) },
        onAfkChange = { uuid, afk -> onAfkTransition(uuid, afk) },
        isExempt = { it.hasPermission(Permissions.LEADERBOARD_EXEMPT) },
        onExemptChange = { uuid, exempt ->
            runtime.scope.launch {
                try {
                    if (PlaytimeRepository.setExempt(uuid, exempt, serverName)) requestBoardRefresh()
                } catch (e: Exception) {
                    runtime.log.fail("Failed to record whether $uuid is left off the leaderboards", e)
                }
            }
        },
    )

    private val _networkBoards = MutableStateFlow<Map<Period, Snapshot<Ranked>>>(emptyMap())
    val networkLeaderboards: StateFlow<Map<Period, Snapshot<Ranked>>> = _networkBoards.asStateFlow()

    private val _serverBoards = MutableStateFlow<Map<Period, Snapshot<Ranked>>>(emptyMap())
    val serverLeaderboards: StateFlow<Map<Period, Snapshot<Ranked>>> = _serverBoards.asStateFlow()

    @Volatile
    private var networkPositions: Map<Period, Map<UUID, Int>> = emptyMap()

    @Volatile
    private var serverPositions: Map<Period, Map<UUID, Int>> = emptyMap()

    private val _events = MutableSharedFlow<PlaytimeEvent>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<PlaytimeEvent> = _events.asSharedFlow()

    private val boardRefreshRequests = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    private val saveSemaphore = Semaphore(MAX_CONCURRENT_SAVES)

    private val boardsLock = Mutex()

    /** What [mc.xalitoria.playtime.paper.external.OfflinePermissions] said of a player, and when: refreshes in quick succession ask once. */
    private val offlineExempt = ConcurrentHashMap<UUID, Pair<Boolean, Long>>()

    /** Cached server display names read from the shared database (`lowercase(server) -> displayName`). */
    private val dbDisplayNames = ConcurrentHashMap<String, String>()

    /** Pre-normalized `lowercase(server) -> displayName` from local `config.yml` overrides, rebuilt on [configure]. */
    @Volatile
    private var configDisplayNames: Map<String, String> = emptyMap()

    /** Whether proxy mode is enabled (local server tracking + whole-network retrieval). */
    val isProxyMode: Boolean get() = config.proxy.enabled

    /** The configured storage key of this server (`server-name`). */
    val serverName: String get() = PlaytimeStorage.server

    /** The human-readable display name of this server (falling back to [serverName]). */
    val serverDisplayName: String get() = displayNameOf(serverName)

    /** The server's clock, which says what today, this week and the rest are; rebuilt by [configure]. */
    @Volatile
    var clock: PeriodClock = config.leaderboard.clock()
        private set

    @Volatile
    private var locale: Locale = localeOf(config.language)

    @Volatile
    private var cachedFiller: SafeFiller = SafeFiller(locale, msg.words)

    private val listeners = CopyOnWriteArrayList<Pair<Plugin, PlaytimeListener>>()

    /** What the database holds of players (both network and local server), kept for placeholders & menus; see [OfflineCache]. */
    val offline = OfflineCache<UUID, _>(
        runtime.scope,
        { OFFLINE_MAX_AGE_MILLIS },
        { player, e -> runtime.log.warning("Could not read the play time of $player: ${e.message}") },
    ) {
        PlaytimeRepository.scopedStats(it, clock, serverName, splitLocal = isProxyMode)
    }

    /** Set while the database is being replaced: saves wait, or are skipped when the next one will do. */
    @Volatile
    private var paused = false

    private val config get() = runtime.config.data
    private val msg get() = runtime.messageConfig.data

    /** Returns the [SafeFiller] matching the active language and [MessageConfig.words]. */
    fun filler(): SafeFiller = cachedFiller

    /** Resolves the display name for any raw [server] key using local overrides, this server's setting, shared DB names, or [server]. */
    fun displayNameOf(server: String): String {
        val lower = server.lowercase(Locale.ROOT)
        configDisplayNames[lower]?.let { return it }
        if (server.equals(serverName, ignoreCase = true) && config.serverDisplayName.isNotBlank()) return config.serverDisplayName
        dbDisplayNames[lower]?.takeIf { it.isNotBlank() }?.let { return it }
        return server
    }

    /** Persists this server's configured `server-display-name` into the shared database and refreshes the local display-name cache. */
    suspend fun syncServerDisplayNames() {
        withContext(Dispatchers.IO) {
            val own = config.serverDisplayName.trim()
            if (own.isNotEmpty()) {
                runCatching { NetworkRepository.upsertServerDisplayName(serverName, own) }
                    .onFailure { runtime.log.warning("Failed to publish server display name for $serverName: ${it.message}") }
            }
            dbDisplayNames.clear()
            for ((key, value) in NetworkRepository.serverDisplayNames()) if (value.isNotBlank()) dbDisplayNames[key.lowercase(Locale.ROOT)] = value
        }
    }

    /** Brings rules, clock, and localized message filler up to date after configuration or language changes. */
    fun configure() {
        tracker.rules = Rules.of(config.counting)
        clock = config.leaderboard.clock()
        configDisplayNames = config.serverDisplayNames.entries
            .filter { it.value.isNotBlank() }
            .associate { it.key.lowercase(Locale.ROOT) to it.value }
        rebuildMessages()
    }

    /** Rebuilds the cached locale & [SafeFiller] (called on config reload or remote Redis locale sync). */
    fun rebuildMessages() {
        locale = localeOf(config.language)
        cachedFiller = SafeFiller(locale, msg.words)
    }

    /** Re-reads network and local-server totals for every online session, serialized against concurrent saves. */
    suspend fun resyncSessions() {
        offlineExempt.clear()
        // The database may be another one now: set exempt only if the player exists in it.
        for (session in tracker.tracked.toList()) if (resyncSession(session)) PlaytimeRepository.setExempt(session.player, session.exempt, serverName)
    }

    /**
     * Serializes a session DB reload (and optional pre-cutoff discard) with [save] via [Session.saving] so a remote
     * Redis resync can never overwrite a newer local save's baseline or cursor. Returns true if the player exists in the database.
     */
    private suspend fun resyncSession(session: Session, discardBeforeWallMillis: Long? = null, clearedIfMissing: Boolean = false): Boolean {
        while (!session.saving.compareAndSet(false, true)) delay(FINAL_SAVE_WAIT_MILLIS)
        try {
            if (discardBeforeWallMillis != null) {
                val monoNow = PlaytimeTracker.now()
                val cutoff = if (discardBeforeWallMillis > 0L) {
                    val elapsed = (System.currentTimeMillis() - discardBeforeWallMillis).coerceAtLeast(0L)
                    monoNow - elapsed
                } else monoNow
                session.discardPendingUpTo(cutoff, monoNow)
            }
            val scoped = PlaytimeRepository.scopedStats(session.player, clock, serverName, splitLocal = isProxyMode)
            if (scoped != null) {
                val net = scoped.network
                val local = scoped.server
                session.synced(net.activeMillis, net.afkMillis, net.connectedMillis, local.activeMillis, local.afkMillis, local.connectedMillis)
                return true
            }
            if (clearedIfMissing) session.synced(0, 0, 0, 0, 0, 0)
            return false
        } finally {
            session.saving.set(false)
        }
    }

    private suspend fun publishRedis(kind: String, playerUuid: UUID? = null, server: String = "") {
        val sync = runtime.redis ?: return
        withContext(Dispatchers.IO) { sync.publish(kind, playerUuid = playerUuid, server = server) }
    }

    @OptIn(FlowPreview::class)
    fun start() {
        configure()
        // Periodic batched save: groups pending session deltas into DB transactions of up to SAVE_BATCH_SIZE players.
        runtime.scope.launch {
            while (isActive) {
                delay(config.counting.saveInterval())
                savePeriodicBatch(tracker.tracked.toList())
            }
        }
        // Periodic leaderboard, display-name, and offline cache refresh aligned to calendar boundaries.
        runtime.scope.launch {
            syncServerDisplayNames()
            while (isActive) {
                refreshBoards()
                offline.sweep()
                val trusted = config.leaderboard.refresh().inWholeMilliseconds / 2
                val monoNow = PlaytimeTracker.now()
                offlineExempt.entries.removeIf { monoNow - it.value.second >= trusted }
                val now = System.currentTimeMillis()
                delay(minOf(config.leaderboard.refresh().inWholeMilliseconds, clock.nextBoundary(now) - now + BOUNDARY_GRACE_MILLIS))
            }
        }
        // Debounced board refresh collector for rapid remote Redis mutations.
        runtime.scope.launch {
            boardRefreshRequests.debounce(BOARD_REFRESH_DEBOUNCE_MILLIS).collect { refreshBoards() }
        }
    }

    private suspend fun savePeriodicBatch(sessions: List<Session>) {
        if (paused || sessions.isEmpty()) return
        class Claimed(val session: Session, val active: Long, val afk: Long, val connected: Long)
        for (chunk in sessions.chunked(SAVE_BATCH_SIZE)) {
            if (paused) return
            val claimed = ArrayList<Claimed>(chunk.size)
            val now = PlaytimeTracker.now()
            for (session in chunk) {
                if (!session.saving.compareAndSet(false, true)) continue
                val active = session.take()
                val afk = session.takeAfk()
                val connected = session.takeConnected(now)
                if (active == 0L && afk == 0L && connected == 0L) {
                    session.saving.set(false)
                } else {
                    claimed.add(Claimed(session, active, afk, connected))
                }
            }
            if (claimed.isEmpty()) continue
            val totalsByPlayer = try {
                PlaytimeRepository.addBatch(
                    claimed.map { BatchDelta(it.session.player, it.active, it.afk, it.connected) },
                    System.currentTimeMillis(),
                )
            } catch (e: CancellationException) {
                for (c in claimed) {
                    c.session.giveBack(c.active)
                    c.session.giveBackAfk(c.afk)
                    c.session.giveBackConnected(c.connected)
                    c.session.saving.set(false)
                }
                throw e
            } catch (e: Exception) {
                for (c in claimed) {
                    c.session.giveBack(c.active)
                    c.session.giveBackAfk(c.afk)
                    c.session.giveBackConnected(c.connected)
                    c.session.saving.set(false)
                }
                runtime.log.fail("Failed to save a batch of ${claimed.size} play time sessions", e)
                continue
            }
            // DB batch already committed: never roll back via giveBack if a downstream listener/activator throws.
            val proxy = isProxyMode
            try {
                for (c in claimed) {
                    val net = totalsByPlayer[c.session.player] ?: continue
                    c.session.syncedLocalDelta(net.active, net.afk, net.connected, c.active, c.afk, c.connected, proxy)
                    offline.invalidate(c.session.player)
                    if (c.active > 0) {
                        try {
                            notify(c.session.player, c.active)
                            _events.tryEmit(PlaytimeEvent.Credited(c.session.player, c.active, net.active))
                            runtime.bukkitServer.getPlayer(c.session.player)?.let { player ->
                                runtime.menu?.fireCreditedActivator(player, c.active, net.active)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            runtime.log.fail("Post-save playtime notification failed for ${c.session.player}", e)
                        }
                    }
                }
            } finally {
                for (c in claimed) c.session.saving.set(false)
            }
        }
    }

    private fun onAfkTransition(uuid: UUID, afk: Boolean) {
        val player = runtime.bukkitServer.getPlayer(uuid)
        val name = player?.name ?: uuid.toString()
        _events.tryEmit(PlaytimeEvent.AfkChanged(uuid, name, afk))
        if (player != null) runtime.menu?.fireAfkActivator(player, afk)
        runtime.webhooks?.emit(
            event = if (afk) "player_afk" else "player_active",
            server = serverName,
            playerUuid = uuid.toString(),
            playerName = name,
            detail = if (afk) "Player became AFK" else "Player returned from AFK",
        )
    }

    // --- Playing ---------------------------------------------------------------------------------------------

    /** A player comes in: their row, their network and local totals so far, and from now on their time is counted. */
    suspend fun arrive(
        player: Player,
        history: History = History.NONE,
        vanished: Boolean = runtime.vanish.isVanished(player),
        exempt: Boolean = player.hasPermission(Permissions.LEADERBOARD_EXEMPT),
    ) {
        var totals = PlaytimeRepository.joined(player.uniqueId, player.name, includeServer = isProxyMode)
        // Written at once: without LuckPerms this is what is known of them after they leave.
        if (PlaytimeRepository.setExempt(player.uniqueId, exempt, serverName)) requestBoardRefresh()
        if (history.millis > 0 && config.importing.enable) {
            // Put when they first played, so it counts in the time of all and in the years they played in.
            PlaytimeRepository.importHistory(player.uniqueId, history.millis, history.firstPlayed.coerceAtLeast(0))?.let {
                totals = it
                runtime.log.info("Brought in ${words(history.millis / 1000)} that ${player.name} played on this server before XaliPlaytime")
            }
        }
        if (!player.isOnline) return
        val net = totals.network
        val local = if (isProxyMode) totals.server else totals.network
        if (tracker.start(player, net.active, net.connected, net.afk, local.active, local.connected, local.afk, vanished = vanished, exempt = exempt) != null) {
            runtime.debug("{0} is counted from {1} ms network active ({2} ms on {3})", player.name, net.active, local.active, serverName)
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
        runtime.scope.launch {
            save(session, final = true)
            offline.invalidate(session.player)
            publishRedis(RedisPlaytimeEvent.UPDATED, playerUuid = session.player, server = serverName)
        }
    }

    /** Per-batch outcome returned by [saveAllDetailed]. */
    data class SaveAllResult(val total: Int, val saved: Int, val failed: Int)

    /**
     * Writes down the time [session] has earned and tells the listeners. One save at a time per player. Returns `true`
     * when the save succeeded (or nothing was pending) and `false` when the database write failed and counters were
     * rolled back.
     */
    suspend fun save(session: Session, final: Boolean = false): Boolean {
        while (paused) {
            if (!final) return true
            delay(FINAL_SAVE_WAIT_MILLIS)
        }
        if (final) {
            while (!session.saving.compareAndSet(false, true)) delay(FINAL_SAVE_WAIT_MILLIS)
        } else if (!session.saving.compareAndSet(false, true)) return true
        return try {
            saveLocked(session)
        } finally {
            session.saving.set(false)
        }
    }

    /** Saves [session] assuming [Session.saving] is already held by the caller. */
    private suspend fun saveLocked(session: Session): Boolean {
        val now = PlaytimeTracker.now()
        val active = session.take()
        val afk = session.takeAfk()
        val connected = session.takeConnected(now)
        if (active == 0L && afk == 0L && connected == 0L) return true
        val totals = try {
            PlaytimeRepository.add(session.player, active, connected, System.currentTimeMillis(), afk = afk, includeServer = false)
        } catch (e: CancellationException) {
            session.giveBack(active)
            session.giveBackAfk(afk)
            session.giveBackConnected(connected)
            throw e
        } catch (e: Exception) {
            session.giveBack(active)
            session.giveBackAfk(afk)
            session.giveBackConnected(connected)
            runtime.log.fail("Failed to save the play time of ${session.player}", e)
            return false
        }
        val net = totals.network
        session.syncedLocalDelta(net.active, net.afk, net.connected, active, afk, connected, isProxyMode)
        offline.invalidate(session.player)
        if (active > 0) {
            notify(session.player, active)
            _events.tryEmit(PlaytimeEvent.Credited(session.player, active, net.active))
            runtime.bukkitServer.getPlayer(session.player)?.let { player ->
                runtime.menu?.fireCreditedActivator(player, active, net.active)
            }
        }
        return true
    }

    /** Saves every player being watched using bounded concurrency and reports successes vs failures. */
    suspend fun saveAllDetailed(): SaveAllResult {
        val sessions = tracker.tracked.toList()
        val results = coroutineScope {
            sessions.map { session ->
                async { saveSemaphore.withPermit { save(session, final = true) } }
            }.awaitAll()
        }
        val saved = results.count { it }
        return SaveAllResult(total = sessions.size, saved = saved, failed = sessions.size - saved)
    }

    /** Saves every player being watched using bounded concurrency. Returns how many succeeded. */
    suspend fun saveAll(): Int = saveAllDetailed().saved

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
    }.also { changed ->
        val kind = if (delta >= 0) "admin_added" else "admin_removed"
        _events.tryEmit(PlaytimeEvent.AdminAdjusted(profile.uuid, profile.name, changed.applied, changed.activeMillis, kind))
        publishRedis(RedisPlaytimeEvent.ADJUSTED, playerUuid = profile.uuid, server = serverName)
        runtime.webhooks?.emit(
            event = kind,
            server = serverName,
            playerUuid = profile.uuid.toString(),
            playerName = profile.name,
            amountMillis = abs(changed.applied),
            totalActiveMillis = changed.activeMillis,
        )
    }

    /** Sets the player's time on this server to [target] milliseconds. */
    suspend fun set(profile: Profile, target: Long): Changed = settled(profile.uuid) {
        PlaytimeRepository.setServerActive(profile.uuid, target, System.currentTimeMillis()).let {
            Changed(it.applied, it.totals.active, it.totals.afk, it.totals.connected, it.serverTotals.active, it.serverTotals.afk, it.serverTotals.connected)
        }
    }.also { changed ->
        _events.tryEmit(PlaytimeEvent.AdminAdjusted(profile.uuid, profile.name, changed.applied, changed.activeMillis, "admin_set"))
        publishRedis(RedisPlaytimeEvent.ADJUSTED, playerUuid = profile.uuid, server = serverName)
        runtime.webhooks?.emit(
            event = "admin_set",
            server = serverName,
            playerUuid = profile.uuid.toString(),
            playerName = profile.name,
            amountMillis = target,
            totalActiveMillis = changed.activeMillis,
        )
    }

    /** Takes all the time the player has on this server, active and AFK. Their time on the other servers of the network stays. */
    suspend fun reset(profile: Profile): Changed = settled(profile.uuid, discard = true) {
        withContext(Dispatchers.IO) { AdminRepository.resetPlayer(profile.uuid, PlaytimeStorage.server, System.currentTimeMillis()) }
        val totals = PlaytimeRepository.stats(profile.uuid, clock)
        Changed(0, totals?.activeMillis ?: 0, totals?.afkMillis ?: 0, totals?.connectedMillis ?: 0, 0, 0, 0)
    }.also {
        _events.tryEmit(PlaytimeEvent.PlayerReset(profile.uuid, profile.name, serverName))
        publishRedis(RedisPlaytimeEvent.RESET, playerUuid = profile.uuid, server = serverName)
        runtime.webhooks?.emit(
            event = "player_reset",
            server = serverName,
            playerUuid = profile.uuid.toString(),
            playerName = profile.name,
            totalActiveMillis = it.activeMillis,
        )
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
            if (isProxyMode) session.synced(active, afk, connected, 0, 0, 0)
            else session.synced(active, afk, connected, active, afk, connected)
        }
        offline.invalidateAll()
        refreshBoards()
        if (count > 0) {
            _events.tryEmit(PlaytimeEvent.ServerPurged(serverName, count))
            publishRedis(RedisPlaytimeEvent.SERVER_PURGED, server = serverName)
            runtime.webhooks?.emit(event = "server_purged", server = serverName, count = count)
        }
        count
    }

    /** Deletes the player from the database. Returns whether they were in it; a player who is online starts again from nothing. */
    suspend fun purge(profile: Profile): Boolean {
        val session = tracker.session(profile.uuid)
        if (session != null) while (!session.saving.compareAndSet(false, true)) delay(FINAL_SAVE_WAIT_MILLIS)
        val found = try {
            session?.discardPending(PlaytimeTracker.now())
            val removed = PlaytimeRepository.purge(profile.uuid)
            if (session != null) {
                PlaytimeRepository.joined(profile.uuid, profile.name)
                session.synced(0, 0, 0, 0, 0, 0)
            }
            removed
        } finally {
            session?.saving?.set(false)
        }
        offline.invalidate(profile.uuid)
        if (found) {
            refreshBoards()
            _events.tryEmit(PlaytimeEvent.PlayerPurged(profile.uuid, profile.name))
            publishRedis(RedisPlaytimeEvent.PURGED, playerUuid = profile.uuid, server = serverName)
            runtime.webhooks?.emit(
                event = "player_purged",
                server = serverName,
                playerUuid = profile.uuid.toString(),
                playerName = profile.name,
            )
        }
        return found
    }

    /** How many players have not been seen for [days] days, and with [delete] they are deleted. Players online are never. */
    suspend fun purgeInactive(days: Int, delete: Boolean): Int {
        val before = System.currentTimeMillis() - days * PlaytimeRepository.MILLIS_PER_DAY
        val count = PlaytimeRepository.purgeInactive(before, delete, runtime.bukkitServer.onlinePlayers.map { it.uniqueId }.toSet())
        if (delete && count > 0) {
            offline.invalidateAll()
            refreshBoards()
            _events.tryEmit(PlaytimeEvent.InactivePurged(days, count))
            publishRedis(RedisPlaytimeEvent.INACTIVE_PURGED, server = serverName)
            runtime.webhooks?.emit(
                event = "inactive_purged",
                server = serverName,
                count = count,
                detail = "Inactive for $days days",
            )
        }
        return count
    }

    // --- Export & EssentialsX Bulk Import --------------------------------------------------------------------

    /** Root JSON document written by `/xaliplaytime admin export`. */
    @Serializable
    data class ExportPayload(
        val exportedAt: String,
        val serverName: String,
        val serverDisplayName: String,
        val servers: List<ExportServer>,
        val players: List<ExportPlayer>,
    ) {
        /** Server id and display-name entry inside [ExportPayload]. */
        @Serializable
        data class ExportServer(val server: String, val displayName: String)

        /** Per-player totals and per-server breakdown inside [ExportPayload]. */
        @Serializable
        data class ExportPlayer(
            val uuid: String,
            val name: String,
            val firstSeen: Long,
            val lastSeen: Long,
            val joins: Int,
            val activeMillis: Long,
            val afkMillis: Long,
            val connectedMillis: Long,
            val servers: List<ExportPlayerServer>,
        )

        /** Per-server time slice for one player inside [ExportPlayer]. */
        @Serializable
        data class ExportPlayerServer(
            val server: String,
            val displayName: String,
            val activeMillis: Long,
            val afkMillis: Long,
            val connectedMillis: Long,
        )
    }

    /** Path and exported player count returned by [exportJson]. */
    data class ExportOutcome(val file: Path, val players: Int)

    /**
     * Saves online players, reads all players and per-server breakdowns from the database, and writes an atomic
     * pretty-printed JSON export file inside `plugins/XaliPlaytime/exports/`.
     * Throws [IllegalArgumentException] when [filename] contains path separators or disallowed characters.
     */
    suspend fun exportJson(filename: String? = null): ExportOutcome {
        val safeName = sanitizeExportFilename(filename)
        val saveResult = saveAllDetailed()
        check(saveResult.failed == 0) {
            "Export aborted: failed to save ${saveResult.failed} of ${saveResult.total} online players before exporting"
        }
        syncServerDisplayNames()
        val exported = PlaytimeRepository.exportAll()
        val knownServers = LinkedHashSet<String>()
        knownServers.add(serverName)
        for (p in exported) for (s in p.servers) knownServers.add(s.server)
        val payload = ExportPayload(
            exportedAt = Instant.now().toString(),
            serverName = serverName,
            serverDisplayName = serverDisplayName,
            servers = knownServers.sorted().map { ExportPayload.ExportServer(it, displayNameOf(it)) },
            players = exported.map { p ->
                ExportPayload.ExportPlayer(
                    uuid = p.uuid.toString(),
                    name = p.name,
                    firstSeen = p.firstSeen,
                    lastSeen = p.lastSeen,
                    joins = p.joins,
                    activeMillis = p.activeMillis,
                    afkMillis = p.afkMillis,
                    connectedMillis = p.connectedMillis,
                    servers = p.servers.map { s ->
                        ExportPayload.ExportPlayerServer(
                            server = s.server,
                            displayName = displayNameOf(s.server),
                            activeMillis = s.activeMillis,
                            afkMillis = s.afkMillis,
                            connectedMillis = s.connectedMillis,
                        )
                    },
                )
            },
        )
        val exportsDir = runtime.dataDirectory.resolve("exports")
        val target = exportsDir.resolve(safeName).normalize()
        require(target.parent == exportsDir.normalize()) { "Export path escapes exports directory" }
        val encoded = EXPORT_JSON.encodeToString(ExportPayload.serializer(), payload)
        withContext(Dispatchers.IO) {
            exportsDir.createDirectories()
            val staged = exportsDir.resolve("$safeName.tmp")
            try {
                staged.writeText(encoded, Charsets.UTF_8)
                Files.move(staged, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } finally {
                staged.deleteIfExists()
            }
        }
        return ExportOutcome(file = target, players = exported.size)
    }

    /**
     * Scans offline EssentialsX / Minecraft players on this server and either previews (`apply = false`) or imports
     * (`apply = true`) their playtime into this server's timeline without overwriting existing server records.
     */
    suspend fun importEssentials(apply: Boolean): OfflineImportResult {
        val candidates = withContext(Dispatchers.IO) { runtime.scanOfflineEssentials() }
        val exclude = tracker.tracked.mapTo(HashSet()) { it.player }
        val result = PlaytimeRepository.importOfflineBatch(candidates, apply = apply, server = serverName, exclude = exclude)
        if (apply && result.imported > 0) {
            offline.invalidateAll()
            refreshBoards()
            _events.tryEmit(PlaytimeEvent.ServerImported(serverName, result.imported, result.totalMillis))
            publishRedis(RedisPlaytimeEvent.SERVER_IMPORTED, server = serverName)
        }
        return result
    }

    // --- Redis remote invalidation ---------------------------------------------------------------------------

    /** Applies a cross-server [RedisPlaytimeEvent] received from another Paper server or the Velocity proxy. */
    suspend fun handleRemoteEvent(event: RedisPlaytimeEvent) {
        when (event.kind) {
            RedisPlaytimeEvent.UPDATED,
            RedisPlaytimeEvent.ADJUSTED,
            RedisPlaytimeEvent.RESET,
            RedisPlaytimeEvent.PURGED,
            -> {
                val uuid = event.playerUuid.toUuidOrNull()
                if (uuid != null) {
                    offline.invalidate(uuid)
                    val session = tracker.session(uuid)
                    if (session != null) {
                        val discardHere = event.kind == RedisPlaytimeEvent.PURGED ||
                            (event.kind == RedisPlaytimeEvent.RESET && event.server.equals(serverName, ignoreCase = true))
                        resyncSession(
                            session = session,
                            discardBeforeWallMillis = if (discardHere) event.at else null,
                            clearedIfMissing = event.kind == RedisPlaytimeEvent.PURGED,
                        )
                    }
                }
                if (event.kind != RedisPlaytimeEvent.UPDATED) requestBoardRefresh()
            }
            RedisPlaytimeEvent.SERVER_PURGED,
            RedisPlaytimeEvent.SERVER_MERGED,
            RedisPlaytimeEvent.SERVER_IMPORTED,
            RedisPlaytimeEvent.INACTIVE_PURGED,
            -> {
                val discardBefore = if (event.kind == RedisPlaytimeEvent.SERVER_PURGED && event.server.equals(serverName, ignoreCase = true)) {
                    event.at
                } else null
                offline.invalidateAll()
                syncServerDisplayNames()
                for (session in tracker.tracked.toList()) resyncSession(session, discardBeforeWallMillis = discardBefore)
                requestBoardRefresh()
            }
        }
    }

    fun requestBoardRefresh() {
        boardRefreshRequests.tryEmit(Unit)
    }

    /** Runs [change] with what an online player has earned saved first, holding [Session.saving] until session and cache match what it left. */
    private suspend fun settled(uuid: UUID, discard: Boolean = false, change: suspend () -> Changed): Changed {
        val session = tracker.session(uuid)
        val changed = if (session != null) {
            while (paused) delay(FINAL_SAVE_WAIT_MILLIS)
            while (!session.saving.compareAndSet(false, true)) delay(FINAL_SAVE_WAIT_MILLIS)
            try {
                saveLocked(session)
                if (discard) session.discardPending(PlaytimeTracker.now())
                change().also { result ->
                    val localActive = if (isProxyMode) result.serverActiveMillis else result.activeMillis
                    val localAfk = if (isProxyMode) result.serverAfkMillis else result.afkMillis
                    val localConnected = if (isProxyMode) result.serverConnectedMillis else result.connectedMillis
                    session.synced(result.activeMillis, result.afkMillis, result.connectedMillis, localActive, localAfk, localConnected)
                }
            } finally {
                session.saving.set(false)
            }
        } else {
            change()
        }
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
                runtime.log.fail("${owner.name} failed to take the play time of $player", e)
            }
        }
    }

    /** Whole-network stats of [uuid], optionally adding live unsaved time if online (set [includeLive] false for vanished targets). */
    suspend fun stats(uuid: UUID, includeLive: Boolean = true): Stats? {
        val stats = PlaytimeRepository.stats(uuid, clock) ?: return null
        if (!includeLive) return stats
        val session = tracker.session(uuid) ?: return stats
        val now = PlaytimeTracker.now()
        return stats.plus(session.pending(now), session.pendingAfk(now), session.unsavedConnected(now))
    }

    /** Stats of [uuid] strictly on [server] (default: this server), with live unsaved time if [includeLive] and online here. */
    suspend fun serverStats(uuid: UUID, server: String = serverName, includeLive: Boolean = true): Stats? {
        val stats = PlaytimeRepository.stats(uuid, clock, server = server) ?: return null
        if (!includeLive || !server.equals(serverName, ignoreCase = true)) return stats
        val session = tracker.session(uuid) ?: return stats
        val now = PlaytimeTracker.now()
        return stats.plus(session.pending(now), session.pendingAfk(now), session.unsavedConnected(now))
    }

    /** Both whole-network and local-server stats of [uuid] plus per-server breakdown, optionally adding live unsaved time. */
    suspend fun scopedStats(uuid: UUID, includeLive: Boolean = true): ScopedStats? {
        val scoped = PlaytimeRepository.scopedStats(uuid, clock, serverName, splitLocal = isProxyMode) ?: return null
        if (!includeLive) return scoped
        val session = tracker.session(uuid) ?: return scoped
        val now = PlaytimeTracker.now()
        return scoped.plus(session.pending(now), session.pendingAfk(now), session.unsavedConnected(now), serverName)
    }

    /** Every server on the network where [uuid] has play time, including live unsaved time on this server. */
    suspend fun playerServers(uuid: UUID, includeLive: Boolean = true): List<ServerBreakdown> =
        scopedStats(uuid, includeLive)?.servers.orEmpty()

    // --- The leaderboards ------------------------------------------------------------------------------------

    /**
     * The places of [period] for [scope] (network or this server) as of the last refresh; empty for a calendar period that has
     * ended since (yesterday's top is not today's) until the board is read again, which happens at midnight.
     */
    fun leaderboard(period: Period, scope: PlaytimeScope = PlaytimeScope.NETWORK): List<Ranked> {
        val map = if (scope == SERVER) _serverBoards.value else _networkBoards.value
        return map[period]?.at().orEmpty()
    }

    fun positionOf(uuid: UUID, period: Period, scope: PlaytimeScope = PlaytimeScope.NETWORK): Int {
        val map = if (scope == SERVER) _serverBoards.value else _networkBoards.value
        val snapshot = map[period] ?: return 0
        if (snapshot.at().isEmpty()) return 0
        val positions = if (scope == SERVER) serverPositions else networkPositions
        return positions[period]?.get(uuid) ?: 0
    }

    suspend fun refreshBoards(): Unit = boardsLock.withLock {
        try {
            val clock = clock
            val now = System.currentTimeMillis()
            var passes = 0
            do {
                val netRows = PlaytimeRepository.allTops(config.leaderboard.size, clock, now)
                val localRows = if (isProxyMode) PlaytimeRepository.allTops(config.leaderboard.size, clock, now, server = serverName) else null
                val listed = (netRows.values.asSequence() + localRows?.values.orEmpty().asSequence())
                    .flatten().mapTo(HashSet()) { it.player }
                // Someone who comes off a board lets another onto it, who has to be asked about too.
                val changed = askOffline(listed)
                if (!changed || ++passes == MAX_EXEMPT_PASSES) {
                    val network = netRows.mapValues { (key, value) -> Snapshot(clock.window(key, now), value) }
                    val netPos = netRows.mapValues { entry -> entry.value.associate { it.player to it.position } }
                    val local = localRows?.mapValues { (key, value) -> Snapshot(clock.window(key, now), value) }
                    val localPos = localRows?.mapValues { entry -> entry.value.associate { it.player to it.position } }
                    networkPositions = netPos
                    serverPositions = localPos ?: netPos
                    _networkBoards.value = network
                    _serverBoards.value = local ?: network
                    break
                }
            } while (true)
            _events.tryEmit(PlaytimeEvent.BoardsRefreshed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runtime.log.fail("Failed to refresh the leaderboards", e)
        }
    }

    /**
     * Asks the permissions plugin about the players who are not online here, if one can say: those [listed] on a board, who
     * may have been given the permission, and those this server holds as exempt, who may have lost it. Returns whether
     * anything changed. An online player's session says for them, and one who can't be asked about stays as they were.
     */
    private suspend fun askOffline(listed: Set<UUID>): Boolean {
        val permissions = runtime.offlinePermissions ?: return false
        val held = PlaytimeRepository.exempt(serverName)
        val unknown = (listed + held).filter { tracker.session(it) == null }
        if (unknown.isEmpty()) return false
        val now = PlaytimeTracker.now()
        val trusted = config.leaderboard.refresh().inWholeMilliseconds / 2
        val limit = Semaphore(MAX_CONCURRENT_LOOKUPS)
        val answers = coroutineScope {
            unknown.map { player ->
                async {
                    offlineExempt[player]?.takeIf { now - it.second < trusted }?.let { return@async player to it.first }
                    val answer = limit.withPermit {
                        try {
                            withTimeoutOrNull(LOOKUP_TIMEOUT_MILLIS) { permissions.has(player, Permissions.LEADERBOARD_EXEMPT) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            runtime.log.warning("Could not ask for the permissions of $player: ${e.message}")
                            null
                        }
                    } ?: return@async null
                    offlineExempt[player] = answer to now
                    player to answer
                }
            }.awaitAll().filterNotNull()
        }
        var changed = false
        for ([player, exempt] in answers) if (exempt != (player in held) && PlaytimeRepository.setExempt(player, exempt, serverName)) changed = true
        return changed
    }

    /** [seconds] in the words of the language, formatted with the active locale's digits. */
    fun words(seconds: Long): String = msg.words.duration(seconds, locale)

    companion object {
        private const val BOUNDARY_GRACE_MILLIS = 1_000L
        private const val FINAL_SAVE_WAIT_MILLIS = 10L
        private const val PAUSE_WAIT_MILLIS = 5_000L
        private const val OFFLINE_MAX_AGE_MILLIS = 30_000L
        private const val MAX_CONCURRENT_SAVES = 8
        private const val SAVE_BATCH_SIZE = 50
        private const val MAX_CONCURRENT_LOOKUPS = 8
        private const val LOOKUP_TIMEOUT_MILLIS = 5_000L
        private const val MAX_EXEMPT_PASSES = 5
        private const val BOARD_REFRESH_DEBOUNCE_MILLIS = 500L

        private val SAFE_FILENAME = Regex("^[A-Za-z0-9._-]+$")
        private val EXPORT_TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss").withZone(ZoneOffset.UTC)
        private val EXPORT_JSON = Json { prettyPrint = true; encodeDefaults = true }

        /** Validates an optional admin-provided export filename, rejecting traversal and appending `.json`. */
        internal fun sanitizeExportFilename(raw: String?, now: Instant = Instant.now()): String {
            if (raw.isNullOrBlank()) return "playtime-export-${EXPORT_TIMESTAMP.format(now)}.json"
            val trimmed = raw.trim()
            require(SAFE_FILENAME.matches(trimmed) && ".." !in trimmed && !trimmed.startsWith('.')) {
                "Invalid export filename: $raw"
            }
            return if (trimmed.endsWith(".json", ignoreCase = true)) trimmed else "$trimmed.json"
        }
    }
}
