package mc.xalitoria.playtime.paper.webhook

import com.xalitoria.playtime.storage.NetworkRepository
import com.xalitoria.util.kotlin.parseDuration
import com.xalitoria.util.serial.toUuidOrNull
import com.xalitoria.util.time.Period
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import mc.xalitoria.playtime.paper.PlaytimeRuntime
import mc.xalitoria.playtime.paper.data.db.repository.PlaytimeRepository
import mc.xalitoria.playtime.paper.data.model.Profile
import mc.xalitoria.playtime.paper.data.model.Stats
import mc.xalitoria.playtime.paper.tracking.PlaytimeTracker
import net.xalitoria.playtime.PlaytimeScope

/**
 * [IncomingWebhookHandler] implementation backed by [PlaytimeRuntime], serialized cleanly with `kotlinx.serialization`.
 */
class PlaytimeWebhookHandler(private val runtime: PlaytimeRuntime) : IncomingWebhookHandler {
    private val json = Json { encodeDefaults = true }
    private val service get() = runtime.service

    @Serializable
    private data class ScopeStatsDto(
        val activeMillis: Long,
        val afkMillis: Long,
        val totalMillis: Long,
        val connectedMillis: Long,
        val todayMillis: Long,
        val weekMillis: Long,
        val monthMillis: Long,
        val yearMillis: Long,
    )

    @Serializable
    private data class ServerBreakdownDto(
        val server: String,
        val displayName: String,
        val activeMillis: Long,
        val afkMillis: Long,
        val totalMillis: Long,
        val connectedMillis: Long,
    )

    @Serializable
    private data class PlayerResponseDto(
        val uuid: String,
        val name: String,
        val serverName: String,
        val serverDisplayName: String,
        val proxyMode: Boolean,
        val joins: Int,
        val firstSeen: Long,
        val lastSeen: Long,
        val isAfk: Boolean,
        val networkPosition: Int,
        val serverPosition: Int,
        val network: ScopeStatsDto,
        val server: ScopeStatsDto,
        val servers: List<ServerBreakdownDto>,
    )

    @Serializable
    private data class OnlinePlayerDto(
        val uuid: String,
        val name: String,
        val activeMillis: Long,
        val afkMillis: Long,
        val totalMillis: Long,
        val isAfk: Boolean,
    )

    @Serializable
    private data class OnlineResponseDto(
        val serverName: String,
        val serverDisplayName: String,
        val count: Int,
        val players: List<OnlinePlayerDto>,
    )

    @Serializable
    private data class LeaderboardEntryDto(
        val position: Int,
        val uuid: String,
        val name: String,
        val activeMillis: Long,
    )

    @Serializable
    private data class LeaderboardResponseDto(
        val scope: String,
        val period: String,
        val serverName: String,
        val serverDisplayName: String,
        val entries: List<LeaderboardEntryDto>,
    )

    @Serializable
    private data class ServerTotalDto(
        val server: String,
        val displayName: String,
        val activeMillis: Long,
        val afkMillis: Long,
        val players: Int,
    )

    @Serializable
    private data class ServersResponseDto(
        val servers: List<ServerTotalDto>,
    )

    @Serializable
    private data class SummaryResponseDto(
        val serverName: String,
        val serverDisplayName: String,
        val proxyMode: Boolean,
        val online: Int,
        val players: Long,
        val totalActiveMillis: Long,
        val totalAfkMillis: Long,
        val servers: Int,
    )

    override suspend fun player(player: String): String? {
        val profile = resolveProfile(player) ?: return null
        val scoped = service.scopedStats(profile.uuid) ?: return null
        val now = PlaytimeTracker.now()
        return json.encodeToString(
            PlayerResponseDto.serializer(),
            PlayerResponseDto(
                uuid = profile.uuid.toString(),
                name = scoped.network.name,
                serverName = service.serverName,
                serverDisplayName = service.serverDisplayName,
                proxyMode = service.isProxyMode,
                joins = scoped.network.joins,
                firstSeen = scoped.network.firstSeen,
                lastSeen = scoped.network.lastSeen,
                isAfk = service.tracker.session(profile.uuid)?.isAfk(now) == true,
                networkPosition = service.positionOf(profile.uuid, Period.ALL, PlaytimeScope.NETWORK),
                serverPosition = service.positionOf(profile.uuid, Period.ALL, PlaytimeScope.SERVER),
                network = scoped.network.toDto(),
                server = scoped.server.toDto(),
                servers = scoped.servers.map {
                    ServerBreakdownDto(
                        server = it.server,
                        displayName = service.displayNameOf(it.server),
                        activeMillis = it.activeMillis,
                        afkMillis = it.afkMillis,
                        totalMillis = it.totalMillis,
                        connectedMillis = it.connectedMillis,
                    )
                },
            ),
        )
    }

    override suspend fun online(includeAll: Boolean): String {
        val now = PlaytimeTracker.now()
        // Reads thread-safe snapshots captured on each player's owning region thread (no off-thread Bukkit API calls).
        val players = service.tracker.tracked
            .filter { includeAll || !it.vanished }
            .map { session ->
                val active = session.estimate(now)
                val afk = session.afk(now)
                OnlinePlayerDto(
                    uuid = session.player.toString(),
                    name = session.name.ifBlank { session.player.toString() },
                    activeMillis = active,
                    afkMillis = afk,
                    totalMillis = active + afk,
                    isAfk = session.isAfk(now),
                )
            }
        return json.encodeToString(
            OnlineResponseDto.serializer(),
            OnlineResponseDto(
                serverName = service.serverName,
                serverDisplayName = service.serverDisplayName,
                count = players.size,
                players = players,
            ),
        )
    }

    override suspend fun leaderboard(scope: String, period: String, limit: Int): String {
        val parsedScope = if (scope.equals("server", ignoreCase = true)) PlaytimeScope.SERVER else PlaytimeScope.NETWORK
        val parsedPeriod = Period.parse(period) ?: Period.ALL
        return json.encodeToString(
            LeaderboardResponseDto.serializer(),
            LeaderboardResponseDto(
                scope = parsedScope.name.lowercase(),
                period = parsedPeriod.key,
                serverName = service.serverName,
                serverDisplayName = service.serverDisplayName,
                entries = service.leaderboard(parsedPeriod, parsedScope)
                    .take(limit.coerceIn(1, 100))
                    .map { LeaderboardEntryDto(it.position, it.player.toString(), it.name, it.activeMillis) },
            ),
        )
    }

    override suspend fun servers(): String {
        val totals = withContext(Dispatchers.IO) { NetworkRepository.servers() }
        return json.encodeToString(
            ServersResponseDto.serializer(),
            ServersResponseDto(
                servers = totals.map {
                    ServerTotalDto(
                        server = it.server,
                        displayName = service.displayNameOf(it.server),
                        activeMillis = it.activeMillis,
                        afkMillis = it.afkMillis,
                        players = it.players,
                    )
                },
            ),
        )
    }

    override suspend fun stats(): String {
        val summary = PlaytimeRepository.summary()
        // Uses thread-safe session snapshots updated on each player's owning region thread.
        return json.encodeToString(
            SummaryResponseDto.serializer(),
            SummaryResponseDto(
                serverName = service.serverName,
                serverDisplayName = service.serverDisplayName,
                proxyMode = service.isProxyMode,
                online = service.tracker.tracked.count { !it.vanished },
                players = summary.players,
                totalActiveMillis = summary.totalActiveMillis,
                totalAfkMillis = summary.totalAfkMillis,
                servers = summary.servers,
            ),
        )
    }

    override suspend fun action(request: IncomingActionRequest): IncomingActionResponse = when (val kind = request.action.trim().lowercase()) {
        "save" -> {
            val result = service.saveAllDetailed()
            if (result.failed == 0) IncomingActionResponse(true, "Saved ${result.saved} online players")
            else IncomingActionResponse(false, "Saved ${result.saved} of ${result.total} online players (${result.failed} failed)")
        }
        "add", "remove", "set" -> {
            val profile = resolveProfile(request.player)
                ?: return IncomingActionResponse(false, "Player '${request.player}' not found")
            val millis = parseActionMillis(request, allowZero = kind == "set")
                ?: return IncomingActionResponse(false, "Invalid or missing 'duration'/'millis'")
            when (kind) {
                "add" -> {
                    val changed = service.give(profile, millis)
                    IncomingActionResponse(true, "Added ${changed.applied}ms to ${profile.name} (total ${changed.activeMillis}ms)")
                }
                "remove" -> {
                    val changed = service.give(profile, -millis)
                    IncomingActionResponse(true, "Removed ${-changed.applied}ms from ${profile.name} (total ${changed.activeMillis}ms)")
                }
                else -> {
                    val changed = service.set(profile, millis)
                    IncomingActionResponse(true, "Set ${profile.name} on ${service.serverName} to ${millis}ms (total ${changed.activeMillis}ms)")
                }
            }
        }
        "reset" -> {
            val profile = resolveProfile(request.player)
                ?: return IncomingActionResponse(false, "Player '${request.player}' not found")
            service.reset(profile)
            IncomingActionResponse(true, "Reset ${profile.name} on ${service.serverName}")
        }
        "purge" -> {
            val profile = resolveProfile(request.player)
                ?: return IncomingActionResponse(false, "Player '${request.player}' not found")
            if (service.purge(profile)) IncomingActionResponse(true, "Purged ${profile.name}")
            else IncomingActionResponse(false, "${profile.name} was not in the database")
        }
        else -> IncomingActionResponse(false, "Unknown action '${request.action}'")
    }

    private suspend fun resolveProfile(raw: String): Profile? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        trimmed.toUuidOrNull()?.let { uuid ->
            val stats = PlaytimeRepository.stats(uuid, service.clock) ?: return null
            return Profile(uuid, stats.name)
        }
        return PlaytimeRepository.byName(trimmed)
    }

    private fun parseActionMillis(request: IncomingActionRequest, allowZero: Boolean): Long? {
        request.millis?.let { ms ->
            val inRange = if (allowZero) ms in 0L..PlaytimeRepository.MAX_PLAYTIME_MILLIS else ms in 1L..PlaytimeRepository.MAX_PLAYTIME_MILLIS
            return if (inRange) ms else null
        }
        val text = request.duration.trim()
        if (text.isEmpty()) return null
        return runCatching {
            val ms = parseDuration("duration", text).inWholeMilliseconds
            val inRange = if (allowZero) ms in 0L..PlaytimeRepository.MAX_PLAYTIME_MILLIS else ms in 1L..PlaytimeRepository.MAX_PLAYTIME_MILLIS
            if (inRange) ms else null
        }.getOrNull()
    }

    private fun Stats.toDto(): ScopeStatsDto = ScopeStatsDto(
        activeMillis = activeMillis,
        afkMillis = afkMillis,
        totalMillis = totalMillis,
        connectedMillis = connectedMillis,
        todayMillis = activeTodayMillis,
        weekMillis = activeWeekMillis,
        monthMillis = activeMonthMillis,
        yearMillis = activeYearMillis,
    )
}
