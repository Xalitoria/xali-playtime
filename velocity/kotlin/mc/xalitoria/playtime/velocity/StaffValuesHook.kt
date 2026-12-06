package mc.xalitoria.playtime.velocity

import com.velocitypowered.api.proxy.ProxyServer
import com.xalitoria.playtime.storage.NetworkRepository
import com.xalitoria.util.time.Period
import net.xalitoria.staff.StaffRegistration
import net.xalitoria.staff.value.StaffValueInfo
import net.xalitoria.staff.value.StaffValueProvider
import net.xalitoria.staff.value.StaffValues
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Exposes network-wide playtime statistics to XaliStaff's `modules.yml` as custom `{playtime-*}` values.
 *
 * [value] is asked on every panel refresh and must never block on the database: values are served from a short-TTL in-memory cache,
 * with misses and stale entries refreshed asynchronously via [schedule]. On the first load for a player, [onLoaded] notifies XaliStaff
 * so open panels pick up the freshly loaded snapshot right away.
 */
class PlaytimeStaffValues(
    private val load: (UUID) -> Snapshot = ::queryDatabase,
    private val schedule: (Runnable) -> Unit,
    private val onLoaded: () -> Unit = { StaffValues.reload() },
    private val clock: () -> Long = System::currentTimeMillis,
    private val ttlMillis: Long = DEFAULT_TTL_MILLIS,
    private val debug: (String) -> Unit = {},
    private val currentServer: (UUID) -> String? = { null },
) : StaffValueProvider {
    /** Per-server active and AFK millisecond totals for a single player. */
    data class ServerStats(
        val activeMillis: Long,
        val afkMillis: Long,
    )

    /** Cached network and per-server playtime totals served to XaliStaff placeholders. */
    data class Snapshot(
        val activeMillis: Long,
        val afkMillis: Long,
        val todayActiveMillis: Long,
        val weekActiveMillis: Long,
        val servers: Int,
        val byServer: Map<String, ServerStats> = emptyMap(),
    )

    private class Cached(val snapshot: Snapshot, val loadedAt: Long)

    private val cache = ConcurrentHashMap<UUID, Cached>()
    private val inFlight = ConcurrentHashMap.newKeySet<UUID>()

    override fun id(): String = ID

    override fun values(): List<StaffValueInfo> = VALUES

    override fun value(viewer: UUID?, player: UUID, name: String): String? {
        if (name !in VALUE_NAMES) return null
        val now = clock()
        val cached = cache[player]
        if (cached == null || now - cached.loadedAt >= ttlMillis) {
            triggerLoad(player, cold = cached == null)
        }
        val snapshot = cached?.snapshot ?: return null
        return format(snapshot, name, currentServer(player))
    }

    private fun triggerLoad(player: UUID, cold: Boolean) {
        if (!inFlight.add(player)) return
        try {
            schedule(Runnable {
                try {
                    val snapshot = load(player)
                    val now = clock()
                    if (cache.size >= MAX_CACHED) {
                        cache.entries.removeIf { now - it.value.loadedAt > EVICT_MILLIS }
                        if (cache.size >= MAX_CACHED) {
                            cache.entries.minByOrNull { it.value.loadedAt }?.let { cache.remove(it.key) }
                        }
                    }
                    cache[player] = Cached(snapshot, now)
                    if (cold) onLoaded()
                } catch (e: Exception) {
                    debug("XaliStaff could not read play time for $player: $e")
                } finally {
                    inFlight.remove(player)
                }
            })
        } catch (e: Exception) {
            inFlight.remove(player)
            debug("Could not schedule play time lookup for $player: $e")
        }
    }

    /** Drops the cached snapshot for [player] so the next read fetches fresh values from the database. */
    fun invalidate(player: UUID) {
        cache.remove(player)
    }

    /** Clears all cached snapshots (e.g. after a server purge or server merge). */
    fun invalidateAll() {
        cache.clear()
    }

    /** Registers and unregisters [PlaytimeStaffValues] without forcing `XaliPlaytime` to load `net.xalitoria.staff.*` when XaliStaff is absent. */
    object Hook {
        private var registration: StaffRegistration? = null
        @Volatile
        private var provider: PlaytimeStaffValues? = null

        fun register(proxy: ProxyServer, plugin: Any, debug: (String) -> Unit) {
            unregister()
            val instance = PlaytimeStaffValues(
                schedule = { task -> proxy.scheduler.buildTask(plugin, task).schedule() },
                debug = debug,
                currentServer = { uuid -> proxy.getPlayer(uuid).flatMap { it.currentServer }.map { it.serverInfo.name }.orElse(null) },
            )
            provider = instance
            registration = StaffValues.register(instance)
        }

        fun invalidate(player: UUID) {
            provider?.invalidate(player)
        }

        fun invalidateAll() {
            provider?.invalidateAll()
        }

        fun unregister() {
            registration?.close()
            registration = null
            provider = null
        }
    }

    companion object {
        const val ID = "xaliplaytime"
        private const val DEFAULT_TTL_MILLIS = 15_000L
        private const val EVICT_MILLIS = 600_000L
        private const val MAX_CACHED = 512

        val VALUES: List<StaffValueInfo> = listOf(
            StaffValueInfo.of("playtime-active", "Active playtime across the network"),
            StaffValueInfo.of("playtime-afk", "AFK time across the network"),
            StaffValueInfo.of("playtime-total", "Total playtime (active + AFK) across the network"),
            StaffValueInfo.of("playtime-today", "Active playtime across the network today"),
            StaffValueInfo.of("playtime-week", "Active playtime across the network this calendar week"),
            StaffValueInfo.of("playtime-servers", "Number of servers the player has played on"),
            StaffValueInfo.of("playtime-server-active", "Active playtime on the player's current server"),
            StaffValueInfo.of("playtime-server-afk", "AFK time on the player's current server"),
            StaffValueInfo.of("playtime-server-total", "Total playtime (active + AFK) on the player's current server"),
        )

        private val VALUE_NAMES: Set<String> = VALUES.mapTo(HashSet()) { it.name }

        fun queryDatabase(player: UUID): Snapshot {
            val now = System.currentTimeMillis()
            val summary = NetworkRepository.playerStaffSummary(
                player = player,
                todayFrom = ProxyTime.clock.window(Period.DAY, now).from,
                weekFrom = ProxyTime.clock.window(Period.WEEK, now).from,
            )
            val active = summary.servers.sumOf { it.activeMillis }
            val afk = summary.servers.sumOf { it.afkMillis }
            val byServer = summary.servers.associate { it.server.lowercase() to ServerStats(it.activeMillis, it.afkMillis) }
            return Snapshot(active, afk, summary.todayActiveMillis, summary.weekActiveMillis, summary.servers.size, byServer)
        }

        fun format(snapshot: Snapshot, name: String, server: String? = null): String? {
            val local = server?.lowercase()?.let { snapshot.byServer[it] }
            return when (name) {
                "playtime-active" -> ProxyPlanExtension.words(snapshot.activeMillis)
                "playtime-afk" -> ProxyPlanExtension.words(snapshot.afkMillis)
                "playtime-total" -> ProxyPlanExtension.words(snapshot.activeMillis + snapshot.afkMillis)
                "playtime-today" -> ProxyPlanExtension.words(snapshot.todayActiveMillis)
                "playtime-week" -> ProxyPlanExtension.words(snapshot.weekActiveMillis)
                "playtime-servers" -> snapshot.servers.toString()
                "playtime-server-active" -> ProxyPlanExtension.words(local?.activeMillis ?: 0)
                "playtime-server-afk" -> ProxyPlanExtension.words(local?.afkMillis ?: 0)
                "playtime-server-total" -> ProxyPlanExtension.words((local?.activeMillis ?: 0) + (local?.afkMillis ?: 0))
                else -> null
            }
        }
    }
}
