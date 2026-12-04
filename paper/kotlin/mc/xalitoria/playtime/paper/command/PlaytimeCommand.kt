package mc.xalitoria.playtime.paper.command

import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.xalitoria.playtime.storage.PlaytimeStorage
import com.xalitoria.util.bukkit.CommandResult
import com.xalitoria.util.bukkit.runTask
import com.xalitoria.util.bukkit.suggestMatching
import com.xalitoria.util.kotlin.parseDuration
import com.xalitoria.util.message.PageMeta
import com.xalitoria.util.message.Pager
import com.xalitoria.util.message.fail
import com.xalitoria.util.message.pass
import com.xalitoria.util.message.send
import com.xalitoria.util.message.warn
import com.xalitoria.util.time.Period
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import kotlinx.coroutines.launch
import mc.xalitoria.playtime.paper.PlaytimeRuntime
import mc.xalitoria.playtime.paper.data.config.MessageConfig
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

/**
 * `/xaliplaytime`, also `/playtime`: how long a player has played, per-server breakdowns, leaderboards, XaliMenu
 * integration, JSON export, offline EssentialsX bulk import, and admin tools. Everything that reads the database
 * runs off the region thread and answers when it has the result.
 */
class PlaytimeCommand(private val runtime: PlaytimeRuntime) {
    val label = "xaliplaytime"
    val aliases = listOf("playtime", "xplaytime", "ptime", "xptime")
    val description = "Play time: how long you have really played, and who played the most"

    private companion object {
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    }

    private val msg get() = runtime.messages
    private val service get() = runtime.service
    private val filler get() = service.filler()

    fun builder(): LiteralArgumentBuilder<CommandSourceStack> = Commands.literal(label)
        .requires { it.sender.hasPermission(Permissions.USE) }
        .executes { run(it) { sender -> root(sender) } }
        .then(Commands.literal("help").executes { run(it) { sender -> sendLine(sender, msg.help.render(filler, label, sender.hasPermission(Permissions.ADMIN))) } })
        .then(Commands.literal("info")
            .executes { run(it) { sender -> self(sender) } }
            .then(playerArgument()
                .requires { it.sender.hasPermission(Permissions.OTHERS) }
                .executes { run(it) { sender -> info(sender, it.getArgument("player", String::class.java)) } })
        )
        .then(Commands.literal("servers")
            .executes { run(it) { sender -> selfServers(sender) } }
            .then(playerArgument()
                .requires { it.sender.hasPermission(Permissions.OTHERS) }
                .executes { run(it) { sender -> servers(sender, it.getArgument("player", String::class.java)) } })
        )
        .then(Commands.literal("top")
            .executes { run(it) { sender -> top(sender, PlaytimeScope.NETWORK, Period.ALL, 1) } }
            .then(scopedTop("server", PlaytimeScope.SERVER))
            .then(scopedTop("network", PlaytimeScope.NETWORK))
            .then(period()
                .executes { run(it) { sender ->
                    val raw = it.getArgument("period", String::class.java)
                    val asPage = raw.toIntOrNull()?.takeIf { n -> n >= 1 }
                    if (asPage != null) top(sender, PlaytimeScope.NETWORK, Period.ALL, asPage)
                    else top(sender, PlaytimeScope.NETWORK, periodOf(it), 1)
                } }
                .then(page().executes { run(it) { sender -> top(sender, PlaytimeScope.NETWORK, periodOf(it), it.getArgument("page", Int::class.java)) } })
            )
        )
        .then(Commands.literal("menu")
            .executes { run(it) { sender -> openMenu(sender, "main") } }
            .then(Commands.literal("top").executes { run(it) { sender -> openMenu(sender, "top") } })
            .then(Commands.literal("servers").executes { run(it) { sender -> openMenu(sender, "servers") } })
        )
        .then(admin())

    private fun scopedTop(name: String, scope: PlaytimeScope): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal(name)
            .executes { run(it) { sender -> top(sender, scope, Period.ALL, 1) } }
            .then(period()
                .executes { run(it) { sender ->
                    val raw = it.getArgument("period", String::class.java)
                    val asPage = raw.toIntOrNull()?.takeIf { n -> n >= 1 }
                    if (asPage != null) top(sender, scope, Period.ALL, asPage)
                    else top(sender, scope, periodOf(it), 1)
                } }
                .then(page().executes { run(it) { sender -> top(sender, scope, periodOf(it), it.getArgument("page", Int::class.java)) } })
            )

    private fun admin(): LiteralArgumentBuilder<CommandSourceStack> = Commands.literal("admin")
        .requires { it.sender.hasPermission(Permissions.ADMIN) }
        .executes { run(it) { sender -> sendLine(sender, msg.help.render(filler, label, true)) } }
        .then(Commands.literal("save").executes {
            run(it) { sender ->
                async(sender) {
                    val result = service.saveAllDetailed()
                    if (result.failed == 0) sender pass msg.admin.saved(filler, result.saved)
                    else sender warn "${msg.admin.saved(filler, result.saved)} (${result.failed} failed; check console)"
                }
            }
        })
        .then(Commands.literal("reload").executes { run(it) { sender -> reload(sender) } })
        .then(change("add") { sender, profile, millis -> give(sender, profile, millis) })
        .then(change("remove") { sender, profile, millis -> give(sender, profile, -millis) })
        .then(change("set") { sender, profile, millis -> set(sender, profile, millis) })
        .then(Commands.literal("reset").then(playerArgument().executes { run(it) { sender -> console(sender) { reset(sender, it.getArgument("player", String::class.java)) } } }))
        .then(Commands.literal("purge-server")
            .executes { run(it) { sender -> console(sender) { purgeServer(sender, false) } } }
            .then(Commands.literal("confirm").executes { run(it) { sender -> console(sender) { purgeServer(sender, true) } } })
        )
        .then(Commands.literal("purge").then(playerArgument().executes { run(it) { sender -> purge(sender, it.getArgument("player", String::class.java)) } }))
        .then(Commands.literal("purge-inactive").then(
            Commands.argument("days", IntegerArgumentType.integer(1))
                .executes { run(it) { sender -> purgeInactive(sender, it.getArgument("days", Int::class.java), false) } }
                .then(Commands.literal("confirm").executes { run(it) { sender -> purgeInactive(sender, it.getArgument("days", Int::class.java), true) } })
        ))
        .then(Commands.literal("export")
            .executes { run(it) { sender -> export(sender, null) } }
            .then(Commands.argument("filename", StringArgumentType.word())
                .executes { run(it) { sender -> export(sender, it.getArgument("filename", String::class.java)) } })
        )
        .then(Commands.literal("import-essentials")
            .executes { run(it) { sender -> console(sender) { importEssentials(sender, false) } } }
            .then(Commands.literal("confirm").executes { run(it) { sender -> console(sender) { importEssentials(sender, true) } } })
        )
        .then(Commands.literal("menus").then(
            Commands.literal("reset")
                .executes { run(it) { sender -> resetMenus(sender, null) } }
                .then(Commands.argument("menu", StringArgumentType.word())
                    .suggests { _, builder -> builder.suggestMatching(ShippedMenus.NAMES) }
                    .executes { run(it) { sender -> resetMenus(sender, it.getArgument("menu", String::class.java)) } })
        ))
        .then(Commands.literal("debug").executes {
            run(it) { sender -> sender send msg.commands.debug.get(runtime.toggleDebug()) }
        })

    /** `admin <name> <player> <time>`: the time is the rest of the line, so that it can have spaces (`1h 30m`). */
    private fun change(name: String, block: suspend (CommandSender, Profile, Long) -> Unit): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal(name).then(playerArgument().then(
            Commands.argument("time", StringArgumentType.greedyString()).executes { context ->
                run(context) { sender ->
                    val text = context.getArgument("time", String::class.java)
                    val millis = try {
                        parseDuration("time", text).inWholeMilliseconds.also { require(it > 0) }
                    } catch (_: Exception) {
                        return@run sender fail msg.admin.invalidTime(filler, text)
                    }
                    withProfile(sender, context.getArgument("player", String::class.java)) { block(sender, it, millis) }
                }
            }
        ))

    // --- Arguments ------------------------------------------------------------------------------------------

    private fun playerArgument(): RequiredArgumentBuilder<CommandSourceStack, String> =
        Commands.argument("player", StringArgumentType.word()).suggests { ctx, builder ->
            val sender = ctx.source.sender
            val visible = runtime.bukkitServer.onlinePlayers
                .filter { runtime.vanish.canSee(sender, it) }
                .map { it.name }
            builder.suggestMatching(visible)
        }

    private fun period(): RequiredArgumentBuilder<CommandSourceStack, String> =
        Commands.argument("period", StringArgumentType.word()).suggests { _, builder ->
            builder.suggestMatching(Period.entries.map { it.key })
        }

    private fun page(): RequiredArgumentBuilder<CommandSourceStack, Int> =
        Commands.argument("page", IntegerArgumentType.integer(1))

    private fun periodOf(context: CommandContext<CommandSourceStack>): Period =
        Period.parse(context.getArgument("period", String::class.java)) ?: Period.ALL

    /** Runs [block] for the sender of [context], and tells them if it goes wrong; Brigadier is told it went well either way. */
    private fun run(context: CommandContext<CommandSourceStack>, block: (CommandSender) -> Unit): Int {
        val sender = context.source.sender
        try {
            block(sender)
        } catch (e: Exception) {
            runtime.log.fail("Failed to run a command of ${sender.name}", e)
            sender fail msg.commands.unexpectedError
        }
        return CommandResult.PASS()
    }

    /** Runs [block] off the region thread, and reports what goes wrong to [sender]. */
    private fun async(sender: CommandSender, block: suspend () -> Unit) {
        runtime.scope.launch {
            try {
                block()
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

    private fun root(sender: CommandSender) {
        if (sender is Player && runtime.config.data.menu.openOnRoot && runtime.menu?.openMain(sender) == true) return
        self(sender)
    }

    private fun self(sender: CommandSender) {
        if (sender is Player) info(sender, sender.name) else sender fail msg.commands.playerOnly
    }

    private fun selfServers(sender: CommandSender) {
        if (sender is Player) servers(sender, sender.name) else sender fail msg.commands.playerOnly
    }

    private fun openMenu(sender: CommandSender, target: String) {
        if (sender !is Player) return sender fail msg.commands.playerOnly
        val opened = when (target) {
            "top" -> runtime.menu?.openTop(sender) == true
            "servers" -> runtime.menu?.openServers(sender) == true
            else -> runtime.menu?.openMain(sender) == true
        }
        if (!opened) sender fail msg.commands.menuUnavailable
    }

    /** Snapshots online players hidden from [sender] on the calling thread (Folia-safe before entering async coroutines). */
    private fun hiddenOnlineFrom(sender: CommandSender): Set<java.util.UUID> {
        val hidden = HashSet<java.util.UUID>()
        for (online in runtime.bukkitServer.onlinePlayers) {
            if (!runtime.vanish.canSee(sender, online)) hidden.add(online.uniqueId)
        }
        return hidden
    }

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
    ): MessageConfig.Info.Values = MessageConfig.Info.Values(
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
        rollingDay = words(stats.of(Period.ROLLING_DAY)),
        rollingWeek = words(stats.of(Period.ROLLING_WEEK)),
        rollingMonth = words(stats.of(Period.ROLLING_MONTH)),
        rollingYear = words(stats.of(Period.ROLLING_YEAR)),
        afkDay = words(stats.afkOf(Period.DAY)),
        afkWeek = words(stats.afkOf(Period.WEEK)),
        afkMonth = words(stats.afkOf(Period.MONTH)),
        afkYear = words(stats.afkOf(Period.YEAR)),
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
            if (profile == null) {
                sender fail msg.commands.playerNotFound(filler, name)
                return@async
            }
            val visibleLive = profile.uuid !in hidden
            val scoped = service.scopedStats(profile.uuid, includeLive = visibleLive)
            if (scoped == null) {
                val notPlayed = msg.info.notPlayed(filler, profile.name, label)
                if (notPlayed.isNotBlank()) sender fail notPlayed
                return@async
            }
            val net = scoped.network
            val local = scoped.server
            val f = filler
            val serverCount = scoped.servers.count { it.activeMillis > 0 || it.afkMillis > 0 || it.connectedMillis > 0 }
            val serverPos = service.positionOf(profile.uuid, Period.ALL, PlaytimeScope.SERVER)
            val netPos = service.positionOf(profile.uuid, Period.ALL, PlaytimeScope.NETWORK)
            val command = "$label info ${net.name}"
            val netValues = infoValues(net, scoped, netPos, serverPos, netPos, service.serverDisplayName, PlaytimeStorage.server, serverCount, command)
            sendLine(sender, msg.info.header(f, netValues))
            if (service.isProxyMode) {
                val localValues = infoValues(local, scoped, serverPos, serverPos, netPos, service.serverDisplayName, PlaytimeStorage.server, serverCount, command)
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
            if (profile == null) {
                sender fail msg.commands.playerNotFound(filler, name)
                return@async
            }
            val visibleLive = profile.uuid !in hidden
            val scoped = service.scopedStats(profile.uuid, includeLive = visibleLive)
            if (scoped == null) {
                val notPlayed = msg.info.notPlayed(filler, profile.name, label)
                if (notPlayed.isNotBlank()) sender fail notPlayed
                return@async
            }
            val f = filler
            val nonZero = scoped.servers.filter { it.activeMillis > 0 || it.afkMillis > 0 || it.connectedMillis > 0 }
            val serverPos = service.positionOf(profile.uuid, Period.ALL, PlaytimeScope.SERVER)
            val netPos = service.positionOf(profile.uuid, Period.ALL, PlaytimeScope.NETWORK)
            val command = "$label servers ${scoped.network.name}"
            val netValues = infoValues(scoped.network, scoped, netPos, serverPos, netPos, service.serverDisplayName, PlaytimeStorage.server, nonZero.size, command)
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
        val perPage = runtime.config.data.leaderboard.perPage
        val pager = Pager(perPage = perPage, currentPage = page, elements = board.toTypedArray())
        pager.currentPage = page.coerceIn(1, pager.totalPages)
        val f = filler
        val periodName = msg.periods.of(period)
        val scopeText = when {
            scope == PlaytimeScope.SERVER -> msg.top.scopes.server(f, service.serverDisplayName)
            service.isProxyMode -> msg.top.scopes.network
            else -> msg.top.scopes.default
        }
        val scopeKey = scope.name.lowercase(Locale.ROOT)
        // The words the command takes, which the heading's `{scope}` and `{period}` (in the language) are not.
        val command = "$label top $scopeKey ${period.key}"
        val context = MessageConfig.Top.Context(
            page = PageMeta.of(pager),
            scope = scopeText,
            scopeKey = scopeKey,
            period = periodName,
            periodKey = period.key,
            server = service.serverDisplayName,
            serverId = PlaytimeStorage.server,
            label = label,
            command = command,
        )
        sendLine(sender, msg.top.header(f, context))
        if (board.isEmpty()) {
            sendLine(sender, msg.top.empty(f, context))
        } else {
            pager.getPage().forEach {
                sendLine(sender, msg.top.entry(f, it.position, it.name, words(it.activeMillis), context))
            }
        }
        if (sender is Player) {
            board.firstOrNull { it.player == sender.uniqueId }?.let { mine ->
                sendLine(sender, msg.top.yours(f, mine.position, mine.name, words(mine.activeMillis), context))
            }
        }
        sendLine(sender, msg.top.footer(f, context))
    }

    private fun words(millis: Long): String = service.words(millis / 1000L)

    private fun reload(sender: CommandSender) {
        runtime.scope.launch {
            try {
                runtime.reload()
                sender pass msg.commands.reload
            } catch (e: Exception) {
                runtime.log.fail("Failed to reload the configuration", e)
                sender fail msg.commands.reloadFailed(filler, e.message ?: e.javaClass.simpleName)
            }
        }
    }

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
            delta >= 0 -> sender pass msg.admin.added(filler, profile.name, words(delta), total)
            -changed.applied < -delta -> sender warn msg.admin.removedLess(filler, profile.name, words(-changed.applied), total)
            else -> sender pass msg.admin.removed(filler, profile.name, words(-delta), total)
        }
    }

    private suspend fun set(sender: CommandSender, profile: Profile, target: Long) {
        val changed = service.set(profile, target)
        sender pass msg.admin.set(filler, profile.name, words(target), words(changed.activeMillis))
    }

    private fun reset(sender: CommandSender, name: String) = withProfile(sender, name) {
        service.reset(it)
        sender pass msg.admin.reset(filler, it.name)
    }

    private fun purgeServer(sender: CommandSender, confirmed: Boolean) = async(sender) {
        val server = PlaytimeStorage.server
        if (!confirmed) {
            sender warn msg.admin.purgeServerAsk(filler, server, label)
            return@async
        }
        val count = service.purgeServer()
        if (count == 0) sender fail msg.admin.purgeServerNothing(filler, server)
        else sender pass msg.admin.purgeServerDone(filler, count, server)
    }

    private fun purge(sender: CommandSender, name: String) = withProfile(sender, name) {
        if (service.purge(it)) sender pass msg.admin.purged(filler, it.name)
        else sender fail msg.admin.notInDatabase(filler, it.name)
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
            confirmed -> sender pass msg.admin.importEssentialsDone(filler, result.imported, result.skipped, words(result.totalMillis), server)
            else -> sender warn msg.admin.importEssentialsAsk(filler, result.imported, words(result.totalMillis), server, label)
        }
    }

    private fun resetMenus(sender: CommandSender, name: String?) {
        val hook = runtime.menu
        if (hook == null || !runtime.config.data.menu.enabled) {
            return sender fail msg.admin.menusUnavailable
        }
        val normalized = name?.lowercase()
        if (normalized != null && normalized !in ShippedMenus.NAMES) {
            return sender fail msg.admin.menusUnknown(filler, name, ShippedMenus.NAMES.joinToString(", "))
        }
        val written = hook.resetMenus(normalized)
        runtime.plugin?.runTask { hook.registerMenus() } ?: hook.registerMenus()
        if (written.isEmpty()) sender pass msg.admin.menusUpToDate
        else sender pass msg.admin.menusReset(filler, written.joinToString(", "))
    }
}
