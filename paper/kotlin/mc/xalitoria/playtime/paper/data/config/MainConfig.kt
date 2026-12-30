package mc.xalitoria.playtime.paper.data.config

import com.charleskorn.kaml.MultiLineStringStyle
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlComment
import com.charleskorn.kaml.YamlConfiguration
import com.xalitoria.util.config.DatabaseConfig
import com.xalitoria.util.kotlin.parseDuration
import com.xalitoria.util.redis.RedisConfig
import com.xalitoria.util.time.PeriodClock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Root `config.yml` model for XaliPlaytime on Paper. */
@Serializable
data class MainConfig(
    val debug: Boolean = false,
    val language: String = "en-us",
    @SerialName("server-name")
    @YamlComment(
        "The storage key this server's play time is kept under. Servers that share a database each need their own; the name in velocity.toml is",
        "easiest to follow. Needs a restart.",
    )
    val serverName: String = "server",
    @SerialName("server-display-name")
    @YamlComment(
        "Friendly display name shown to players for this server in /playtime, /playtime servers, /playtime top server, menus, and Plan.",
        "Stored in the shared database so other servers and the proxy can show it automatically. Leave empty to use server-name.",
    )
    val serverDisplayName: String = "",
    @SerialName("server-display-names")
    @YamlComment(
        "Optional local overrides mapping raw server-name -> display name (case-insensitive), e.g. survival: \"Survival\".",
        "Overrides values stored in the database and is handy for retired servers or custom formatting.",
    )
    val serverDisplayNames: Map<String, String> = emptyMap(),
    @YamlComment(
        "Set enabled: true when this server is part of a proxy network sharing a database. Each server tracks local active and AFK time",
        "under server-name while also retrieving whole-network totals, leaderboards, placeholders and API data.",
        "When false (standalone), this server is the whole network.",
    )
    val proxy: Proxy = Proxy(),
    @YamlComment("How play time is measured.")
    val counting: Counting = Counting(),
    val leaderboard: Leaderboard = Leaderboard(),
    @YamlComment(
        "XaliMenu integration: registers xaliplaytime:* catalogs, actions, conditions, completers, and activators,",
        "and keeps shipped menus in plugins/XaliPlaytime/menus (namespace xaliplaytime). Works without XaliMenu installed.",
    )
    val menu: Menu = Menu(),
    @SerialName("import")
    @YamlComment(
        "The time a player had on this server before this plugin, from the statistic that EssentialsX's /playtime shows.",
        "It is brought in once per player, the first time they join while this server has no time of theirs.",
    )
    val importing: Import = Import(),
    @YamlComment(
        "Adds the play time to Plan (Player Analytics) when it is installed: a XaliPlaytime tab on the player and server pages.",
        "Both are registered at startup, so a change here needs a restart.",
    )
    val plan: Plan = Plan(),
    val database: DatabaseConfig = DatabaseConfig(
        tablePrefix = "xaliplaytime_",
        sqlite = DatabaseConfig.Sqlite("xaliplaytime.db"),
        remote = DatabaseConfig.Remote(database = "xaliplaytime"),
    ),
    @YamlComment("Optional Redis pub/sub for cross-server cache invalidation, live session resyncs, and shared language files.")
    val redis: RedisConfig = RedisConfig(prefix = "xaliplaytime"),
    @YamlComment("Optional outgoing and incoming HTTP webhooks with authentication.")
    val webhooks: Webhooks = Webhooks(),
) {
    /** Multi-server proxy network toggle. */
    @Serializable
    data class Proxy(
        val enabled: Boolean = false,
    )

    /** Active/AFK detection intervals and anti-AFK-machine rules. */
    @Serializable
    data class Counting(
        @YamlComment(
            "Time counts only while the player did something less than this long ago (moved, looked around, chatted, built, clicked",
            "an inventory...). Longer without anything and they are AFK, and the time stops counting until they act again.",
            "Units: d, h, m, s, and mixes such as 1h 30m.",
        )
        @SerialName("afk-threshold")
        val afkThreshold: String = "30s",
        @YamlComment("How often players are checked. Not longer than afk-threshold. Short checks cost little: they read a few numbers.")
        @SerialName("check-interval")
        val checkInterval: String = "5s",
        @YamlComment("How often the time earned is written to the database, and passed to the plugins that listen for it.")
        @SerialName("save-interval")
        val saveInterval: String = "1m",
        val machines: Machines = Machines(),
    ) {
        /**
         * AFK machines (a water stream, a minecart loop, a jump bot, an auto-clicker) keep a player "active" without anyone
         * playing. Time is held back until a window of play has been judged: a window counts only if it shows several
         * kinds of activity and, when the player stayed in a small area, a deliberate one such as chatting or building.
         */
        @Serializable
        data class Machines(
            val enabled: Boolean = true,
            @YamlComment("Length of a window. Time earned in a window that fails is counted as AFK, so a longer window is stricter and slower to credit.")
            val window: String = "2m",
            @YamlComment("A player who stays within this many blocks (east-west and north-south) for the whole window is judged as standing still.")
            val radius: Int = 6,
            @YamlComment("How many kinds of activity a window needs: moving keys, looking around, chat, commands, building, clicking, inventory.")
            @SerialName("min-variety")
            val minVariety: Int = 2,
        )

        fun afkThreshold(): Duration = parseDuration("counting.afk-threshold", afkThreshold)
        fun checkInterval(): Duration = parseDuration("counting.check-interval", checkInterval)
        fun saveInterval(): Duration = parseDuration("counting.save-interval", saveInterval)
        fun machineWindow(): Duration = parseDuration("counting.machines.window", machines.window)
    }

    /** Leaderboard refresh, sizing, paging, and calendar clock settings. */
    @Serializable
    data class Leaderboard(
        @YamlComment("How often the leaderboards (/xaliplaytime top, the placeholders and the API) are brought up to date from the database.")
        val refresh: String = "5m",
        @YamlComment("Lines per page of /xaliplaytime top.")
        @SerialName("per-page")
        val perPage: Int = 10,
        @YamlComment("How many places each leaderboard keeps, for the pages, the placeholders and the API.")
        val size: Int = 100,
        @SerialName("time-zone")
        @YamlComment(
            "The clock the day, week, month and year of the leaderboards follow: a time zone such as Europe/Paris or America/New_York.",
            "Empty is the time zone of the server. A server that runs in UTC but whose players are elsewhere sets it here.",
        )
        val timeZone: String = "",
        @SerialName("week-starts-on")
        @YamlComment("The first day of a week of the leaderboards: monday (ISO 8601, the week number most calendars show) or sunday, saturday...")
        val weekStartsOn: String = "monday",
    ) {
        fun refresh(): Duration = parseDuration("leaderboard.refresh", refresh)

        /** The clock of the leaderboards; fails with the key named when a setting is wrong. */
        fun clock(): PeriodClock = PeriodClock.of(timeZone, weekStartsOn)
    }

    /** XaliMenu menu ids and shipped-menu installation settings. */
    @Serializable
    data class Menu(
        @YamlComment("Enable XaliMenu integration when XaliMenu is installed.")
        val enabled: Boolean = true,
        @YamlComment("Main playtime menu id or name opened by /playtime menu (and /playtime when open-on-root is true).")
        val main: String = "xaliplaytime:playtime",
        @YamlComment("Leaderboard menu id or name opened by /playtime menu top.")
        val top: String = "xaliplaytime:top",
        @YamlComment("Per-server breakdown menu id or name opened by /playtime menu servers.")
        val servers: String = "xaliplaytime:servers",
        @SerialName("open-on-root")
        @YamlComment("When true and XaliMenu is installed, running /playtime with no arguments opens the menu instead of printing chat info.")
        val openOnRoot: Boolean = false,
        @SerialName("write-menus")
        @YamlComment(
            "Writes missing default menu files into plugins/XaliPlaytime/menus. Existing files are never overwritten unless you run",
            "/playtime admin menus reset [menu].",
        )
        val writeMenus: Boolean = true,
    )

    /** One-time vanilla/EssentialsX playtime statistic import toggle. */
    @Serializable
    data class Import(
        @YamlComment("Minecraft does not know AFK, so the time brought in counts as all active.")
        val enable: Boolean = true,
    )

    /** Plan (Player Analytics) integration settings. */
    @Serializable
    data class Plan(
        val enable: Boolean = true,
        @YamlComment("Days shown in the table of a player's page (1 to 90).")
        val days: Int = 14,
    )

    /** Outgoing event webhook and incoming HTTP API settings. */
    @Serializable
    data class Webhooks(
        val outgoing: Outgoing = Outgoing(),
        val incoming: Incoming = Incoming(),
    ) {
        /** Outgoing webhook payload format. */
        @Serializable
        enum class Format {
            @SerialName("json") JSON,
            @SerialName("discord") DISCORD,
        }

        /** Supported HTTP authentication schemes for webhooks. */
        @Serializable
        enum class AuthType {
            @SerialName("none") NONE,
            @SerialName("bearer") BEARER,
            @SerialName("header") HEADER,
            @SerialName("basic") BASIC,
            @SerialName("hmac-sha256") HMAC_SHA256,
        }

        /** Credentials and method used to authenticate outgoing or incoming webhook requests. */
        @Serializable
        data class Auth(
            @YamlComment("Authentication method: none, bearer, header, basic, or hmac-sha256.")
            val type: AuthType = AuthType.NONE,
            @YamlComment("Token used for bearer or header auth.")
            val token: String = "",
            @SerialName("header-name")
            @YamlComment("Header name used when type is header (e.g. X-API-Key).")
            val headerName: String = "X-API-Key",
            @YamlComment("Username for basic auth.")
            val username: String = "",
            @YamlComment("Password for basic auth.")
            val password: String = "",
            @YamlComment("Shared signing secret for hmac-sha256 (sends X-XaliPlaytime-Timestamp and X-XaliPlaytime-Signature: sha256=<hex>).")
            val secret: String = "",
        ) {
            override fun toString(): String = "Auth(type=$type, headerName=$headerName)"
        }

        /** Outgoing webhook target, retry, and event filter settings. */
        @Serializable
        data class Outgoing(
            val enabled: Boolean = false,
            @YamlComment("Destination HTTPS URL (or Discord webhook URL when format is discord).")
            val url: String = "",
            @SerialName("allow-insecure-http")
            @YamlComment("Allow plain http:// URLs (for local/internal services only).")
            val allowInsecureHttp: Boolean = false,
            @YamlComment("Payload format: json (structured event payload) or discord (embed message).")
            val format: Format = Format.JSON,
            val auth: Auth = Auth(),
            @YamlComment("Event types to send (empty sends all): admin_added, admin_removed, admin_set, player_reset, server_purged, player_purged, inactive_purged, player_afk, player_active.")
            val events: List<String> = [],
            @SerialName("timeout-seconds")
            val timeoutSeconds: Int = 10,
            @SerialName("max-retries")
            val maxRetries: Int = 3,
        )

        /** Incoming HTTP listener bind address, auth, and replay-window settings. */
        @Serializable
        data class Incoming(
            val enabled: Boolean = false,
            @YamlComment("Interface to bind. Keep 127.0.0.1 unless behind a reverse proxy or firewall.")
            val host: String = "127.0.0.1",
            val port: Int = 8195,
            @YamlComment("Required authentication for incoming requests: bearer, header, basic, or hmac-sha256 (none is refused when enabled).")
            val auth: Auth = Auth(type = AuthType.BEARER),
            @SerialName("max-timestamp-skew-seconds")
            @YamlComment("Maximum clock skew accepted for hmac-sha256 X-XaliPlaytime-Timestamp headers.")
            val maxTimestampSkewSeconds: Long = 300,
        )
    }

    /** Fails with the key named when a time is unreadable or out of range, so a typo is found when the file loads. */
    fun validate() {
        val afk = counting.afkThreshold()
        val check = counting.checkInterval()
        counting.saveInterval()
        counting.machineWindow()
        require(afk > Duration.ZERO) { "counting.afk-threshold must be more than 0s" }
        require(check >= 1.seconds / 4) { "counting.check-interval must be at least a quarter of a second" }
        require(check <= afk) { "counting.check-interval must not be longer than counting.afk-threshold, or AFK would go unseen" }
        require(counting.saveInterval() > Duration.ZERO) { "counting.save-interval must be more than 0s" }
        require(counting.machines.radius >= 1) { "counting.machines.radius must be at least 1" }
        require(counting.machines.minVariety in 1..MAX_VARIETY) { "counting.machines.min-variety must be from 1 to $MAX_VARIETY" }
        require(leaderboard.refresh() > Duration.ZERO) { "leaderboard.refresh must be more than 0s" }
        leaderboard.clock()
        require(leaderboard.perPage >= 1) { "leaderboard.per-page must be at least 1" }
        require(leaderboard.size >= 1) { "leaderboard.size must be at least 1" }
        require(serverName.isNotBlank() && serverName.length <= MAX_SERVER_NAME) { "server-name must be from 1 to $MAX_SERVER_NAME characters" }
        require(serverDisplayName.length <= MAX_SERVER_DISPLAY_NAME) { "server-display-name must be at most $MAX_SERVER_DISPLAY_NAME characters" }
        for ((key, value) in serverDisplayNames) {
            require(key.isNotBlank() && key.length <= MAX_SERVER_NAME) { "server-display-names key '$key' must be 1 to $MAX_SERVER_NAME characters" }
            require(value.length <= MAX_SERVER_DISPLAY_NAME) { "server-display-names['$key'] must be at most $MAX_SERVER_DISPLAY_NAME characters" }
        }
        require(plan.days in 1..90) { "plan.days must be from 1 to 90" }
        require(redis.port in 1..65535) { "redis.port must be between 1 and 65535" }
        require(redis.prefix.isNotBlank()) { "redis.prefix must not be blank" }
        require(webhooks.outgoing.timeoutSeconds >= 1) { "webhooks.outgoing.timeout-seconds must be at least 1" }
        require(webhooks.outgoing.maxRetries in 0..10) { "webhooks.outgoing.max-retries must be between 0 and 10" }
        require(webhooks.incoming.port in 1..65535) { "webhooks.incoming.port must be between 1 and 65535" }
        require(webhooks.incoming.maxTimestampSkewSeconds >= 1) { "webhooks.incoming.max-timestamp-skew-seconds must be at least 1" }
    }

    companion object {
        /** Kinds of activity there are. */
        const val MAX_VARIETY = 7

        /** The length of the server column. */
        const val MAX_SERVER_NAME = 64

        /** The length of the server display_name column. */
        const val MAX_SERVER_DISPLAY_NAME = 128

        /** YAML codec without column-80 scalar wrapping and with clean literal multiline blocks. */
        val YAML: Yaml = Yaml(
            configuration = YamlConfiguration(
                strictMode = false,
                encodeDefaults = true,
                breakScalarsAt = Int.MAX_VALUE,
                multiLineStringStyle = MultiLineStringStyle.Literal,
            ),
        )
    }
}
