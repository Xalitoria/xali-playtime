package mc.xalitoria.playtime.paper.data.config

import com.charleskorn.kaml.YamlComment
import com.xalitoria.util.serial.message.State
import com.xalitoria.util.strings.CommandMessages
import com.xalitoria.util.strings.Heading
import com.xalitoria.util.strings.PageMeta
import com.xalitoria.util.strings.Pager
import com.xalitoria.util.strings.PeriodLabels
import com.xalitoria.util.strings.SafeFiller
import com.xalitoria.util.strings.TimeWords
import com.xalitoria.util.time.Period
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** What every heading starts with: the same colors in every Xali plugin. */
private const val HEAD = "${Heading.PREFIX}PLAYTIME${Heading.SUFFIX}"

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
    /** General command, reload, and error templates. */
    @Serializable
    data class Commands(
        @SerialName("no-permission")
        val noPermission: String = CommandMessages.NO_PERMISSION,
        @SerialName("player-only")
        val playerOnly: String = CommandMessages.PLAYER_ONLY,
        @SerialName("player-not-found")
        @YamlComment("Placeholders: {player}")
        private val playerNotFound: String = CommandMessages.PLAYER_NOT_FOUND,
        @SerialName("unexpected-error")
        val unexpectedError: String = CommandMessages.UNEXPECTED_ERROR,
        val reload: String = "Configuration reloaded; online players were saved and the database reconnected.",
        @SerialName("reload-failed")
        @YamlComment("Placeholders: {reason}")
        private val reloadFailed: String = CommandMessages.RELOAD_FAIL,
        @SerialName("menu-unavailable")
        val menuUnavailable: String = "The playtime menu is unavailable (XaliMenu is not installed or menu.enabled is false).",
        @YamlComment("Shown when /<command> admin debug toggles debug logging.")
        val debug: State = State(CommandMessages.DEBUG_ON, CommandMessages.DEBUG_OFF),
    ) {
        fun playerNotFound(filler: SafeFiller, name: String): String = filler.fill(playerNotFound, "player" to name)
        fun reloadFailed(filler: SafeFiller, reason: String): String = filler.fill(reloadFailed, "reason" to reason)
    }

    /** `/playtime help` player and admin command usage lines. */
    @Serializable
    data class Help(
        val header: String = "$HEAD ${CommandMessages.HELP_TITLE}",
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

    /** `/playtime info` summary and breakdown templates. */
    @Serializable
    data class Info(
        @YamlComment(
            "Every line in `info` (and `servers`) shares all player/scope placeholders:",
            "{player}, {server}, {server_id}, {active}, {afk}, {total}, {connected},",
            "{day}, {week}, {month}, {year}, {rolling_day}, {rolling_week}, {rolling_month}, {rolling_year},",
            "{afk_day}, {afk_week}, {afk_month}, {afk_year}, {position}, {joins}, {first_seen}, {last_seen}, {servers},",
            "{server_active}, {server_afk}, {server_total}, {server_connected}, {server_position},",
            "{network_active}, {network_afk}, {network_total}, {network_connected}, {network_position}, {label}, {command}.",
            "Leave any line empty \"\" to omit it.",
        )
        private val header: String = "$HEAD &d{player}",
        @SerialName("server-title")
        @YamlComment("Heading printed above a server's `summary` in proxy mode and /playtime servers. Supports all info placeholders (for that server).")
        private val serverTitle: String = "&a{server}:",
        @SerialName("network-title")
        @YamlComment("Heading printed above the network `summary` in proxy mode and /playtime servers. Supports all info placeholders (for the network).")
        private val networkTitle: String = "&bNetwork:",
        @YamlComment("Time breakdown reused by standalone, proxy server/network views, and /playtime servers. Default placeholders: {active}, {afk}, {total}")
        private val summary: String = """
            &7- Active: &f{active}
            &7- AFK: &f{afk}
            &7- Total: &f{total}
        """.trimIndent(),
        @YamlComment("Calendar period breakdown reused for standalone, server, and network views. Default placeholders: {day}, {week}, {month}, {year}")
        private val periods: String = """
            &7- Today: &f{day}
            &7- Weekly: &f{week}
            &7- Monthly: &f{month}
            &7- Yearly: &f{year}
        """.trimIndent(),
        @YamlComment("Shown when the player is on the leaderboard. Default placeholder: {position}")
        private val position: String = "&7- Position: &f#{position}",
        @YamlComment("Player metadata shown at the bottom of /playtime info. Default placeholders: {joins}, {first_seen}, {last_seen}")
        private val details: String = "&7Joined &f{joins|number} {joins|plural:time,times} &7- First seen &f{first_seen}",
        @SerialName("afk-now")
        private val afkNow: String = "&7Away from keyboard right now.",
        @SerialName("not-played")
        @YamlComment("Placeholders: {player}, {label}")
        private val notPlayed: String = "{player} has no play time yet.",
        @YamlComment("Optional bottom line (leave empty \"\" to omit). Supports all info placeholders, {label}, and {command}.")
        private val footer: String = "",
    ) {
        /** Shared placeholder values available to every template in `info` and `servers`. */
        data class Values(
            val player: String = "",
            val server: String = "",
            val serverId: String = "",
            val active: String = "",
            val afk: String = "",
            val total: String = "",
            val connected: String = "",
            val day: String = "",
            val week: String = "",
            val month: String = "",
            val year: String = "",
            val rollingDay: String = "",
            val rollingWeek: String = "",
            val rollingMonth: String = "",
            val rollingYear: String = "",
            val afkDay: String = "",
            val afkWeek: String = "",
            val afkMonth: String = "",
            val afkYear: String = "",
            val position: Int = 0,
            val joins: Int = 0,
            val firstSeen: String = "",
            val lastSeen: String = "",
            val servers: Int = 0,
            val serverActive: String = "",
            val serverAfk: String = "",
            val serverTotal: String = "",
            val serverConnected: String = "",
            val serverPosition: Int = 0,
            val networkActive: String = "",
            val networkAfk: String = "",
            val networkTotal: String = "",
            val networkConnected: String = "",
            val networkPosition: Int = 0,
            val label: String = "",
            val command: String = "",
        ) {
            internal fun fill(filler: SafeFiller, template: String): String {
                if (template.isBlank()) return ""
                return filler.fillExcept(
                    template,
                    RAW_KEYS,
                    "player"    to player,
                    "server"    to server,
                    "server_id" to serverId,
                    "active"    to active,
                    "afk"       to afk,
                    "total"     to total,
                    "connected" to connected,
                    "day"   to day,
                    "week"  to week,
                    "month" to month,
                    "year"  to year,
                    "rolling_day"   to rollingDay,
                    "rolling_week"  to rollingWeek,
                    "rolling_month" to rollingMonth,
                    "rolling_year"  to rollingYear,
                    "afk_day"   to afkDay,
                    "afk_week"  to afkWeek,
                    "afk_month" to afkMonth,
                    "afk_year"  to afkYear,
                    "position"   to (if (position > 0) position else ""),
                    "joins"      to joins,
                    "first_seen" to firstSeen,
                    "last_seen"  to lastSeen,
                    "servers"    to servers,
                    "server_active"    to serverActive,
                    "server_afk"       to serverAfk,
                    "server_total"     to serverTotal,
                    "server_connected" to serverConnected,
                    "server_position"  to (if (serverPosition > 0) serverPosition else ""),
                    "network_active"    to networkActive,
                    "network_afk"       to networkAfk,
                    "network_total"     to networkTotal,
                    "network_connected" to networkConnected,
                    "network_position"  to (if (networkPosition > 0) networkPosition else ""),
                    "label"   to label,
                    "command" to command.filterNot { it in "'\"\\<>\r\n" },
                )
            }

            companion object {
                private val RAW_KEYS = setOf("server", "command")
            }
        }

        fun header(filler: SafeFiller, values: Values): String = values.fill(filler, header)
        fun header(filler: SafeFiller, player: String): String = header(filler, Values(player = player))
        fun serverTitle(filler: SafeFiller, values: Values): String = values.fill(filler, serverTitle)
        fun serverTitle(filler: SafeFiller, server: String): String = serverTitle(filler, Values(server = server))
        fun networkTitle(filler: SafeFiller, values: Values): String = values.fill(filler, networkTitle)
        fun summary(filler: SafeFiller, values: Values): String = values.fill(filler, summary)
        fun periods(filler: SafeFiller, values: Values): String = values.fill(filler, periods)
        fun position(filler: SafeFiller, values: Values): String = values.fill(filler, position)
        fun details(filler: SafeFiller, values: Values): String = values.fill(filler, details)
        fun afkNow(filler: SafeFiller, values: Values): String = values.fill(filler, afkNow)
        fun notPlayed(filler: SafeFiller, player: String, label: String = ""): String =
            filler.fill(notPlayed, "player" to player, "label" to label)
        fun footer(filler: SafeFiller, values: Values): String = values.fill(filler, footer)
    }

    /** `/playtime servers` per-server playtime listing templates. */
    @Serializable
    data class Servers(
        @YamlComment("Supports all `info` placeholders (for the network), plus {label} and {command}. Leave empty \"\" to omit.")
        private val header: String = "$HEAD &d{player} &7- Servers",
        @YamlComment("Supports all `info` placeholders, plus {label} and {command}.")
        private val empty: String = "&7No per-server play time recorded yet.",
        @YamlComment("Optional bottom line (leave empty \"\" to omit). Supports all `info` placeholders, plus {label} and {command}.")
        private val footer: String = "",
    ) {
        fun header(filler: SafeFiller, values: Info.Values): String = values.fill(filler, header)
        fun header(filler: SafeFiller, player: String): String = header(filler, Info.Values(player = player))
        fun empty(filler: SafeFiller, values: Info.Values): String = values.fill(filler, empty)
        fun footer(filler: SafeFiller, values: Info.Values): String = values.fill(filler, footer)
    }

    /** `/playtime top` paged leaderboard templates. */
    @Serializable
    data class Top(
        @YamlComment(
            "Placeholders: {scope} (from `top.scopes.*`), {scope_key} (`server`|`network`), {period} (from `periods.*`), {period_key},",
            "{server}, {server_id}, {label}, {previous_page}, {current_page}, {next_page}, {last_page}, {per_page}, {elements}.",
            "For page buttons, {command} is this leaderboard's command without the page, as in",
            "<click:run_command:'/{command} {next_page}'>>></click> (also available in `footer`, `entry`, `yours`, and `empty`).",
        )
        private val header: String = "$HEAD &dMost active{scope}, {period} &7({current_page}/{last_page})",
        @YamlComment("Scope text substituted into `{scope}` of `top.*`.")
        val scopes: Scopes = Scopes(),
        @YamlComment("One leaderboard row. Placeholders: {position}, {player}, {time}, plus all `top.header` placeholders ({command}, {label}, {scope}, {period}, {server}, ...).")
        private val entry: String = "&d#{position} &f{player} &7- {time}",
        @YamlComment("Shown when the leaderboard is empty. Supports all `top.header` placeholders.")
        private val empty: String = "&7Nobody has played yet.",
        @YamlComment("Optional line showing the viewer's own rank when on the board (leave empty \"\" to omit). Placeholders: {position}, {player}, {time}, plus all `top.header` placeholders.")
        private val yours: String = "",
        @YamlComment("Optional bottom line (leave empty \"\" to omit). Supports all `top.header` placeholders, including {command} and page buttons.")
        private val footer: String = "",
    ) {
        /** Shared leaderboard view placeholders available to `header`, `entry`, `empty`, `yours`, and `footer`. */
        data class Context(
            val page: PageMeta,
            val scope: String,
            val scopeKey: String = "",
            val period: String,
            val periodKey: String = "",
            val server: String = "",
            val serverId: String = "",
            val label: String = "",
            val command: String = "",
        ) {
            internal fun fill(filler: SafeFiller, template: String, vararg extra: Pair<String, Any?>): String {
                if (template.isBlank()) return ""
                return filler.fillPageExcept(
                    template,
                    RAW_KEYS,
                    page,
                    command,
                    "scope"      to scope,
                    "scope_key"  to scopeKey,
                    "period"     to period,
                    "period_key" to periodKey,
                    "server"     to server,
                    "server_id"  to serverId,
                    "label"      to label,
                    *extra,
                )
            }

            companion object {
                private val RAW_KEYS = setOf("scope", "period", "server")
            }
        }

        /** Scope labels used when formatting standalone, server, or network `/playtime top` headings. */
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

        fun header(filler: SafeFiller, context: Context): String = context.fill(filler, header)

        fun header(filler: SafeFiller, pager: Pager<*>, scopeText: String, periodText: String, command: String): String =
            header(filler, Context(PageMeta.of(pager), scope = scopeText, period = periodText, command = command))

        fun entry(filler: SafeFiller, position: Int, player: String, time: String, context: Context): String =
            context.fill(
                filler,
                entry,
                "position" to position,
                "player"   to player,
                "time"     to time,
            )

        fun entry(filler: SafeFiller, position: Int, player: String, time: String): String {
            if (entry.isBlank()) return ""
            return filler.fill(
                entry,
                "position" to position,
                "player"   to player,
                "time"     to time,
            )
        }

        fun empty(filler: SafeFiller, context: Context): String = context.fill(filler, empty)

        fun yours(filler: SafeFiller, position: Int, player: String, time: String, context: Context): String =
            context.fill(
                filler,
                yours,
                "position" to position,
                "player"   to player,
                "time"     to time,
            )

        fun footer(filler: SafeFiller, context: Context): String = context.fill(filler, footer)

        fun footer(filler: SafeFiller, pager: Pager<*>, scopeText: String, periodText: String, command: String): String =
            footer(filler, Context(PageMeta.of(pager), scope = scopeText, period = periodText, command = command))
    }

    /** Display names for each leaderboard [com.xalitoria.util.time.Period]. */
    @Serializable
    data class Periods(
        val day: String = PeriodLabels.DAY,
        val week: String = PeriodLabels.WEEK,
        val month: String = PeriodLabels.MONTH,
        val year: String = PeriodLabels.YEAR,
        @SerialName("rolling-day")
        val rollingDay: String = PeriodLabels.ROLLING_DAY,
        @SerialName("rolling-week")
        val rollingWeek: String = PeriodLabels.ROLLING_WEEK,
        @SerialName("rolling-month")
        val rollingMonth: String = PeriodLabels.ROLLING_MONTH,
        @SerialName("rolling-year")
        val rollingYear: String = PeriodLabels.ROLLING_YEAR,
        val all: String = PeriodLabels.ALL,
    ) {
        fun of(period: Period): String = when (period) {
            DAY           -> day
            WEEK          -> week
            MONTH         -> month
            YEAR          -> year
            ROLLING_DAY   -> rollingDay
            ROLLING_WEEK  -> rollingWeek
            ROLLING_MONTH -> rollingMonth
            ROLLING_YEAR  -> rollingYear
            ALL           -> all
        }
    }

    /** Administrator adjustment, purge, import, export, and menu reset templates. */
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
        val menusUnavailable: String = CommandMessages.MENUS_UNAVAILABLE,
        @SerialName("menus-reset")
        @YamlComment("Placeholders: {menus}")
        private val menusReset: String = CommandMessages.MENUS_RESET,
        @SerialName("menus-up-to-date")
        val menusUpToDate: String = CommandMessages.MENUS_CURRENT,
        @SerialName("menus-unknown")
        @YamlComment("Placeholders: {menu}, {available}")
        private val menusUnknown: String = CommandMessages.MENUS_UNKNOWN,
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
        fun added(filler: SafeFiller, player: String, amount: String, total: String): String = filler.fill(
            added,
            "player" to player,
            "amount" to amount,
            "total"  to total,
        )
        fun removed(filler: SafeFiller, player: String, amount: String, total: String): String = filler.fill(
            removed,
            "player" to player,
            "amount" to amount,
            "total"  to total,
        )
        fun removedLess(filler: SafeFiller, player: String, amount: String, total: String): String = filler.fill(
            removedLess,
            "player" to player,
            "amount" to amount,
            "total"  to total,
        )
        fun set(filler: SafeFiller, player: String, here: String, total: String): String = filler.fill(
            set,
            "player" to player,
            "here"   to here,
            "total"  to total,
        )
        fun reset(filler: SafeFiller, player: String): String = filler.fill(reset, "player" to player)
        fun purgeServerAsk(filler: SafeFiller, server: String, label: String): String =
            filler.fill(purgeServerAsk, "server" to server, "label" to label)
        fun purgeServerDone(filler: SafeFiller, count: Int, server: String): String =
            filler.fill(purgeServerDone, "count" to count, "server" to server)
        fun purgeServerNothing(filler: SafeFiller, server: String): String =
            filler.fill(purgeServerNothing, "server" to server)
        fun purged(filler: SafeFiller, player: String): String = filler.fill(purged, "player" to player)
        fun notInDatabase(filler: SafeFiller, player: String): String = filler.fill(notInDatabase, "player" to player)
        fun purgeInactiveAsk(filler: SafeFiller, count: Int, days: Int, label: String): String = filler.fill(
            purgeInactiveAsk,
            "count" to count,
            "days"  to days,
            "label" to label,
        )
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
            filler.fillExcept(
                importEssentialsAsk,
                setOf("server"),
                "count"  to count,
                "total"  to total,
                "server" to server,
                "label"  to label,
            )
        fun importEssentialsDone(filler: SafeFiller, count: Int, skipped: Int, total: String, server: String): String =
            filler.fillExcept(
                importEssentialsDone,
                setOf("server"),
                "count"   to count,
                "skipped" to skipped,
                "total"   to total,
                "server"  to server,
            )
        fun importEssentialsNothing(filler: SafeFiller, server: String): String =
            filler.fillExcept(importEssentialsNothing, setOf("server"), "server" to server)
    }
}
