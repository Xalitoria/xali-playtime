package mc.xalitoria.playtime.paper.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.xalitoria.util.bukkit.visiblePlayerNames
import com.xalitoria.util.kotlin.parseDuration
import com.xalitoria.util.message.fail
import com.xalitoria.util.message.pass
import com.xalitoria.util.message.send
import com.xalitoria.util.message.warn
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import kotlinx.coroutines.launch
import mc.xalitoria.playtime.paper.XaliPlaytime
import mc.xalitoria.playtime.paper.data.constants.Permissions
import mc.xalitoria.playtime.paper.data.db.repository.PlaytimeRepository
import mc.xalitoria.playtime.paper.data.model.Profile
import com.xalitoria.util.time.Period
import com.xalitoria.playtime.storage.PlaytimeStorage
import net.xalitoria.playtime.PlaytimeScope
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.entity.Player
import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlin.math.max

/**
 * `/xaliplaytime`, also `/playtime`: how long a player has played, the leaderboards, and the admin commands. Everything that
 * reads the database runs off the region thread and answers when it has the result.
 */
class PlaytimeCommand(private val plugin: XaliPlaytime) {
    val label = "xaliplaytime"
    val aliases = listOf("playtime", "xplaytime", "ptime", "xptime")
    val description = "Play time: how long you have really played, and who played the most"

    private companion object {
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    }

    private val msg get() = plugin.messageConfig.data
    private val service get() = plugin.service

    fun builder(): LiteralArgumentBuilder<CommandSourceStack> = Commands.literal(label)
        .requires { it.sender.hasPermission(Permissions.USE) }
        .executes { run(it) { sender -> self(sender) } }
        .then(Commands.literal("help").executes { run(it) { sender -> sender send msg.commands.help(label, sender.hasPermission(Permissions.ADMIN)) } })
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
                .executes { run(it) { sender -> top(sender, PlaytimeScope.NETWORK, periodOf(it), 1) } }
                .then(page().executes { run(it) { sender -> top(sender, PlaytimeScope.NETWORK, periodOf(it), it.getArgument("page", Int::class.java)) } })
            )
        )
        .then(admin())

    private fun scopedTop(name: String, scope: PlaytimeScope): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal(name)
            .executes { run(it) { sender -> top(sender, scope, Period.ALL, 1) } }
            .then(period()
                .executes { run(it) { sender -> top(sender, scope, periodOf(it), 1) } }
                .then(page().executes { run(it) { sender -> top(sender, scope, periodOf(it), it.getArgument("page", Int::class.java)) } })
            )

    private fun admin(): LiteralArgumentBuilder<CommandSourceStack> = Commands.literal("admin")
        .requires { it.sender.hasPermission(Permissions.ADMIN) }
        .executes { run(it) { sender -> sender send msg.commands.help(label, true) } }
        .then(Commands.literal("save").executes { run(it) { sender -> async(sender) { sender pass msg.admin.saved(service.saveAll()) } } })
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
        .then(Commands.literal("debug").executes {
            run(it) { sender -> sender send msg.commands.debug.get(plugin.toggleDebug()) }
        })

    /** `admin <name> <player> <time>`: the time is the rest of the line, so that it can have spaces (`1h 30m`). */
    private fun change(name: String, block: suspend (CommandSender, Profile, Long) -> Unit): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal(name).then(playerArgument().then(
            Commands.argument("time", StringArgumentType.greedyString()).executes { context ->
                run(context) { sender ->
                    val text = context.getArgument("time", String::class.java)
                    val millis = try {
                        parseDuration("time", text).inWholeMilliseconds.also { require(it > 0) }
                    } catch (e: Exception) {
                        return@run sender fail msg.admin.invalidTime(text)
                    }
                    withProfile(sender, context.getArgument("player", String::class.java)) { block(sender, it, millis) }
                }
            }
        ))

    // --- Arguments ------------------------------------------------------------------------------------------

    private fun playerArgument(): RequiredArgumentBuilder<CommandSourceStack, String> =
        Commands.argument("player", StringArgumentType.word()).suggests { ctx, builder ->
            plugin.server.visiblePlayerNames(ctx.source.sender)
                .filter { it.startsWith(builder.remaining, ignoreCase = true) }.forEach(builder::suggest)
            builder.buildFuture()
        }

    private fun period(): RequiredArgumentBuilder<CommandSourceStack, String> =
        Commands.argument("period", StringArgumentType.word()).suggests { _, builder ->
            Period.entries.map { it.key }.filter { it.startsWith(builder.remaining, ignoreCase = true) }.forEach(builder::suggest)
            builder.buildFuture()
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
            plugin.logger.fail("Failed to run a command of ${sender.name}", e)
            sender fail msg.commands.unexpectedError
        }
        return Command.SINGLE_SUCCESS
    }

    /** Runs [block] off the region thread, and reports what goes wrong to [sender]. */
    private fun async(sender: CommandSender, block: suspend () -> Unit) {
        plugin.scope.launch {
            try {
                block()
            } catch (e: Exception) {
                plugin.logger.fail("Failed to run a command of ${sender.name}", e)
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

    private fun selfServers(sender: CommandSender) {
        if (sender is Player) servers(sender, sender.name) else sender fail msg.commands.playerOnly
    }

    // --- What a player sees ---------------------------------------------------------------------------------

    private fun info(sender: CommandSender, name: String) = async(sender) {
        val profile = PlaytimeRepository.byName(name)
        if (profile == null) {
            sender fail msg.commands.playerNotFound(name)
            return@async
        }
        val scoped = service.scopedStats(profile.uuid)
        if (scoped == null) {
            sender fail msg.info.notPlayed(profile.name)
            return@async
        }
        val net = scoped.network
        val local = scoped.server
        sender send msg.info.header(net.name)
        if (service.isProxyMode) {
            val serverPos = service.positionOf(profile.uuid, Period.ALL, PlaytimeScope.SERVER)
            val netPos = service.positionOf(profile.uuid, Period.ALL, PlaytimeScope.NETWORK)
            sender send msg.info.serverSummary(service.serverName, words(local.activeMillis), words(local.afkMillis), words(local.totalMillis))
            sender send msg.info.serverPeriods(words(local.activeTodayMillis), words(local.activeWeekMillis), words(local.activeMonthMillis), words(local.activeYearMillis))
            if (serverPos > 0) sender send msg.info.serverPosition(serverPos)
            sender send msg.info.networkSummary(words(net.activeMillis), words(net.afkMillis), words(net.totalMillis))
            sender send msg.info.networkPeriods(words(net.activeTodayMillis), words(net.activeWeekMillis), words(net.activeMonthMillis), words(net.activeYearMillis))
            if (netPos > 0) sender send msg.info.networkPosition(netPos)
        } else {
            val position = service.positionOf(profile.uuid, Period.ALL)
            sender send msg.info.active(words(net.activeMillis))
            sender send msg.info.afkTime(words(net.afkMillis), words(net.totalMillis))
            sender send msg.info.periods(words(net.activeTodayMillis), words(net.activeWeekMillis), words(net.activeMonthMillis), words(net.activeYearMillis))
            if (position > 0) sender send msg.info.position(position)
        }
        sender send msg.info.joins(net.joins, TIME.withZone(service.clock.zone).format(Instant.ofEpochMilli(net.firstSeen)))
        if (service.tracker.session(profile.uuid)?.isAfk(mc.xalitoria.playtime.paper.tracking.PlaytimeTracker.now()) == true) sender send msg.info.afkNow
    }

    private fun servers(sender: CommandSender, name: String) = async(sender) {
        val profile = PlaytimeRepository.byName(name)
        if (profile == null) {
            sender fail msg.commands.playerNotFound(name)
            return@async
        }
        val scoped = service.scopedStats(profile.uuid)
        if (scoped == null) {
            sender fail msg.info.notPlayed(profile.name)
            return@async
        }
        sender send msg.info.serversHeader(scoped.network.name)
        val nonZero = scoped.servers.filter { it.activeMillis > 0 || it.afkMillis > 0 || it.connectedMillis > 0 }
        if (nonZero.isEmpty()) {
            sender send msg.info.serversEmpty
        } else {
            for (entry in nonZero) {
                sender send msg.info.serversEntry(entry.server, words(entry.activeMillis), words(entry.afkMillis), words(entry.totalMillis))
            }
            sender send msg.info.serversNetwork(words(scoped.network.activeMillis), words(scoped.network.afkMillis), words(scoped.network.totalMillis))
        }
    }

    private fun top(sender: CommandSender, scope: PlaytimeScope, period: Period, page: Int) {
        val board = service.leaderboard(period, scope)
        val perPage = plugin.config.data.leaderboard.perPage
        val pages = max(1, (board.size + perPage - 1) / perPage)
        val shown = page.coerceIn(1, pages)
        val periodName = msg.info.period(period)
        val header = when {
            scope == PlaytimeScope.SERVER -> msg.info.topServerHeader(service.serverName, periodName, shown, pages)
            service.isProxyMode -> msg.info.topNetworkHeader(periodName, shown, pages)
            else -> msg.info.topHeader(periodName, shown, pages)
        }
        sender send header
        if (board.isEmpty()) sender send msg.info.topEmpty
        board.drop((shown - 1) * perPage).take(perPage).forEach {
            sender send msg.info.topEntry(it.position, it.name, words(it.activeMillis))
        }
    }

    private fun words(millis: Long): String = service.words(millis / 1000)

    private fun reload(sender: CommandSender) {
        plugin.scope.launch {
            try {
                plugin.reload()
                sender pass msg.commands.reload
            } catch (e: Exception) {
                plugin.logger.fail("Failed to reload the configuration", e)
                sender fail msg.commands.reloadFailed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    // --- What an admin changes ------------------------------------------------------------------------------

    /** Finds the player [name] in the database off the region thread and runs [block] with them; says so if they are not there. */
    private fun withProfile(sender: CommandSender, name: String, block: suspend (Profile) -> Unit) = async(sender) {
        val profile = PlaytimeRepository.byName(name)
        if (profile == null) sender fail msg.commands.playerNotFound(name) else block(profile)
    }

    private suspend fun give(sender: CommandSender, profile: Profile, delta: Long) {
        val changed = service.give(profile, delta)
        val total = words(changed.activeMillis)
        when {
            delta >= 0 -> sender pass msg.admin.added(profile.name, words(delta), total)
            -changed.applied < -delta -> sender warn msg.admin.removedLess(profile.name, words(-changed.applied), total)
            else -> sender pass msg.admin.removed(profile.name, words(-delta), total)
        }
    }

    private suspend fun set(sender: CommandSender, profile: Profile, target: Long) {
        val changed = service.set(profile, target)
        sender pass msg.admin.set(profile.name, words(target), words(changed.activeMillis))
    }

    private fun reset(sender: CommandSender, name: String) = withProfile(sender, name) {
        service.reset(it)
        sender pass msg.admin.reset(it.name)
    }

    private fun purgeServer(sender: CommandSender, confirmed: Boolean) = async(sender) {
        val server = PlaytimeStorage.server
        if (!confirmed) {
            sender warn msg.admin.purgeServerAsk(server, label)
            return@async
        }
        val count = service.purgeServer()
        if (count == 0) sender fail msg.admin.purgeServerNothing(server) else sender pass msg.admin.purgeServerDone(count, server)
    }

    private fun purge(sender: CommandSender, name: String) = withProfile(sender, name) {
        if (service.purge(it)) sender pass msg.admin.purged(it.name) else sender fail msg.admin.notInDatabase(it.name)
    }

    private fun purgeInactive(sender: CommandSender, days: Int, confirmed: Boolean) = async(sender) {
        val count = service.purgeInactive(days, confirmed)
        if (confirmed) sender pass msg.admin.purgeInactiveDone(count, days) else sender warn msg.admin.purgeInactiveAsk(count, days, label)
    }
}
