package mc.xalitoria.playtime.velocity

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.velocitypowered.api.command.CommandSource
import com.velocitypowered.api.proxy.ConsoleCommandSource
import com.velocitypowered.api.proxy.ProxyServer
import com.xalitoria.playtime.redis.RedisPlaytimeEvent
import com.xalitoria.playtime.storage.AdminRepository
import com.xalitoria.playtime.storage.NetworkRepository
import com.xalitoria.util.message.TimeWords
import com.xalitoria.util.message.fail
import com.xalitoria.util.message.pass
import com.xalitoria.util.message.send
import com.xalitoria.util.message.verbatim
import com.xalitoria.util.message.warn
import com.xalitoria.util.velocity.CommandResult
import com.xalitoria.util.velocity.runTask
import com.xalitoria.util.velocity.suggestMatching
import java.util.UUID

/**
 * `/xaliplaytimev`, console-only, enabled via `admin.enable`: Velocity Brigadier commands for managing
 * per-server data across the shared database.
 *
 * - `servers`: list every server in the database with its display name, player count, and totals.
 * - `reset <server> <player>`: clear all play time of a player on that server.
 * - `purge <server> [confirm]`: clear all play time of every player on that server.
 * - `merge <from> <to> [confirm]` (alias `move`): atomically move/merge all play time from `<from>` into `<to>`.
 *
 * When Redis is enabled, broadcasts a [RedisPlaytimeEvent] so live Paper servers resync affected sessions and
 * refresh caches immediately.
 */
class AdminCommand(
    private val proxy: ProxyServer,
    private val plugin: Any,
    private val displayNames: () -> Map<String, String> = { emptyMap() },
    private val publishEvent: (kind: String, playerUuid: UUID?, server: String) -> Unit = { _, _, _ -> },
    private val schedule: (Runnable) -> Unit = { task -> proxy.runTask(plugin) { task.run() } },
) {
    private val timeWords = TimeWords(separator = ", ")

    fun builder(): LiteralArgumentBuilder<CommandSource> = LiteralArgumentBuilder.literal<CommandSource>(LABEL)
        .requires { it is ConsoleCommandSource }
        .executes { ctx -> usage(ctx.source); CommandResult.PASS() }
        .then(LiteralArgumentBuilder.literal<CommandSource>("servers")
            .executes { ctx -> runAsync(ctx.source) { servers(ctx.source) } })
        .then(LiteralArgumentBuilder.literal<CommandSource>("reset")
            .then(serverArgument("server")
                .then(playerArgument()
                    .executes { ctx ->
                        val server = ctx.getArgument("server", String::class.java)
                        val player = ctx.getArgument("player", String::class.java)
                        runAsync(ctx.source) { reset(ctx.source, server, player) }
                    })))
        .then(LiteralArgumentBuilder.literal<CommandSource>("purge")
            .then(serverArgument("server")
                .executes { ctx ->
                    val server = ctx.getArgument("server", String::class.java)
                    runAsync(ctx.source) { purge(ctx.source, server, confirmed = false) }
                }
                .then(LiteralArgumentBuilder.literal<CommandSource>("confirm")
                    .executes { ctx ->
                        val server = ctx.getArgument("server", String::class.java)
                        runAsync(ctx.source) { purge(ctx.source, server, confirmed = true) }
                    })))
        .then(mergeBranch("merge"))
        .then(mergeBranch("move"))

    private fun mergeBranch(literal: String): LiteralArgumentBuilder<CommandSource> =
        LiteralArgumentBuilder.literal<CommandSource>(literal)
            .then(serverArgument("from")
                .then(serverArgument("to")
                    .executes { ctx ->
                        val from = ctx.getArgument("from", String::class.java)
                        val to = ctx.getArgument("to", String::class.java)
                        runAsync(ctx.source) { merge(ctx.source, from, to, confirmed = false, subcommand = literal) }
                    }
                    .then(LiteralArgumentBuilder.literal<CommandSource>("confirm")
                        .executes { ctx ->
                            val from = ctx.getArgument("from", String::class.java)
                            val to = ctx.getArgument("to", String::class.java)
                            runAsync(ctx.source) { merge(ctx.source, from, to, confirmed = true, subcommand = literal) }
                        })))

    private fun serverArgument(name: String): RequiredArgumentBuilder<CommandSource, String> =
        RequiredArgumentBuilder.argument<CommandSource, String>(name, StringArgumentType.word())
            .suggests { _, builder ->
                val proxyNames = runCatching { proxy.allServers.map { it.serverInfo.name } }.getOrDefault(emptyList())
                builder.suggestMatching(proxyNames)
            }

    private fun playerArgument(): RequiredArgumentBuilder<CommandSource, String> =
        RequiredArgumentBuilder.argument<CommandSource, String>("player", StringArgumentType.word())
            .suggests { _, builder ->
                val names = runCatching { proxy.allPlayers.map { it.username } }.getOrDefault(emptyList())
                builder.suggestMatching(names)
            }

    private fun runAsync(source: CommandSource, block: () -> Unit): Int {
        if (source !is ConsoleCommandSource) return CommandResult.FAIL()
        schedule(Runnable {
            try {
                block()
            } catch (e: Exception) {
                val why = generateSequence<Throwable>(e) { it.cause }.last().message ?: e.javaClass.simpleName
                source fail "$PREFIX That did not work: ${why.verbatim()}"
            }
        })
        return CommandResult.PASS()
    }

    private fun servers(source: CommandSource) {
        val list = NetworkRepository.servers()
        if (list.isEmpty()) {
            source send "$PREFIX &7No server has added any play time yet."
            return
        }
        val names = resolveDisplayNames()
        source send "$PREFIX &dServers &7(${list.size})"
        for (entry in list) {
            val display = names[entry.server.lowercase()]?.takeIf { it.isNotBlank() }
            val label = if (display != null && display != entry.server) "$display &8(${entry.server.verbatim()})" else entry.server.verbatim()
            source send "&7- &a$label&7: &f${entry.players} &7players &8| &7Active: &f${words(entry.activeMillis)} &8| &7AFK: &f${words(entry.afkMillis)}"
        }
    }

    private fun reset(source: CommandSource, serverName: String, playerName: String) {
        val server = resolveServer(source, serverName) ?: return
        val player = AdminRepository.player(playerName)
        if (player == null) {
            source fail "$PREFIX No player called ${playerName.verbatim()} has joined."
            return
        }
        val taken = AdminRepository.resetPlayer(player.uuid, server, System.currentTimeMillis())
        publishEvent(RedisPlaytimeEvent.RESET, player.uuid, server)
        source pass "$PREFIX Took ${words(taken.active + taken.afk)} of ${player.name.verbatim()}'s time on ${server.verbatim()} (${words(taken.active)} active, ${words(taken.afk)} AFK)."
    }

    private fun purge(source: CommandSource, serverName: String, confirmed: Boolean) {
        val server = resolveServer(source, serverName) ?: return
        if (!confirmed) {
            source warn "$PREFIX This takes all the play time of every player on ${server.verbatim()}, and can't be undone. Run /$LABEL purge ${server.verbatim()} confirm to do it."
            return
        }
        val count = AdminRepository.purgeServer(server, System.currentTimeMillis())
        publishEvent(RedisPlaytimeEvent.SERVER_PURGED, null, server)
        source pass "$PREFIX Took the play time of $count players on ${server.verbatim()}."
    }

    private fun merge(source: CommandSource, fromTyped: String, toTyped: String, confirmed: Boolean, subcommand: String) {
        val from = resolveServer(source, fromTyped) ?: return
        val known = AdminRepository.servers()
        // If destination already exists under a different case, match its canonical database casing; otherwise allow creating a new server key.
        val to = known.firstOrNull { it == toTyped }
            ?: known.firstOrNull { it.equals(toTyped, ignoreCase = true) }
            ?: toTyped.trim()
        if (to.isEmpty() || to.length > 64) {
            source fail "$PREFIX Destination server name must be 1 to 64 characters."
            return
        }
        if (from == to) {
            source fail "$PREFIX Source and destination server cannot be the same (${from.verbatim()})."
            return
        }
        if (!confirmed) {
            val preview = AdminRepository.previewMerge(from)
            if (preview.rows == 0) {
                source fail "$PREFIX No play time is kept under ${from.verbatim()}."
                return
            }
            source warn "$PREFIX This moves/merges ${preview.players} players (${words(preview.activeMillis)} active, ${words(preview.afkMillis)} AFK across ${preview.rows} timeline slots) from ${from.verbatim()} into ${to.verbatim()} and deletes ${from.verbatim()}. Run /$LABEL $subcommand ${from.verbatim()} ${to.verbatim()} confirm to do it."
            return
        }
        val result = AdminRepository.mergeServer(from, to)
        if (result.rows == 0) {
            source fail "$PREFIX No play time is kept under ${from.verbatim()}."
            return
        }
        publishEvent(RedisPlaytimeEvent.SERVER_MERGED, null, to)
        source pass "$PREFIX Moved/merged ${result.players} players (${words(result.activeMillis)} active, ${words(result.afkMillis)} AFK across ${result.rows} timeline slots) from ${from.verbatim()} into ${to.verbatim()}."
    }

    /** The name the database keeps [typed] under, or null after saying that there is none. */
    private fun resolveServer(source: CommandSource, typed: String): String? {
        val known = AdminRepository.servers()
        val found = known.firstOrNull { it == typed } ?: known.firstOrNull { it.equals(typed, ignoreCase = true) }
        if (found == null) {
            val list = if (known.isEmpty()) "none yet" else known.joinToString(", ")
            source fail "$PREFIX No play time is kept under ${typed.verbatim()}. Names in use: ${list.verbatim()}."
        }
        return found
    }

    private fun resolveDisplayNames(): Map<String, String> {
        val merged = HashMap<String, String>()
        for ([k, v] in NetworkRepository.serverDisplayNames()) if (v.isNotBlank()) merged[k.lowercase()] = v
        for ([k, v] in displayNames()) if (v.isNotBlank()) merged[k.lowercase()] = v
        return merged
    }

    private fun usage(source: CommandSource) {
        source send "$PREFIX &7Usage: /$LABEL <servers | reset <server> <player> | purge <server> [confirm] | merge|move <from> <to> [confirm]>"
    }

    private fun words(millis: Long): String = timeWords.duration(millis / 1000L)

    companion object {
        private const val PREFIX = "{#a0a>}&lXALI{#fff<}&f&lPLAYTIME &7>"
        const val LABEL = "xaliplaytimev"
        val ALIASES = arrayOf("playtimev", "xplaytimev")
    }
}
