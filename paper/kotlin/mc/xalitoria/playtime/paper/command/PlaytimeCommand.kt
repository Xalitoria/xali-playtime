package mc.xalitoria.playtime.paper.command

import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.ArgumentBuilder
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.xalitoria.playtime.storage.PlaytimeStorage
import com.xalitoria.util.paper.CommandResult
import com.xalitoria.util.paper.runTask
import com.xalitoria.util.paper.suggestMatching
import com.xalitoria.util.kotlin.parseDuration
import com.xalitoria.util.strings.PageMeta
import com.xalitoria.util.strings.Pager
import com.xalitoria.util.message.fail
import com.xalitoria.util.message.pass
import com.xalitoria.util.message.send
import com.xalitoria.util.message.warn
import com.xalitoria.util.time.Period
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands.argument
import io.papermc.paper.command.brigadier.Commands.literal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import mc.xalitoria.playtime.paper.PlaytimeRuntime
import mc.xalitoria.playtime.paper.data.config.MessageConfig.Info.Values
import mc.xalitoria.playtime.paper.data.config.MessageConfig.Top.Context
import mc.xalitoria.playtime.paper.data.constants.Permissions
import mc.xalitoria.playtime.paper.data.db.repository.PlaytimeRepository
import mc.xalitoria.playtime.paper.data.model.Profile
import mc.xalitoria.playtime.paper.data.model.ScopedStats
import mc.xalitoria.playtime.paper.data.model.Stats
import mc.xalitoria.playtime.paper.external.ShippedMenus
import mc.xalitoria.playtime.paper.tracking.PlaytimeTracker
import net.xalitoria.playtime.PlaytimeScope
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.entity.Player
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/**
 * `/xaliplaytime`, also `/playtime`: how long a player has played, per-server breakdowns, leaderboards, XaliMenu
 * integration, JSON export, offline EssentialsX bulk import, and admin tools. Everything that reads the database
 * runs off the region thread and answers when it has the result.
 */
class PlaytimeCommand(private val runtime: PlaytimeRuntime) {
    val label = "xaliplaytime"
    val aliases = ["playtime", "xplaytime", "ptime", "xptime"]
    val description = "Play time: how long you have really played, and who played the most"

    private companion object {
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    }

    private val msg get() = runtime.messages
    private val service get() = runtime.service
    private val filler get() = service.filler()

    private fun <T : ArgumentBuilder<CommandSourceStack, T>> T.executor(
        block: CommandContext<CommandSourceStack>.(CommandSender) -> Unit,
    ): T = executes { context ->
        val sender = context.source.sender
        try {
            context.block(sender)
        } catch (e: Exception) {
            runtime.log.fail("Failed to run a command of ${sender.name}", e)
            sender fail msg.commands.unexpectedError
        }
        CommandResult.PASS()
    }

    fun builder(): LiteralArgumentBuilder<CommandSourceStack> = literal(label)
        .requires { it.sender.hasPermission(Permissions.USE) }
        .executor { sender ->
            if (sender is Player && runtime.config.data.menu.openOnRoot && runtime.menu?.openMain(sender) == true) return@executor
            self(sender)
        }
        .then(literal("help").executor { sendLine(it, msg.help.render(filler, label, it.hasPermission(Permissions.ADMIN))) })
        .then(literal("info")
            .executor { self(it) }
            .then(playerArgument()
                .requires { it.sender.hasPermission(Permissions.OTHERS) }
                .executor { info(it, getArgument("player", String::class.java)) }
            )
        )
        .then(literal("servers")
            .executor { if (it is Player) servers(it, it.name) else it fail msg.commands.playerOnly }
            .then(playerArgument()
                .requires { it.sender.hasPermission(Permissions.OTHERS) }
                .executor { servers(it, getArgument("player", String::class.java)) }
            )
        )
        .then(literal("top")
            .executor { top(it, PlaytimeScope.NETWORK, Period.ALL, 1) }
            .then(scopedTop("server", PlaytimeScope.SERVER))
            .then(scopedTop("network", PlaytimeScope.NETWORK))
            .then(period()
                .executor { sender ->
                    val asPage = getArgument("period", String::class.java).toIntOrNull()?.takeIf { it >= 1 }
                    if (asPage != null) top(sender, PlaytimeScope.NETWORK, Period.ALL, asPage)
                    else top(sender, PlaytimeScope.NETWORK, periodOf(this), 1)
                }
                .then(page().executor { top(it, PlaytimeScope.NETWORK, periodOf(this), getArgument("page", Int::class.java)) })
            )
        )
        .then(literal("menu")
            .executor { openMenu(it, "main") }
            .then(literal("top").executor { openMenu(it, "top") })
            .then(literal("servers").executor { openMenu(it, "servers") })
        )
        .then(admin())

    private fun scopedTop(name: String, scope: PlaytimeScope): LiteralArgumentBuilder<CommandSourceStack> =
        literal(name)
            .executor { top(it, scope, Period.ALL, 1) }
            .then(period()
                .executor { sender ->
                    val asPage = getArgument("period", String::class.java).toIntOrNull()?.takeIf { it >= 1 }
                    if (asPage != null) top(sender, scope, Period.ALL, asPage)
                    else top(sender, scope, periodOf(this), 1)
                }
                .then(page().executor { top(it, scope, periodOf(this), getArgument("page", Int::class.java)) })
            )

    private fun admin(): LiteralArgumentBuilder<CommandSourceStack> = literal("admin")
        .requires { it.sender.hasPermission(Permissions.ADMIN) }
        .executor { sendLine(it, msg.help.render(filler, label, true)) }
        .then(literal("save").executor { sender ->
            async(sender) {
                val result = service.saveAllDetailed()
                if (result.failed == 0) sender pass msg.admin.saved(filler, result.saved)
                else sender warn "${msg.admin.saved(filler, result.saved)} (${result.failed} failed; check console)"
            }
        })
        .then(literal("reload").executor { sender ->
            runtime.scope.launch {
                try {
                    runtime.reload()
                    sender pass msg.commands.reload
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    runtime.log.fail("Failed to reload the configuration", e)
                    sender fail msg.commands.reloadFailed(filler, e.message ?: e.javaClass.simpleName)
                }
            }
        })
        .then(change("add") { sender, profile, millis -> give(sender, profile, millis) })
        .then(change("remove") { sender, profile, millis -> give(sender, profile, -millis) })
        .then(change("set") { sender, profile, millis ->
            val changed = service.set(profile, millis)
            sender pass msg.admin.set(filler, profile.name, words(millis), words(changed.activeMillis))
        })
        .then(literal("reset")
            .then(playerArgument()
                .executor { sender ->
                    console(sender) {
                        withProfile(sender, getArgument("player", String::class.java)) {
                            service.reset(it)
                            sender pass msg.admin.reset(filler, it.name)
                        }
                    }
                }
            )
        )
        .then(literal("purge-server")
            .executor { console(it) { purgeServer(it, false) } }
            .then(literal("confirm").executor { console(it) { purgeServer(it, true) } })
        )
        .then(literal("purge")
            .then(playerArgument()
                .executor { sender ->
                    withProfile(sender, getArgument("player", String::class.java)) {
                        if (service.purge(it)) sender pass msg.admin.purged(filler, it.name)
                        else sender fail msg.admin.notInDatabase(filler, it.name)
                    }
                }
            )
        )
        .then(literal("purge-inactive")
            .then(argument("days", IntegerArgumentType.integer(1))
                .executor { purgeInactive(it, getArgument("days", Int::class.java), false) }
                .then(literal("confirm").executor { purgeInactive(it, getArgument("days", Int::class.java), true) })
            )
        )
        .then(literal("export")
            .executor { export(it, null) }
            .then(argument("filename", StringArgumentType.word()).executor { export(it, getArgument("filename", String::class.java)) })
        )
        .then(literal("import-essentials")
            .executor { console(it) { importEssentials(it, false) } }
            .then(literal("confirm").executor { console(it) { importEssentials(it, true) } })
        )
        .then(literal("menus")
            .then(literal("reset")
                .executor { resetMenus(it, null) }
                .then(argument("menu", StringArgumentType.word())
                    .suggests { _, builder -> builder.suggestMatching(ShippedMenus.NAMES) }
                    .executor { resetMenus(it, getArgument("menu", String::class.java)) }
                )
            )
        )
        .then(literal("debug").executor { it send msg.commands.debug.get(runtime.toggleDebug()) })

    /** `admin <name> <player> <time>`: the time is the rest of the line, so that it can have spaces (`1h 30m`). */
    private fun change(name: String, block: suspend (CommandSender, Profile, Long) -> Unit): LiteralArgumentBuilder<CommandSourceStack> =
        literal(name)
            .then(playerArgument()
                .then(argument("time", StringArgumentType.greedyString())
                    .executor { sender ->
                        val text = getArgument("time", String::class.java)
                        val millis = try {
                            parseDuration("time", text).inWholeMilliseconds.also { require(it in 1L..PlaytimeRepository.MAX_PLAYTIME_MILLIS) }
                        } catch (_: Exception) {
                            return@executor sender fail msg.admin.invalidTime(filler, text)
                        }
                        withProfile(sender, getArgument("player", String::class.java)) { block(sender, it, millis) }
                    }
                )
            )

    // --- Arguments ------------------------------------------------------------------------------------------

    private fun playerArgument(): RequiredArgumentBuilder<CommandSourceStack, String> =
        argument("player", StringArgumentType.word()).suggests { ctx, builder ->
            builder.suggestMatching(runtime.bukkitServer.onlinePlayers
                .filter { runtime.vanish.canSee(ctx.source.sender, it) }
                .map { it.name })
        }

    private fun period(): RequiredArgumentBuilder<CommandSourceStack, String> =
        argument("period", StringArgumentType.word()).suggests { _, builder ->
            builder.suggestMatching(Period.entries.map { it.key })
        }

    private fun page(): RequiredArgumentBuilder<CommandSourceStack, Int> =
        argument("page", IntegerArgumentType.integer(1))

    private fun periodOf(context: CommandContext<CommandSourceStack>): Period =
        Period.parse(context.getArgument("period", String::class.java)) ?: Period.ALL

    /** Runs [block] off the region thread, and reports what goes wrong to [sender]. */
    private fun async(sender: CommandSender, block: suspend () -> Unit) {
        runtime.scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runtime.log.fail("Failed to run a command of ${sender.name}", e)
                sender fail msg.commands.unexpectedError
            }
        }
    }

    /** Runs [block] only for the console: what it does can't be undone, and a player (or a command block) is told so. */
    private fun console(sender: CommandSender, block: () -> Unit) {
        if (sender is ConsoleCommandSender) block() else sender fail msg.admin.consoleOnly
    }

    private fun self(sender: CommandSender) {
        if (sender is Player) info(sender, sender.name) else sender fail msg.commands.playerOnly
    }

    private fun openMenu(sender: CommandSender, target: String) {
        if (sender !is Player) return sender fail msg.commands.playerOnly
        val opened = when (target) {
            "top"     -> runtime.menu?.openTop(sender) == true
            "servers" -> runtime.menu?.openServers(sender) == true
            else      -> runtime.menu?.openMain(sender) == true
        }
        if (!opened) sender fail msg.commands.menuUnavailable
    }

    /** Snapshots online players hidden from [sender] on the calling thread (Folia-safe before entering async coroutines). */
    private fun hiddenOnlineFrom(sender: CommandSender): Set<UUID> =
        runtime.bukkitServer.onlinePlayers.filterNot { runtime.vanish.canSee(sender, it) }.mapTo(HashSet()) { it.uniqueId }

    // --- What a player sees ---------------------------------------------------------------------------------

    private fun sendLine(sender: CommandSender, text: String) {
        if (text.isNotBlank()) sender send text
    }

    private fun date(millis: Long): String = TIME.withZone(service.clock.zone).format(Instant.ofEpochMilli(millis))

    private fun infoValues(
        stats: Stats,
        scoped: ScopedStats,
        position: Int,
        serverPosition: Int,
        networkPosition: Int,
        serverDisplay: String,
        serverId: String,
        serverCount: Int,
        command: String,
    ): Values = Values(
        player = scoped.network.name,
        server = serverDisplay,
        serverId = serverId,
        active = words(stats.activeMillis),
        afk = words(stats.afkMillis),
        total = words(stats.totalMillis),
        connected = words(stats.connectedMillis),
        day = words(stats.activeTodayMillis),
        week = words(stats.activeWeekMillis),
        month = words(stats.activeMonthMillis),
        year = words(stats.activeYearMillis),
        rollingDay = words(stats.of(ROLLING_DAY)),
        rollingWeek = words(stats.of(ROLLING_WEEK)),
        rollingMonth = words(stats.of(ROLLING_MONTH)),
        rollingYear = words(stats.of(ROLLING_YEAR)),
        afkDay = words(stats.afkOf(DAY)),
        afkWeek = words(stats.afkOf(WEEK)),
        afkMonth = words(stats.afkOf(MONTH)),
        afkYear = words(stats.afkOf(YEAR)),
        position = position,
        joins = scoped.network.joins,
        firstSeen = date(scoped.network.firstSeen),
        lastSeen = date(scoped.network.lastSeen),
        servers = serverCount,
        serverActive = words(scoped.server.activeMillis),
        serverAfk = words(scoped.server.afkMillis),
        serverTotal = words(scoped.server.totalMillis),
        serverConnected = words(scoped.server.connectedMillis),
        serverPosition = serverPosition,
        networkActive = words(scoped.network.activeMillis),
        networkAfk = words(scoped.network.afkMillis),
        networkTotal = words(scoped.network.totalMillis),
        networkConnected = words(scoped.network.connectedMillis),
        networkPosition = networkPosition,
        label = label,
        command = command,
    )

    private fun info(sender: CommandSender, name: String) {
        val hidden = hiddenOnlineFrom(sender)
        async(sender) {
            val profile = PlaytimeRepository.byName(name)
                ?: return@async sender fail msg.commands.playerNotFound(filler, name)
            val visibleLive = profile.uuid !in hidden
            val scoped = service.scopedStats(profile.uuid, includeLive = visibleLive) ?: run {
                msg.info.notPlayed(filler, profile.name, label).takeIf { it.isNotBlank() }?.let { sender fail it }
                return@async
            }
            val net = scoped.network
            val f = filler
            val serverCount = scoped.servers.count { it.activeMillis > 0 || it.afkMillis > 0 || it.connectedMillis > 0 }
            val serverPos = service.positionOf(profile.uuid, Period.ALL, PlaytimeScope.SERVER)
            val netPos = service.positionOf(profile.uuid, Period.ALL, PlaytimeScope.NETWORK)
            val command = "$label info ${net.name}"
            val netValues = infoValues(net, scoped, netPos, serverPos, netPos, service.serverDisplayName, PlaytimeStorage.server, serverCount, command)
            sendLine(sender, msg.info.header(f, netValues))
            if (service.isProxyMode) {
                val localValues = infoValues(scoped.server, scoped, serverPos, serverPos, netPos, service.serverDisplayName, PlaytimeStorage.server, serverCount, command)
                sendLine(sender, msg.info.serverTitle(f, localValues))
                sendLine(sender, msg.info.summary(f, localValues))
                sendLine(sender, msg.info.periods(f, localValues))
                if (serverPos > 0) sendLine(sender, msg.info.position(f, localValues))
                sendLine(sender, msg.info.networkTitle(f, netValues))
                sendLine(sender, msg.info.summary(f, netValues))
                sendLine(sender, msg.info.periods(f, netValues))
                if (netPos > 0) sendLine(sender, msg.info.position(f, netValues))
            } else {
                sendLine(sender, msg.info.summary(f, netValues))
                sendLine(sender, msg.info.periods(f, netValues))
                if (netPos > 0) sendLine(sender, msg.info.position(f, netValues))
            }
            sendLine(sender, msg.info.details(f, netValues))
            if (visibleLive && service.tracker.session(profile.uuid)?.isAfk(PlaytimeTracker.now()) == true) {
                sendLine(sender, msg.info.afkNow(f, netValues))
            }
            sendLine(sender, msg.info.footer(f, netValues))
        }
    }

    private fun servers(sender: CommandSender, name: String) {
        val hidden = hiddenOnlineFrom(sender)
        async(sender) {
            val profile = PlaytimeRepository.byName(name)
                ?: return@async sender fail msg.commands.playerNotFound(filler, name)
            val scoped = service.scopedStats(profile.uuid, includeLive = profile.uuid !in hidden) ?: run {
                msg.info.notPlayed(filler, profile.name, label).takeIf { it.isNotBlank() }?.let { sender fail it }
                return@async
            }
            val f = filler
            val nonZero = scoped.servers.filter { it.activeMillis > 0 || it.afkMillis > 0 || it.connectedMillis > 0 }
            val serverPos = service.positionOf(profile.uuid, Period.ALL, PlaytimeScope.SERVER)
            val netPos = service.positionOf(profile.uuid, Period.ALL, PlaytimeScope.NETWORK)
            val netValues = infoValues(
                scoped.network, scoped, netPos, serverPos, netPos,
                service.serverDisplayName, PlaytimeStorage.server, nonZero.size, "$label servers ${scoped.network.name}",
            )
            sendLine(sender, msg.servers.header(f, netValues))
            if (nonZero.isEmpty()) {
                sendLine(sender, msg.servers.empty(f, netValues))
            } else {
                for (entry in nonZero) {
                    val entryValues = netValues.copy(
                        server = service.displayNameOf(entry.server),
                        serverId = entry.server,
                        active = words(entry.activeMillis),
                        afk = words(entry.afkMillis),
                        total = words(entry.totalMillis),
                        connected = words(entry.connectedMillis),
                    )
                    sendLine(sender, msg.info.serverTitle(f, entryValues))
                    sendLine(sender, msg.info.summary(f, entryValues))
                }
                sendLine(sender, msg.info.networkTitle(f, netValues))
                sendLine(sender, msg.info.summary(f, netValues))
            }
            sendLine(sender, msg.servers.footer(f, netValues))
        }
    }

    private fun top(sender: CommandSender, scope: PlaytimeScope, period: Period, page: Int) {
        val board = service.leaderboard(period, scope)
        val pager = Pager(perPage = runtime.config.data.leaderboard.perPage, currentPage = page, elements = board.toTypedArray())
        pager.currentPage = page.coerceIn(1, pager.totalPages)
        val f = filler
        val scopeKey = scope.name.lowercase(Locale.ROOT)
        // The words the command takes, which the heading's `{scope}` and `{period}` (in the language) are not.
        val context = Context(
            page = PageMeta.of(pager),
            scope = when {
                scope == PlaytimeScope.SERVER -> msg.top.scopes.server(f, service.serverDisplayName)
                service.isProxyMode           -> msg.top.scopes.network
                else                          -> msg.top.scopes.default
            },
            scopeKey = scopeKey,
            period = msg.periods.of(period),
            periodKey = period.key,
            server = service.serverDisplayName,
            serverId = PlaytimeStorage.server,
            label = label,
            command = "$label top $scopeKey ${period.key}",
        )
        sendLine(sender, msg.top.header(f, context))
        if (board.isEmpty()) sendLine(sender, msg.top.empty(f, context))
        else for (entry in pager.getPage()) sendLine(sender, msg.top.entry(f, entry.position, entry.name, words(entry.activeMillis), context))
        if (sender is Player) board.firstOrNull { it.player == sender.uniqueId }?.let { mine ->
            sendLine(sender, msg.top.yours(f, mine.position, mine.name, words(mine.activeMillis), context))
        }
        sendLine(sender, msg.top.footer(f, context))
    }

    private fun words(millis: Long): String = service.words(millis / 1000L)

    // --- What an admin changes ------------------------------------------------------------------------------

    /** Finds the player [name] in the database off the region thread and runs [block] with them; says so if they are not there. */
    private fun withProfile(sender: CommandSender, name: String, block: suspend (Profile) -> Unit) = async(sender) {
        val profile = PlaytimeRepository.byName(name)
        if (profile == null) sender fail msg.commands.playerNotFound(filler, name) else block(profile)
    }

    private suspend fun give(sender: CommandSender, profile: Profile, delta: Long) {
        val changed = service.give(profile, delta)
        val total = words(changed.activeMillis)
        when {
            delta >= 0                -> sender pass msg.admin.added(filler, profile.name, words(delta), total)
            -changed.applied < -delta -> sender warn msg.admin.removedLess(filler, profile.name, words(-changed.applied), total)
            else                      -> sender pass msg.admin.removed(filler, profile.name, words(-delta), total)
        }
    }

    private fun purgeServer(sender: CommandSender, confirmed: Boolean) = async(sender) {
        val server = PlaytimeStorage.server
        if (!confirmed) return@async sender warn msg.admin.purgeServerAsk(filler, server, label)
        val count = service.purgeServer()
        if (count == 0) sender fail msg.admin.purgeServerNothing(filler, server)
        else sender pass msg.admin.purgeServerDone(filler, count, server)
    }

    private fun purgeInactive(sender: CommandSender, days: Int, confirmed: Boolean) = async(sender) {
        val count = service.purgeInactive(days, confirmed)
        if (confirmed) sender pass msg.admin.purgeInactiveDone(filler, count, days)
        else sender warn msg.admin.purgeInactiveAsk(filler, count, days, label)
    }

    private fun export(sender: CommandSender, filename: String?) = async(sender) {
        val outcome = try {
            service.exportJson(filename)
        } catch (_: IllegalArgumentException) {
            return@async sender fail msg.admin.exportInvalidFilename(filler, filename.orEmpty())
        }
        val relative = runCatching { runtime.dataDirectory.relativize(outcome.file).toString() }.getOrDefault(outcome.file.fileName.toString())
        sender pass msg.admin.exported(filler, outcome.players, relative)
    }

    private fun importEssentials(sender: CommandSender, confirmed: Boolean) = async(sender) {
        val result = service.importEssentials(apply = confirmed)
        val server = service.serverDisplayName
        when {
            result.imported == 0 -> sender warn msg.admin.importEssentialsNothing(filler, server)
            confirmed            -> sender pass msg.admin.importEssentialsDone(filler, result.imported, result.skipped, words(result.totalMillis), server)
            else                 -> sender warn msg.admin.importEssentialsAsk(filler, result.imported, words(result.totalMillis), server, label)
        }
    }

    private fun resetMenus(sender: CommandSender, name: String?) {
        val hook = runtime.menu
        if (hook == null || !runtime.config.data.menu.enabled) return sender fail msg.admin.menusUnavailable
        val normalized = name?.lowercase()
        if (normalized != null && normalized !in ShippedMenus.NAMES) {
            return sender fail msg.admin.menusUnknown(filler, name, ShippedMenus.NAMES.joinToString())
        }
        val written = hook.resetMenus(normalized)
        runtime.plugin?.runTask { hook.registerMenus() } ?: hook.registerMenus()
        if (written.isEmpty()) sender pass msg.admin.menusUpToDate
        else sender pass msg.admin.menusReset(filler, written.joinToString())
    }
}
