package mc.xalitoria.playtime.paper.data.config

import com.charleskorn.kaml.YamlComment
import com.xalitoria.util.message.Pager
import com.xalitoria.util.message.SafeFiller
import com.xalitoria.util.message.TimeWords
import com.xalitoria.util.serial.message.State
import com.xalitoria.util.time.Period
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** What every heading starts with: the same colors in every Xali plugin. */
private const val HEAD = "{#a0a>}&lXALI{#fff<}&f&lPLAYTIME &7>"

/**
 * Every message the plugin sends, stored in `language/<language>.yml`.
 *
 * Uses named, localized placeholders powered by `SafeFiller` / `LocalizedPlaceholders` (`{player}`, `{count|number}`,
 * `{count|plural:one,many}`, etc.) so every template is self-documenting, reorderable by translators, and safe against
 * MiniMessage/color injection from player-supplied strings.
 */
@Serializable
data class MessageConfig(
    @YamlComment("General command responses shared across all subcommands.")
    val commands: Commands = Commands(),
    @YamlComment("/playtime help output. `admin-lines` is appended automatically for admins before `footer`.")
    val help: Help = Help(),
    @YamlComment(
        "/playtime and /playtime info <player>.",
        "One shared layout: standalone shows `summary`, `periods`, and `position` once;",
        "proxy mode shows them under `server-title` and again under `network-title`.",
        "`server-title`, `network-title`, and `summary` are also reused by /playtime servers.",
    )
    val info: Info = Info(),
    @YamlComment("/playtime servers [player] (reuses `info.server-title`, `info.network-title`, and `info.summary`).")
    val servers: Servers = Servers(),
    @YamlComment("/playtime top [server|network] [period] [page].")
    val top: Top = Top(),
    @YamlComment("Human-readable names of leaderboard periods filled into `{period}` in `top.header`.")
    val periods: Periods = Periods(),
    @YamlComment("/playtime admin ... responses.")
    val admin: Admin = Admin(),
    @YamlComment("Duration unit words such as \"1 hour, 5 minutes\" and the separator between parts.")
    val words: TimeWords = TimeWords(separator = ", "),
) {
    @Serializable
    data class Commands(
        @SerialName("no-permission")
        val noPermission: String = "You don't have permission to use this command.",
        @SerialName("player-only")
        val playerOnly: String = "You must be a player to use this command.",
        @SerialName("player-not-found")
        @YamlComment("Placeholders: {player}")
        private val playerNotFound: String = "No player called {player} has joined.",
        @SerialName("unexpected-error")
        val unexpectedError: String = "An unexpected error occurred. Please try again.",
        val reload: String = "Configuration reloaded; online players were saved and the database reconnected.",
        @SerialName("reload-failed")
        @YamlComment("Placeholders: {reason}")
        private val reloadFailed: String = "The configuration was not reloaded: {reason}",
        @SerialName("menu-unavailable")
        val menuUnavailable: String = "The playtime menu is unavailable (XaliMenu is not installed or menu.enabled is false).",
        @YamlComment("Shown when /<command> admin debug toggles debug logging.")
        val debug: State = State("Debug logging is on.", "Debug logging is off."),
    ) {
        fun playerNotFound(filler: SafeFiller, name: String): String = filler.fill(playerNotFound, "player" to name)
        fun reloadFailed(filler: SafeFiller, reason: String): String = filler.fill(reloadFailed, "reason" to reason)
    }

    @Serializable
    data class Help(
        val header: String = "$HEAD &dHELP",
        @YamlComment("Player commands. Placeholders: {label}")
        private val lines: String = """
            &a/{label} &7- how long you have played
            &a/{label} info <player> &7- play time of another player
            &a/{label} servers [player] &7- play time broken down by server
            &a/{label} top [server|network] [period] [page] &7- most active players
            &a/{label} menu [top|servers] &7- open the playtime menu
        """.trimIndent(),
        @SerialName("admin-lines")
        @YamlComment("Admin commands, appended below `lines` for players with xaliplaytime.admin. Placeholders: {label}")
        private val adminLines: String = """
            &b/{label} admin save &7- save online players' time to the database
            &b/{label} admin add|remove|set <player> <time> &7- change a player's time on this server (e.g. 1h 30m)
            &b/{label} admin reset <player> &7- clear a player's time on this server &8(console only)
            &b/{label} admin purge-server [confirm] &7- clear everyone's time on this server &8(console only)
            &b/{label} admin purge <player> &7- delete a player from the database
            &b/{label} admin purge-inactive <days> [confirm] &7- delete players unseen for that many days
            &b/{label} admin export [filename] &7- export all play time data to a JSON file
            &b/{label} admin import-essentials [confirm] &7- import offline EssentialsX play time &8(console only)
            &b/{label} admin menus reset [menu] &7- restore shipped XaliMenu files
            &b/{label} admin reload &7- save, reload configs and reconnect the database
            &b/{label} admin debug &7- toggle debug logging
        """.trimIndent(),
        @YamlComment("Optional bottom line (leave empty \"\" to omit).")
        val footer: String = "",
    ) {
        fun render(filler: SafeFiller, label: String, admin: Boolean): String = buildList {
            if (header.isNotBlank()) add(filler.fill(header, "label" to label))
            if (lines.isNotBlank()) add(filler.fill(lines, "label" to label))
            if (admin && adminLines.isNotBlank()) add(filler.fill(adminLines, "label" to label))
            if (footer.isNotBlank()) add(filler.fill(footer, "label" to label))
        }.joinToString("\n")
    }

    @Serializable
    data class Info(
        @YamlComment("Placeholders: {player}")
        private val header: String = "$HEAD &d{player}",
        @SerialName("server-title")
        @YamlComment("Heading printed above a server's `summary` in proxy mode and /playtime servers. Placeholders: {server}")
        private val serverTitle: String = "&a{server}:",
        @SerialName("network-title")
        @YamlComment("Heading printed above the network `summary` in proxy mode and /playtime servers.")
        val networkTitle: String = "&bNetwork:",
        @YamlComment("Time breakdown reused by standalone, proxy server/network views, and /playtime servers. Placeholders: {active}, {afk}, {total}")
        private val summary: String = """
            &7- Active: &f{active}
            &7- AFK: &f{afk}
            &7- Total: &f{total}
        """.trimIndent(),
        @YamlComment("Calendar period breakdown reused for standalone, server, and network views. Placeholders: {day}, {week}, {month}, {year}")
        private val periods: String = """
            &7- Today: &f{day}
            &7- Weekly: &f{week}
            &7- Monthly: &f{month}
            &7- Yearly: &f{year}
        """.trimIndent(),
        @YamlComment("Shown when the player is on the leaderboard. Placeholders: {position}")
        private val position: String = "&7- Position: &f#{position}",
        @YamlComment("Player metadata shown at the bottom of /playtime info. Placeholders: {joins}, {first_seen}")
        private val details: String = "&7Joined &f{joins|number} {joins|plural:time,times} &7- First seen &f{first_seen}",
        @SerialName("afk-now")
        val afkNow: String = "&7Away from keyboard right now.",
        @SerialName("not-played")
        @YamlComment("Placeholders: {player}")
        private val notPlayed: String = "{player} has no play time yet.",
        @YamlComment("Optional bottom line (leave empty \"\" to omit).")
        val footer: String = "",
    ) {
        fun header(filler: SafeFiller, player: String): String = filler.fill(header, "player" to player)
        fun serverTitle(filler: SafeFiller, server: String): String = filler.fillExcept(serverTitle, rawKeys = setOf("server"), "server" to server)
        fun summary(filler: SafeFiller, active: String, afk: String, total: String): String =
            filler.fill(summary, "active" to active, "afk" to afk, "total" to total)
        fun periods(filler: SafeFiller, day: String, week: String, month: String, year: String): String =
            filler.fill(periods, "day" to day, "week" to week, "month" to month, "year" to year)
        fun position(filler: SafeFiller, position: Int): String = filler.fill(this.position, "position" to position)
        fun details(filler: SafeFiller, joins: Int, firstSeen: String): String =
            filler.fill(details, "joins" to joins, "first_seen" to firstSeen)
        fun notPlayed(filler: SafeFiller, player: String): String = filler.fill(notPlayed, "player" to player)
    }

    @Serializable
    data class Servers(
        @YamlComment("Placeholders: {player}")
        private val header: String = "$HEAD &d{player} &7- Servers",
        val empty: String = "&7No per-server play time recorded yet.",
        @YamlComment("Optional bottom line (leave empty \"\" to omit).")
        val footer: String = "",
    ) {
        fun header(filler: SafeFiller, player: String): String = filler.fill(header, "player" to player)
    }

    @Serializable
    data class Top(
        @YamlComment(
            "Placeholders: {scope} (from `top.scopes.*`), {period} (from `periods.*`), {previous_page}, {current_page}, {next_page},",
            "{last_page}, {per_page}, {elements}.",
            "For page buttons, {command} is this leaderboard's command without the page, as in",
            "<click:run_command:'/{command} {next_page}'>>></click>",
        )
        private val header: String = "$HEAD &dMost active{scope}, {period} &7({current_page}/{last_page})",
        @YamlComment("Scope text substituted into `{scope}` of `top.header`.")
        val scopes: Scopes = Scopes(),
        @YamlComment("One leaderboard row. Placeholders: {position}, {player}, {time}")
        private val entry: String = "&d#{position} &f{player} &7- {time}",
        val empty: String = "&7Nobody has played yet.",
        @YamlComment("Optional bottom line (leave empty \"\" to omit).")
        val footer: String = "",
    ) {
        @Serializable
        data class Scopes(
            @YamlComment("Used in standalone mode when no server/network scope was specified.")
            val default: String = "",
            @YamlComment("Used for `/playtime top server`. Placeholders: {server}")
            private val server: String = " on {server}",
            @YamlComment("Used for `/playtime top network` or default in proxy mode.")
            val network: String = " on the network",
        ) {
            fun server(filler: SafeFiller, name: String): String = filler.fillExcept(server, rawKeys = setOf("server"), "server" to name)
        }

        fun header(filler: SafeFiller, pager: Pager<*>, scopeText: String, periodText: String, command: String): String =
            filler.fillExcept(
                // The pager's own names first, so that nothing a value holds is read as one of them.
                pager.setPlaceholders(header),
                rawKeys = setOf("scope", "period", "command"),
                "scope" to scopeText,
                "period" to periodText,
                "command" to command,
            )

        fun entry(filler: SafeFiller, position: Int, player: String, time: String): String =
            filler.fill(entry, "position" to position, "player" to player, "time" to time)
    }

    @Serializable
    data class Periods(
        val day: String = "today",
        val week: String = "this week",
        val month: String = "this month",
        val year: String = "this year",
        @SerialName("rolling-day")
        val rollingDay: String = "in the last 24 hours",
        @SerialName("rolling-week")
        val rollingWeek: String = "in the last 7 days",
        @SerialName("rolling-month")
        val rollingMonth: String = "in the last 30 days",
        @SerialName("rolling-year")
        val rollingYear: String = "in the last 365 days",
        val all: String = "of all time",
    ) {
        fun of(period: Period): String = when (period) {
            Period.DAY -> day
            Period.WEEK -> week
            Period.MONTH -> month
            Period.YEAR -> year
            Period.ROLLING_DAY -> rollingDay
            Period.ROLLING_WEEK -> rollingWeek
            Period.ROLLING_MONTH -> rollingMonth
            Period.ROLLING_YEAR -> rollingYear
            Period.ALL -> all
        }
    }

    @Serializable
    data class Admin(
        @YamlComment("Placeholders: {count}")
        private val saved: String = "Saved the time of {count|number} {count|plural:player,players}.",
        @YamlComment("Placeholders: {player}, {amount}, {total}")
        private val added: String = "Added {amount} to {player}, who has played {total} now.",
        @YamlComment("Placeholders: {player}, {amount}, {total}")
        private val removed: String = "Took {amount} from {player}, who has played {total} now.",
        @SerialName("removed-less")
        @YamlComment("Placeholders: {player}, {amount}, {total}")
        private val removedLess: String = "There was only {amount} of {player}'s time on this server to take; they have played {total} now.",
        @YamlComment("Placeholders: {player}, {here}, {total}")
        private val set: String = "{player} has {here} on this server now, and has played {total} in all.",
        @YamlComment("Placeholders: {player}")
        private val reset: String = "Took all the time of {player} on this server.",
        @SerialName("console-only")
        val consoleOnly: String = "This command can only be run from the console.",
        @SerialName("purge-server-ask")
        @YamlComment("Placeholders: {server}, {label}")
        private val purgeServerAsk: String = "This takes all the play time of every player on {server}, and can't be undone. Run /{label} admin purge-server confirm to do it.",
        @SerialName("purge-server-done")
        @YamlComment("Placeholders: {count}, {server}")
        private val purgeServerDone: String = "Took the play time of {count|number} {count|plural:player,players} on {server}.",
        @SerialName("purge-server-nothing")
        @YamlComment("Placeholders: {server}")
        private val purgeServerNothing: String = "There was no play time under {server}.",
        @YamlComment("Placeholders: {player}")
        private val purged: String = "Deleted {player} from the database.",
        @SerialName("not-in-database")
        @YamlComment("Placeholders: {player}")
        private val notInDatabase: String = "{player} is not in the database.",
        @SerialName("purge-inactive-ask")
        @YamlComment("Placeholders: {count}, {days}, {label}")
        private val purgeInactiveAsk: String = "{count|number} {count|plural:player,players} were not seen for {days|number} {days|plural:day,days}. Run /{label} admin purge-inactive {days} confirm to delete them.",
        @SerialName("purge-inactive-done")
        @YamlComment("Placeholders: {count}, {days}")
        private val purgeInactiveDone: String = "Deleted {count|number} {count|plural:player,players} not seen for {days|number} {days|plural:day,days}.",
        @SerialName("invalid-time")
        @YamlComment("Placeholders: {input}")
        private val invalidTime: String = "{input} is not a time. Write it like 30m or 1h 30m, with more than 0 of it.",
        @SerialName("menus-unavailable")
        val menusUnavailable: String = "XaliMenu is not installed or menu.enabled is false.",
        @SerialName("menus-reset")
        @YamlComment("Placeholders: {menus}")
        private val menusReset: String = "Restored shipped menus: {menus} (previous files backed up as .conf.bak).",
        @SerialName("menus-up-to-date")
        val menusUpToDate: String = "Shipped menus already match the defaults.",
        @SerialName("menus-unknown")
        @YamlComment("Placeholders: {menu}, {available}")
        private val menusUnknown: String = "Unknown shipped menu '{menu}'. Available: {available}",
        @SerialName("exported")
        @YamlComment("Placeholders: {count}, {file}")
        private val exported: String = "Exported {count|number} {count|plural:player,players} to {file}.",
        @SerialName("export-invalid-filename")
        @YamlComment("Placeholders: {input}")
        private val exportInvalidFilename: String = "'{input}' is not a valid export filename. Use letters, digits, '-', '_' or '.'.",
        @SerialName("import-essentials-ask")
        @YamlComment("Placeholders: {count}, {total}, {server}, {label}")
        private val importEssentialsAsk: String = "Found {count|number} offline {count|plural:player,players} ({total}) ready to import on {server}. Run /{label} admin import-essentials confirm to import them.",
        @SerialName("import-essentials-done")
        @YamlComment("Placeholders: {count}, {skipped}, {total}, {server}")
        private val importEssentialsDone: String = "Imported {count|number} offline {count|plural:player,players} ({total}) on {server} ({skipped|number} skipped).",
        @SerialName("import-essentials-nothing")
        @YamlComment("Placeholders: {server}")
        private val importEssentialsNothing: String = "No offline EssentialsX players need importing on {server}.",
    ) {
        fun saved(filler: SafeFiller, count: Int): String = filler.fill(saved, "count" to count)
        fun added(filler: SafeFiller, player: String, amount: String, total: String): String =
            filler.fill(added, "player" to player, "amount" to amount, "total" to total)
        fun removed(filler: SafeFiller, player: String, amount: String, total: String): String =
            filler.fill(removed, "player" to player, "amount" to amount, "total" to total)
        fun removedLess(filler: SafeFiller, player: String, amount: String, total: String): String =
            filler.fill(removedLess, "player" to player, "amount" to amount, "total" to total)
        fun set(filler: SafeFiller, player: String, here: String, total: String): String =
            filler.fill(set, "player" to player, "here" to here, "total" to total)
        fun reset(filler: SafeFiller, player: String): String = filler.fill(reset, "player" to player)
        fun purgeServerAsk(filler: SafeFiller, server: String, label: String): String =
            filler.fill(purgeServerAsk, "server" to server, "label" to label)
        fun purgeServerDone(filler: SafeFiller, count: Int, server: String): String =
            filler.fill(purgeServerDone, "count" to count, "server" to server)
        fun purgeServerNothing(filler: SafeFiller, server: String): String =
            filler.fill(purgeServerNothing, "server" to server)
        fun purged(filler: SafeFiller, player: String): String = filler.fill(purged, "player" to player)
        fun notInDatabase(filler: SafeFiller, player: String): String = filler.fill(notInDatabase, "player" to player)
        fun purgeInactiveAsk(filler: SafeFiller, count: Int, days: Int, label: String): String =
            filler.fill(purgeInactiveAsk, "count" to count, "days" to days, "label" to label)
        fun purgeInactiveDone(filler: SafeFiller, count: Int, days: Int): String =
            filler.fill(purgeInactiveDone, "count" to count, "days" to days)
        fun invalidTime(filler: SafeFiller, input: String): String = filler.fill(invalidTime, "input" to input)
        fun menusReset(filler: SafeFiller, menus: String): String = filler.fill(menusReset, "menus" to menus)
        fun menusUnknown(filler: SafeFiller, menu: String, available: String): String =
            filler.fill(menusUnknown, "menu" to menu, "available" to available)
        fun exported(filler: SafeFiller, count: Int, file: String): String =
            filler.fill(exported, "count" to count, "file" to file)
        fun exportInvalidFilename(filler: SafeFiller, input: String): String =
            filler.fill(exportInvalidFilename, "input" to input)
        fun importEssentialsAsk(filler: SafeFiller, count: Int, total: String, server: String, label: String): String =
            filler.fill(importEssentialsAsk, "count" to count, "total" to total, "server" to server, "label" to label)
        fun importEssentialsDone(filler: SafeFiller, count: Int, skipped: Int, total: String, server: String): String =
            filler.fill(importEssentialsDone, "count" to count, "skipped" to skipped, "total" to total, "server" to server)
        fun importEssentialsNothing(filler: SafeFiller, server: String): String =
            filler.fill(importEssentialsNothing, "server" to server)
    }
}
