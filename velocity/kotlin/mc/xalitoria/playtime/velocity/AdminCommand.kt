package mc.xalitoria.playtime.velocity

import com.velocitypowered.api.command.CommandSource
import com.velocitypowered.api.command.SimpleCommand
import com.velocitypowered.api.proxy.ConsoleCommandSource
import com.velocitypowered.api.proxy.ProxyServer
import com.xalitoria.playtime.storage.AdminRepository
import com.xalitoria.playtime.storage.NetworkRepository
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor

/**
 * `/xaliplaytimev`, only from the console, and only with `admin.enable` on: what the Paper plugin's console commands do, for a
 * server that is named instead of the one the command runs on.
 *
 * - `servers`: the server names that have play time.
 * - `reset <server> <player>`: take all the time of the player on that server.
 * - `purge <server> [confirm]`: take all the time of everyone on that server; without `confirm` only says how it works.
 *
 * Both write to the shared database. The servers hold what their players are earning in memory, so a server with players online
 * adds what they earned since its last save when it next saves; it is best done on a server that is stopped. A player's time
 * on the other servers, their joins and their name stay, and the leaderboards of a server change at its next refresh.
 * A player (or anything but the console) is told nothing: the command is not theirs, so it is not there for them.
 */
class AdminCommand(private val proxy: ProxyServer, private val plugin: Any) : SimpleCommand {
    override fun execute(invocation: SimpleCommand.Invocation) {
        val source = invocation.source()
        if (source !is ConsoleCommandSource) return
        val args = invocation.arguments()
        // The database blocks, and the command runs on a thread that Velocity needs.
        proxy.scheduler.buildTask(plugin, Runnable {
            try {
                run(source, args)
            } catch (e: Exception) {
                val why = generateSequence<Throwable>(e) { it.cause }.last().message ?: e.javaClass.simpleName
                say(source, "That did not work: $why", NamedTextColor.RED)
            }
        }).schedule()
    }

    private fun run(source: CommandSource, args: Array<String>) {
        when (args.firstOrNull()?.lowercase()) {
            "servers" -> {
                val servers = NetworkRepository.servers()
                if (servers.isEmpty()) say(source, "No server has added any play time yet.", NamedTextColor.GRAY)
                servers.forEach { say(source, "${it.server}: ${it.players} players", NamedTextColor.GRAY) }
            }
            "reset" -> if (args.size == 3) reset(source, args[1], args[2]) else usage(source)
            "purge" -> if (args.size == 2 || args.size == 3 && args[2].equals("confirm", true)) purge(source, args[1], args.size == 3) else usage(source)
            else -> usage(source)
        }
    }

    private fun reset(source: CommandSource, serverName: String, playerName: String) {
        val server = server(source, serverName) ?: return
        val player = AdminRepository.player(playerName)
        if (player == null) return say(source, "No player called $playerName has joined.", NamedTextColor.RED)
        val taken = AdminRepository.resetPlayer(player.uuid, server, NetworkRepository.dayOf(System.currentTimeMillis()))
        say(source, "Took ${words(taken.active + taken.afk)} of ${player.name}'s time on $server (${words(taken.active)} active, ${words(taken.afk)} AFK).", NamedTextColor.GREEN)
    }

    private fun purge(source: CommandSource, serverName: String, confirmed: Boolean) {
        val server = server(source, serverName) ?: return
        if (!confirmed) {
            return say(source, "This takes all the play time of every player on $server, and can't be undone. Run /$LABEL purge $server confirm to do it.", NamedTextColor.YELLOW)
        }
        val count = AdminRepository.purgeServer(server, NetworkRepository.dayOf(System.currentTimeMillis()))
        say(source, "Took the play time of $count players on $server.", NamedTextColor.GREEN)
    }

    /** The name the database keeps [typed] under, or null after saying that there is none. */
    private fun server(source: CommandSource, typed: String): String? {
        val known = AdminRepository.servers()
        val found = known.firstOrNull { it == typed } ?: known.firstOrNull { it.equals(typed, ignoreCase = true) }
        if (found == null) {
            val list = if (known.isEmpty()) "none yet" else known.joinToString(", ")
            say(source, "No play time is kept under $typed. Names in use: $list.", NamedTextColor.RED)
        }
        return found
    }

    private fun usage(source: CommandSource) =
        say(source, "Usage: /$LABEL <servers | reset <server> <player> | purge <server> [confirm]>", NamedTextColor.GRAY)

    override fun suggest(invocation: SimpleCommand.Invocation): List<String> {
        if (invocation.source() !is ConsoleCommandSource) return []
        val args = invocation.arguments()
        val typed = args.lastOrNull().orEmpty()
        val options = when {
            args.size <= 1 -> listOf("servers", "reset", "purge")
            args.size == 2 && args[0].lowercase() in listOf("reset", "purge") -> proxy.allServers.map { it.serverInfo.name }
            args.size == 3 && args[0].equals("reset", true) -> proxy.allPlayers.map { it.username }
            args.size == 3 && args[0].equals("purge", true) -> listOf("confirm")
            else -> []
        }
        return options.filter { it.startsWith(typed, ignoreCase = true) }
    }

    override fun hasPermission(invocation: SimpleCommand.Invocation): Boolean = invocation.source() is ConsoleCommandSource

    private fun words(millis: Long): String {
        val seconds = millis / 1000
        return "${seconds / 3600}h ${seconds % 3600 / 60}m ${seconds % 60}s"
    }

    private fun say(source: CommandSource, text: String, color: NamedTextColor) {
        source.sendMessage(Component.text("XaliPlaytime > ", NamedTextColor.GRAY).append(Component.text(text, color)))
    }

    companion object {
        const val LABEL = "xaliplaytimev"
        val ALIASES = arrayOf("playtimev", "xplaytimev")
    }
}
