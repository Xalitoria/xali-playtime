package mc.xalitoria.playtime.paper.external

import com.xalitoria.util.bukkit.runTask
import com.xalitoria.util.kotlin.parseDuration
import com.xalitoria.util.time.Period
import mc.xalitoria.playtime.paper.XaliPlaytime
import mc.xalitoria.playtime.paper.tracking.PlaytimeTracker
import net.xalitoria.menu.Action
import net.xalitoria.menu.ActivatorFilter
import net.xalitoria.menu.ActivatorSource
import net.xalitoria.menu.ActivatorType
import net.xalitoria.menu.Catalog
import net.xalitoria.menu.Completer
import net.xalitoria.menu.Condition
import net.xalitoria.menu.MenuContext
import net.xalitoria.menu.XaliMenuApi
import net.xalitoria.playtime.PlaytimeScope
import org.bukkit.entity.Player
import java.nio.file.Path

/**
 * XaliMenu's side of XaliPlaytime. Only constructed when `menu.enabled` is true and XaliMenu is installed,
 * so XaliMenu's classes are never touched otherwise.
 *
 * Registers:
 * - Catalogs: `xaliplaytime:top`, `xaliplaytime:servers`, `xaliplaytime:online` (all non-blocking from memory; vanish-safe)
 * - Actions: `xaliplaytime:open`
 * - Conditions: `xaliplaytime:min_playtime`, `xaliplaytime:is_afk`
 * - Completers: `xaliplaytime:periods`, `xaliplaytime:scopes`
 * - Activators: `xaliplaytime:credited`, `xaliplaytime:afk_changed`
 * - Shipped menu folder: `plugins/XaliPlaytime/menus` (namespace `xaliplaytime`)
 */
class MenuHook(private val plugin: XaliPlaytime) {
    private val api = XaliMenuApi.get()
    private val creditedActivator: ActivatorSource
    private val afkActivator: ActivatorSource

    init {
        api.registerCatalog(plugin, CATALOG_TOP, TOP_VALUES, TOP_SETTINGS) { settings ->
            val period = Period.parse(settings.string("period", "all")) ?: Period.ALL
            val scope = parseScope(settings.string("scope", "network"))
            TopCatalog(plugin, period, scope)
        }
        api.registerCatalog(plugin, CATALOG_SERVERS, SERVERS_VALUES) { ServersCatalog(plugin) }
        api.registerCatalog(plugin, CATALOG_ONLINE, ONLINE_VALUES, ONLINE_SETTINGS) { settings ->
            val includeAll = settings.boolean("include-all") ?: settings.boolean("include_all", false)
            OnlineCatalog(plugin, includeAll)
        }

        api.registerAction(plugin, ACTION_OPEN) { settings ->
            val target = settings.string("target", "main").lowercase()
            OpenMenuAction(this, target)
        }

        api.registerCondition(plugin, CONDITION_MIN_PLAYTIME) { settings ->
            val requiredMillis = runCatching { parseDuration("time", settings.string("time", "1h")).inWholeMilliseconds }
                .getOrDefault(0L)
                .coerceAtLeast(0L)
            val period = Period.parse(settings.string("period", "all")) ?: Period.ALL
            val scope = parseScope(settings.string("scope", "network"))
            MinPlaytimeCondition(plugin, requiredMillis, period, scope)
        }
        api.registerCondition(plugin, CONDITION_IS_AFK) { IsAfkCondition(plugin) }

        api.registerCompleter(plugin, COMPLETER_PERIODS, Completer { Period.entries.map { it.key } })
        api.registerCompleter(plugin, COMPLETER_SCOPES, Completer { listOf("network", "server") })

        creditedActivator = api.registerActivator(plugin, ACTIVATOR_CREDITED, ActivatorType { settings ->
            val minSeconds = (settings.int("min-seconds") ?: settings.int("min_seconds", 0)).coerceAtLeast(0)
            ActivatorFilter { values ->
                val total = values["total_seconds"]?.toLongOrNull() ?: 0L
                total >= minSeconds
            }
        })
        afkActivator = api.registerActivator(plugin, ACTIVATOR_AFK_CHANGED, ActivatorType { settings ->
            val filter = settings.string("afk")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "any" }
            ActivatorFilter { values ->
                filter == null || values["afk"].equals(filter, ignoreCase = true)
            }
        })
    }

    /** The folder this plugin keeps its menus in, which XaliMenu reads as the namespace `xaliplaytime`. */
    val menuFolder: Path get() = plugin.dataPath.resolve("menus")

    /** Has XaliMenu read [menuFolder] (`xaliplaytime:playtime`, `xaliplaytime:top`, `xaliplaytime:servers`). */
    fun registerMenus(): String = api.registerMenuFolder(plugin, menuFolder.toFile())

    private fun idOf(name: String): String? = if (name in api.menus) name else api.menuId(plugin, ShippedMenus.current(name))

    private fun open(player: Player, name: String): Boolean {
        if (!plugin.config.data.menu.enabled || !player.isOnline) return false
        val id = idOf(name) ?: return false
        player.runTask(plugin) { api.open(player, id) }
        return true
    }

    /** Opens the main playtime menu for [player]; false if unavailable. */
    fun openMain(player: Player): Boolean = open(player, plugin.config.data.menu.main)

    /** Opens the top playtime leaderboard menu for [player]; false if unavailable. */
    fun openTop(player: Player): Boolean = open(player, plugin.config.data.menu.top)

    /** Opens the per-server breakdown menu for [player]; false if unavailable. */
    fun openServers(player: Player): Boolean = open(player, plugin.config.data.menu.servers)

    /** Writes missing shipped menus into [menuFolder]; leaves existing admin files untouched. */
    fun writeMenus(): List<String> = ShippedMenus.write(menuFolder, shippedMenus())

    /** Resets [name] (or all shipped menus when null) in [menuFolder], keeping previous files as `.conf.bak`. */
    fun resetMenus(name: String? = null): List<String> =
        ShippedMenus.write(menuFolder, shippedMenus().filterKeys { name == null || it == name }, replace = true)

    /** Fires the `xaliplaytime:credited` menu activator when active time is saved for an online player. */
    fun fireCreditedActivator(player: Player, creditedMillis: Long, totalMillis: Long) {
        if (!plugin.config.data.menu.enabled || !player.isOnline) return
        creditedActivator.fire(
            player,
            mapOf(
                "player" to player.name,
                "player_uuid" to player.uniqueId.toString(),
                "credited_seconds" to (creditedMillis / 1000L).toString(),
                "total_seconds" to (totalMillis / 1000L).toString(),
            ),
        )
    }

    /** Fires the `xaliplaytime:afk_changed` menu activator when an online player enters or leaves AFK state. */
    fun fireAfkActivator(player: Player, afk: Boolean) {
        if (!plugin.config.data.menu.enabled || !player.isOnline) return
        afkActivator.fire(
            player,
            mapOf(
                "player" to player.name,
                "player_uuid" to player.uniqueId.toString(),
                "afk" to afk.toString(),
            ),
        )
    }

    private class TopCatalog(
        private val plugin: XaliPlaytime,
        private val period: Period,
        private val scope: PlaytimeScope,
    ) : Catalog {
        override fun elements(ctx: MenuContext): List<Map<String, String>> =
            plugin.service.leaderboard(period, scope).map { ranked ->
                mapOf(
                    "position" to ranked.position.toString(),
                    "name" to ranked.name,
                    "uuid" to ranked.player.toString(),
                    "time" to plugin.service.words(ranked.activeMillis / 1000L),
                    "seconds" to (ranked.activeMillis / 1000L).toString(),
                )
            }
    }

    private class ServersCatalog(private val plugin: XaliPlaytime) : Catalog {
        override fun elements(ctx: MenuContext): List<Map<String, String>> {
            val uuid = ctx.player.uniqueId
            val service = plugin.service
            val read = service.offline.get(uuid)
            val session = service.tracker.session(uuid)
            val now = PlaytimeTracker.now()
            val here = service.serverName
            val raw = read?.value?.servers.orEmpty()
            val merged = raw.map { entry ->
                if (entry.server.equals(here, ignoreCase = true) && session != null) {
                    entry.copy(
                        activeMillis = entry.activeMillis + session.pending(now),
                        afkMillis = entry.afkMillis + session.pendingAfk(now),
                        connectedMillis = entry.connectedMillis + session.unsavedConnected(now),
                    )
                } else entry
            }.toMutableList()
            if (session != null && merged.none { it.server.equals(here, ignoreCase = true) }) {
                val active = session.serverEstimate(now)
                val afk = session.serverAfk(now)
                val connected = session.serverConnected(now)
                if (active > 0 || afk > 0 || connected > 0) {
                    merged.add(mc.xalitoria.playtime.paper.data.model.ServerBreakdown(here, active, connected, afk))
                }
            }
            return merged
                .filter { it.activeMillis > 0 || it.afkMillis > 0 || it.connectedMillis > 0 }
                .sortedWith(compareByDescending<mc.xalitoria.playtime.paper.data.model.ServerBreakdown> { it.activeMillis }.thenBy { it.server })
                .map { entry ->
                    mapOf(
                        "server" to service.displayNameOf(entry.server),
                        "server_id" to entry.server,
                        "active" to service.words(entry.activeMillis / 1000L),
                        "afk" to service.words(entry.afkMillis / 1000L),
                        "total" to service.words(entry.totalMillis / 1000L),
                        "active_seconds" to (entry.activeMillis / 1000L).toString(),
                        "afk_seconds" to (entry.afkMillis / 1000L).toString(),
                        "total_seconds" to (entry.totalMillis / 1000L).toString(),
                    )
                }
        }
    }

    private class OnlineCatalog(private val plugin: XaliPlaytime, private val includeAll: Boolean) : Catalog {
        override fun elements(ctx: MenuContext): List<Map<String, String>> {
            val viewer = ctx.player
            val service = plugin.service
            val now = PlaytimeTracker.now()
            return plugin.server.onlinePlayers
                .filter { target -> plugin.vanish.canSee(viewer, target) }
                .mapNotNull { target ->
                    val session = service.tracker.session(target.uniqueId) ?: return@mapNotNull null
                    val afkNow = session.isAfk(now)
                    if (!includeAll && afkNow) return@mapNotNull null
                    val active = session.estimate(now)
                    val afk = session.afk(now)
                    val total = active + afk
                    mapOf(
                        "name" to target.name,
                        "uuid" to target.uniqueId.toString(),
                        "active" to service.words(active / 1000L),
                        "afk" to service.words(afk / 1000L),
                        "total" to service.words(total / 1000L),
                        "is_afk" to if (afkNow) "yes" else "no",
                    )
                }
        }
    }

    private class OpenMenuAction(private val hook: MenuHook, private val target: String) : Action {
        override fun run(ctx: MenuContext) {
            when (target) {
                "top" -> hook.openTop(ctx.player)
                "servers" -> hook.openServers(ctx.player)
                else -> hook.openMain(ctx.player)
            }
        }
    }

    private class MinPlaytimeCondition(
        private val plugin: XaliPlaytime,
        private val requiredMillis: Long,
        private val period: Period,
        private val scope: PlaytimeScope,
    ) : Condition {
        override fun test(ctx: MenuContext): Boolean {
            val uuid = ctx.player.uniqueId
            val service = plugin.service
            val session = service.tracker.session(uuid)
            val now = PlaytimeTracker.now()
            val activeMillis = if (period == Period.ALL) {
                if (session != null) {
                    if (scope == PlaytimeScope.SERVER) session.serverEstimate(now) else session.estimate(now)
                } else {
                    val read = service.offline.get(uuid) ?: return false
                    val stats = if (scope == PlaytimeScope.SERVER) read.value?.server else read.value?.network
                    stats?.activeMillis ?: 0L
                }
            } else {
                val read = service.offline.get(uuid) ?: return false
                val stats = if (scope == PlaytimeScope.SERVER) read.value?.server else read.value?.network
                (stats?.of(period) ?: 0L) + (session?.pending(now) ?: 0L)
            }
            return activeMillis >= requiredMillis
        }
    }

    private class IsAfkCondition(private val plugin: XaliPlaytime) : Condition {
        override fun test(ctx: MenuContext): Boolean =
            plugin.service.tracker.session(ctx.player.uniqueId)?.isAfk(PlaytimeTracker.now()) == true
    }

    companion object {
        const val CATALOG_TOP = "xaliplaytime:top"
        const val CATALOG_SERVERS = "xaliplaytime:servers"
        const val CATALOG_ONLINE = "xaliplaytime:online"
        const val ACTION_OPEN = "xaliplaytime:open"
        const val CONDITION_MIN_PLAYTIME = "xaliplaytime:min_playtime"
        const val CONDITION_IS_AFK = "xaliplaytime:is_afk"
        const val COMPLETER_PERIODS = "xaliplaytime:periods"
        const val COMPLETER_SCOPES = "xaliplaytime:scopes"
        const val ACTIVATOR_CREDITED = "xaliplaytime:credited"
        const val ACTIVATOR_AFK_CHANGED = "xaliplaytime:afk_changed"

        private fun parseScope(raw: String?): PlaytimeScope =
            if (raw.equals("server", ignoreCase = true)) PlaytimeScope.SERVER else PlaytimeScope.NETWORK

        /** The shipped menus bundled inside the jar, keyed by name. */
        fun shippedMenus(): Map<String, String> = ShippedMenus.NAMES.associateWith { name ->
            MenuHook::class.java.getResourceAsStream("/menu/$name.conf")?.use { String(it.readAllBytes(), Charsets.UTF_8) }
                ?: error("the menu $name is not in the jar")
        }

        private val TOP_VALUES = mapOf(
            "position" to "1",
            "name" to "Notch",
            "uuid" to "069a79f4-44e9-4726-a5be-fca90e38aaf5",
            "time" to "12 hours, 30 minutes",
            "seconds" to "45000",
        )

        private val TOP_SETTINGS = mapOf("period" to "all", "scope" to "network")

        private val SERVERS_VALUES = mapOf(
            "server" to "Survival",
            "server_id" to "survival",
            "active" to "4 hours, 15 minutes",
            "afk" to "20 minutes",
            "total" to "4 hours, 35 minutes",
            "active_seconds" to "15300",
            "afk_seconds" to "1200",
            "total_seconds" to "16500",
        )

        private val ONLINE_VALUES = mapOf(
            "name" to "Alex",
            "uuid" to "069a79f4-44e9-4726-a5be-fca90e38aaf5",
            "active" to "2 hours, 10 minutes",
            "afk" to "5 minutes",
            "total" to "2 hours, 15 minutes",
            "is_afk" to "no",
        )

        private val ONLINE_SETTINGS = mapOf("include-all" to "false")
    }
}
