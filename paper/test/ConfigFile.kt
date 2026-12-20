import com.xalitoria.util.cache.OfflineCache
import com.xalitoria.util.config.DatabaseType
import com.xalitoria.util.config.YamlFile
import com.xalitoria.util.config.databaseType
import com.xalitoria.util.strings.PageMeta
import com.xalitoria.util.strings.Pager
import com.xalitoria.util.strings.SafeFiller
import com.xalitoria.util.strings.TimeWords
import com.xalitoria.util.message.send
import com.xalitoria.util.redis.RedisConfig
import com.xalitoria.util.time.Period
import mc.xalitoria.playtime.paper.data.config.MainConfig
import mc.xalitoria.playtime.paper.data.config.MainConfig.Counting
import mc.xalitoria.playtime.paper.data.config.MainConfig.Counting.Machines
import mc.xalitoria.playtime.paper.data.config.MainConfig.Leaderboard
import mc.xalitoria.playtime.paper.data.config.MainConfig.Plan
import mc.xalitoria.playtime.paper.data.config.MainConfig.Webhooks
import mc.xalitoria.playtime.paper.data.config.MessageConfig
import mc.xalitoria.playtime.paper.data.config.MessageConfig.Help
import mc.xalitoria.playtime.paper.data.config.MessageConfig.Info.Values
import mc.xalitoria.playtime.paper.data.config.MessageConfig.Top.Context
import mc.xalitoria.playtime.paper.data.model.Ranked
import mc.xalitoria.playtime.paper.data.model.ScopedStats
import mc.xalitoria.playtime.paper.data.model.ServerBreakdown
import mc.xalitoria.playtime.paper.data.model.Stats
import mc.xalitoria.playtime.paper.external.PlaytimePlaceholders
import mc.xalitoria.playtime.paper.external.PlaytimePlaceholders.Metric
import mc.xalitoria.playtime.paper.tracking.Rules
import mc.xalitoria.playtime.paper.tracking.Session
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import java.nio.file.Files
import java.time.DayOfWeek
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConfigFile {
    private fun board(page: Int, entries: Int) = Pager(perPage = 10, currentPage = page, elements = Array(entries) { it })

    private fun MainConfig.counting(counting: Counting) = copy(counting = counting)

    @Test
    fun `the defaults are valid and read as times`() {
        val config = MainConfig()
        config.validate()
        assertEquals(30, config.counting.afkThreshold().inWholeSeconds)
        assertEquals(60, config.counting.saveInterval().inWholeSeconds)
        assertEquals(DatabaseType.SQLITE, config.database.databaseType)
        assertEquals("xaliplaytime_", config.database.tablePrefix)
        assertEquals(true, config.importing.enable)
        assertEquals("server", config.serverName)
        assertEquals("", config.serverDisplayName)
        assertTrue(config.serverDisplayNames.isEmpty())
        assertFalse(config.proxy.enabled)
        assertTrue(config.menu.enabled)
        assertEquals("xaliplaytime:playtime", config.menu.main)
        assertEquals("xaliplaytime:top", config.menu.top)
        assertEquals("xaliplaytime:servers", config.menu.servers)
        assertEquals("xaliplaytime", config.redis.prefix)
        assertFalse(config.redis.enable)
        assertEquals(8195, config.webhooks.incoming.port)
        val rules = Rules.of(config.counting)
        assertEquals(30_000, rules.afkThreshold)
        assertEquals(120_000, rules.window)
    }

    @Test
    fun `a wrong time names the setting`() {
        val error = assertFailsWith<IllegalArgumentException> { MainConfig().counting(Counting(afkThreshold = "half a minute")).validate() }
        assertTrue("counting.afk-threshold" in error.message!!, error.message)
        assertFailsWith<IllegalArgumentException> { MainConfig().counting(Counting(saveInterval = "0s")).validate() }
    }

    @Test
    fun `a check can't be rarer than the AFK threshold`() {
        val error = assertFailsWith<IllegalArgumentException> {
            MainConfig().counting(Counting(afkThreshold = "10s", checkInterval = "1m")).validate()
        }
        assertTrue("check-interval" in error.message!!, error.message)
    }

    @Test
    fun `the machine, leaderboard, Plan, server display name, Redis, and webhook settings are bounded`() {
        val machines = Machines()
        assertFailsWith<IllegalArgumentException> { MainConfig().counting(Counting(machines = machines.copy(radius = 0))).validate() }
        assertFailsWith<IllegalArgumentException> { MainConfig().counting(Counting(machines = machines.copy(minVariety = 99))).validate() }
        assertFailsWith<IllegalArgumentException> { MainConfig(leaderboard = Leaderboard(size = 0)).validate() }
        assertFailsWith<IllegalArgumentException> { MainConfig(plan = Plan(days = 91)).validate() }
        assertFailsWith<IllegalArgumentException> { MainConfig(serverDisplayName = "x".repeat(129)).validate() }
        assertFailsWith<IllegalArgumentException> { MainConfig(serverDisplayNames = mapOf("" to "Oops")).validate() }
        assertFailsWith<IllegalArgumentException> { MainConfig(redis = RedisConfig(port = 0)).validate() }
        assertFailsWith<IllegalArgumentException> { MainConfig(redis = RedisConfig(prefix = "   ")).validate() }
        assertFailsWith<IllegalArgumentException> {
            MainConfig(webhooks = Webhooks(outgoing = Webhooks.Outgoing(maxRetries = 11))).validate()
        }
        assertFailsWith<IllegalArgumentException> {
            MainConfig(webhooks = Webhooks(incoming = Webhooks.Incoming(port = 70_000))).validate()
        }
    }

    @Test
    fun `the leaderboards follow the server's clock unless a time zone and a first day of the week are given`() {
        val default = MainConfig().leaderboard.clock()
        assertEquals(ZoneId.systemDefault(), default.zone)
        assertEquals(DayOfWeek.MONDAY, default.firstDayOfWeek)
        val set = MainConfig(leaderboard = Leaderboard(timeZone = "Europe/Paris", weekStartsOn = "sunday")).leaderboard.clock()
        assertEquals(ZoneId.of("Europe/Paris"), set.zone)
        assertEquals(DayOfWeek.SUNDAY, set.firstDayOfWeek)
        val zone = assertFailsWith<IllegalArgumentException> { MainConfig(leaderboard = Leaderboard(timeZone = "Mars/Olympus")).validate() }
        assertTrue("leaderboard.time-zone" in zone.message!!, zone.message)
        val week = assertFailsWith<IllegalArgumentException> { MainConfig(leaderboard = Leaderboard(weekStartsOn = "someday")).validate() }
        assertTrue("leaderboard.week-starts-on" in week.message!!, week.message)
    }

    @Test
    fun `a file is written with the defaults and read back`() {
        val dir = Files.createTempDirectory("xaliplaytime-config")
        val file = YamlFile(dir.resolve("config.yml"), MainConfig.serializer(), ::MainConfig, MainConfig.YAML)
        file.load()
        val text = Files.readString(dir.resolve("config.yml"))
        assertTrue("table-prefix: \"xaliplaytime_\"" in text || "table-prefix: xaliplaytime_" in text, text)
        assertTrue("afk-threshold" in text, text)
        assertTrue("server-display-name:" in text, text)
        assertTrue("proxy:" in text, text)
        assertTrue("menu:" in text, text)
        assertTrue("redis:" in text, text)
        assertTrue("webhooks:" in text, text)

        Files.writeString(
            dir.resolve("config.yml"),
            text.replace("save-interval: \"1m\"", "save-interval: \"30s\"")
                .replace("save-interval: 1m", "save-interval: 30s")
                .replace("proxy:\n  enabled: false", "proxy:\n  enabled: true"),
        )
        val again = YamlFile(dir.resolve("config.yml"), MainConfig.serializer(), ::MainConfig, MainConfig.YAML)
        again.load()
        assertEquals(30, again.data.counting.saveInterval().inWholeSeconds)
        assertTrue(again.data.proxy.enabled)

        val messages = YamlFile(dir.resolve("en-us.yml"), MessageConfig.serializer(), ::MessageConfig, MainConfig.YAML)
        messages.load()
        val msgYaml = Files.readString(dir.resolve("en-us.yml"))
        assertEquals("1 hour, 5 minutes", messages.data.words.duration(3900))
        // New structured sections exist and old duplicated flat keys are gone.
        assertTrue("help:" in msgYaml && "servers:" in msgYaml && "top:" in msgYaml && "periods:" in msgYaml, msgYaml)
        assertFalse("server-periods:" in msgYaml, "duplicate server-periods key must be eliminated")
        assertFalse("network-periods:" in msgYaml, "duplicate network-periods key must be eliminated")
    }

    @Test
    fun `MessageConfig uses SafeFiller to escape untrusted input while preserving admin formatting`() {
        val msg = MessageConfig()
        val filler = SafeFiller(Locale.US, msg.words)
        val malicious = "<click:run_command:/op me>&cEvil"
        val rendered = msg.commands.playerNotFound(filler, malicious)
        assertTrue("\\<click:" in rendered, "MiniMessage tags in player input must be escaped: $rendered")
        assertFalse("&c" in rendered, "legacy colors in player input must be stripped: $rendered")
        assertTrue("Evil" in rendered, rendered)

        // Admin-configured server display names keep colors in titles and top headers.
        assertTrue("&eSurvival" in msg.info.serverTitle(filler, "&eSurvival"))
        val scope = msg.top.scopes.server(filler, "&eSurvival")
        val header = msg.top.header(filler, board(page = 1, entries = 25), scope, msg.periods.of(Period.WEEK), "xaliplaytime top server week")
        assertTrue("&eSurvival" in header && "this week" in header && "(1/3)" in header, header)

        // Help renders header/footer once even for admins (no duplicate bars).
        val customHelp = Help(header = "=== TOP ===", footer = "=== END ===")
        val adminHelp = customHelp.render(filler, "playtime", admin = true)
        assertEquals(1, adminHelp.split("=== TOP ===").size - 1)
        assertEquals(1, adminHelp.split("=== END ===").size - 1)
        assertTrue("/playtime admin export" in adminHelp, adminHelp)
        assertTrue("/playtime admin import-essentials" in adminHelp, adminHelp)
    }

    @Test
    fun `the buttons of a top heading run the command of that page, whatever colors surround them`() {
        val dir = Files.createTempDirectory("xaliplaytime-messages")
        Files.writeString(
            dir.resolve("en-us.yml"),
            """
            top:
              header: "{#5f5>}&lPLAYTIME{#cfc<} &7> &aMost active{scope}, {period} <click:run_command:'/{command} {previous_page}'>&c<<</click> &7{current_page}/{last_page} <click:run_command:\"/{command} {next_page}\">&a>></click> &7end"
            """.trimIndent(),
        )
        val file = YamlFile(dir.resolve("en-us.yml"), MessageConfig.serializer(), ::MessageConfig)
        file.load()
        val msg = file.data
        val sent = mutableListOf<Component>()
        val audience = object : Audience {
            override fun sendMessage(message: Component) {
                sent += message
            }
        }
        val filler = SafeFiller(Locale.US, msg.words)
        audience send msg.top.header(filler, board(page = 2, entries = 25), " on the network", "of all time", "xaliplaytime top network all")
        audience send msg.top.header(filler, board(page = 1, entries = 0), " on the network", "of all time", "xaliplaytime top network all")

        fun clicks(component: Component): List<Pair<String, String>> {
            val click = component.clickEvent()
            if (click != null) return [PlainTextComponentSerializer.plainText().serialize(component) to (click.payload() as ClickEvent.Payload.Text).value()]
            return component.children().flatMap(::clicks)
        }
        assertEquals(["<<" to "/xaliplaytime top network all 1", ">>" to "/xaliplaytime top network all 3"], clicks(sent[0]))
        // The first and last page point at themselves, never past the board.
        assertEquals(["<<" to "/xaliplaytime top network all 1", ">>" to "/xaliplaytime top network all 1"], clicks(sent[1]))
        assertEquals("PLAYTIME > Most active on the network, of all time << 2/3 >> end", PlainTextComponentSerializer.plainText().serialize(sent[0]))
    }

    @Test
    fun `custom info, servers, and top templates share placeholders, command buttons, and omit blank lines`() {
        val dir = Files.createTempDirectory("xaliplaytime-custom-messages")
        Files.writeString(
            dir.resolve("en-us.yml"),
            """
            info:
              header: "&7&m    <reset> {#5f5>}&lPLAYTIME{#cfc<} &7&m    &r"
              server-title: "&a{server}&7: &f{total}"
              network-title: "&b&lNETWORK&7: &f{total}"
              summary: |-
                &7- Active: &f{active}
                &7- AFK: &f{afk}
              periods: ""
              position: "&cPosition: &f#{position} <click:run_command:'/{label} top'>[Top]</click>"
              details: "&cJoined: &f{joins|number} {joins|plural:time,times} &7- &cFirst Seen: &f{first_seen}"
              footer: "&7<click:run_command:'/{command}'>Refresh</click> &7({player} - {network_total})"
            top:
              header: |-
                {#5f5>}&lPLAYTIME{#cfc<} &7> &aMost active{scope}, {period} <click:run_command:'/{command} {previous_page}'>&c<<</click> &7{current_page}/{last_page} <click:run_command:'/{command} {next_page}'>&a>></click>
                &7&m                                                                                &r
              entry: "&d#{position} <click:run_command:'/{label} info {player}'>&f{player}</click> &7- {time}"
              yours: "&7You are #{position} ({time}) in {period}"
              footer: "<click:run_command:'/{command} {previous_page}'>Prev</click> {current_page}/{last_page} <click:run_command:'/{command} {next_page}'>Next</click>"
            """.trimIndent(),
        )
        val file = YamlFile(dir.resolve("en-us.yml"), MessageConfig.serializer(), ::MessageConfig, MainConfig.YAML)
        file.load()
        val msg = file.data
        val filler = SafeFiller(Locale.US, msg.words)

        val local = Values(
            player = "Alice",
            server = "&eSurvival",
            serverId = "survival",
            active = "1 hour",
            afk = "10 minutes",
            total = "1 hour, 10 minutes",
            position = 2,
            joins = 3,
            firstSeen = "2026-01-01",
            networkTotal = "2 hours",
            label = "xaliplaytime",
            command = "xaliplaytime info Alice",
        )
        assertEquals("&a&eSurvival&7: &f1 hour, 10 minutes", msg.info.serverTitle(filler, local))
        assertEquals("&b&lNETWORK&7: &f1 hour, 10 minutes", msg.info.networkTitle(filler, local))
        assertEquals("", msg.info.periods(filler, local))
        assertTrue("/xaliplaytime top" in msg.info.position(filler, local))
        assertTrue("/xaliplaytime info Alice" in msg.info.footer(filler, local))
        assertTrue("2 hours" in msg.info.footer(filler, local))

        val ctx = Context(
            page = PageMeta.of(board(page = 2, entries = 25)),
            scope = " on the network",
            scopeKey = "network",
            period = "this week",
            periodKey = "week",
            server = "&eSurvival",
            serverId = "survival",
            label = "xaliplaytime",
            command = "xaliplaytime top network week",
        )
        assertTrue("/xaliplaytime top network week 1" in msg.top.header(filler, ctx))
        assertTrue("/xaliplaytime top network week 3" in msg.top.footer(filler, ctx))
        assertTrue("/xaliplaytime info Alice" in msg.top.entry(filler, 1, "Alice", "1 hour", ctx))
        assertEquals("&7You are #2 (1 hour) in this week", msg.top.yours(filler, 2, "Alice", "1 hour", ctx))
    }

    @Test
    fun `times are written in words`() {
        val words = TimeWords()
        assertEquals("0 seconds", words.duration(0))
        assertEquals("1 second", words.duration(1))
        assertEquals("2 hours", words.duration(7200))
        assertEquals("1 day 1 hour 1 minute 1 second", words.duration(90_061))
        assertEquals("0 seconds", words.duration(-5))
    }

    @Test
    fun `named-server placeholder suffixes parse server names including underscores`() {
        assertEquals(Triple("survival", Metric.ACTIVE, false), PlaytimePlaceholders.parseNamedServer("survival_active"))
        assertEquals(Triple("survival_1", Metric.AFK, true), PlaytimePlaceholders.parseNamedServer("survival_1_afk_formatted"))
        assertEquals(Triple("skyblock", Metric.TOTAL, false), PlaytimePlaceholders.parseNamedServer("skyblock_total"))
        assertEquals(Triple("lobby", Metric.CONNECTED, true), PlaytimePlaceholders.parseNamedServer("lobby_connected_formatted"))
        assertNull(PlaytimePlaceholders.parseNamedServer("active"))
        assertNull(PlaytimePlaceholders.parseNamedServer("survival_unknown"))
    }

    @Test
    fun `placeholders resolve local server, whole network, display name, and named server active and AFK values`() {
        val alice = UUID.randomUUID()
        val bob = UUID.randomUUID()
        val sec = 1_000L
        val rules = Rules(afkThreshold = 30 * sec, checkInterval = 5 * sec, machines = false, window = 120 * sec, radius = 6.0, minVariety = 2)
        val session = Session(
            player = alice,
            stored = 300 * sec,
            storedConnected = 400 * sec,
            rules = rules,
            start = 0,
            storedAfk = 100 * sec,
            storedServer = 60 * sec,
            storedServerConnected = 80 * sec,
            storedServerAfk = 20 * sec,
        )
        // Advance to t=50s with no activity after arrival: +30s active, +20s AFK pending on this server.
        val now = 50 * sec
        val netStats = Stats(
            player = alice, name = "Alice", activeMillis = 300 * sec, connectedMillis = 400 * sec, afkMillis = 100 * sec,
            periods = mapOf(Period.DAY to 120 * sec, Period.ALL to 300 * sec), joins = 5, firstSeen = 0, lastSeen = 0,
            afkPeriods = mapOf(Period.DAY to 40 * sec, Period.ALL to 100 * sec),
        )
        val localStats = Stats(
            player = alice, name = "Alice", activeMillis = 60 * sec, connectedMillis = 80 * sec, afkMillis = 20 * sec,
            periods = mapOf(Period.DAY to 30 * sec, Period.ALL to 60 * sec), joins = 5, firstSeen = 0, lastSeen = 0,
            afkPeriods = mapOf(Period.DAY to 10 * sec, Period.ALL to 20 * sec),
        )
        val scoped = ScopedStats(
            network = netStats,
            server = localStats,
            servers = [
                ServerBreakdown("skyblock", 240 * sec, 320 * sec, 80 * sec),
                ServerBreakdown("survival", 60 * sec, 80 * sec, 20 * sec),
            ],
        )
        val words = TimeWords(separator = ", ")
        val resolver = PlaytimePlaceholders(
            serverName = { "survival" },
            serverDisplayName = { "Survival SMP" },
            sessionOf = { if (it == alice) session else null },
            offlineOf = { if (it == alice) OfflineCache.Read(scoped, 0) else OfflineCache.Read(null, 0) },
            leaderboardOf = { _, scope ->
                if (scope == SERVER) [Ranked(1, bob, "Bob", 500 * sec), Ranked(2, alice, "Alice", 60 * sec)]
                else [Ranked(1, alice, "Alice", 300 * sec), Ranked(2, bob, "Bob", 200 * sec)]
            },
            positionOf = { uuid, _, scope ->
                if (uuid == alice) if (scope == SERVER) 2 else 1 else 0
            },
            words = { words.duration(it) },
            clock = { now },
        )

        assertEquals("survival", resolver.resolve(null, "server_name"))
        assertEquals("Survival SMP", resolver.resolve(null, "server_display_name"))
        assertEquals("true", resolver.resolve(alice, "is_afk"))
        // Whole network (unprefixed and network_*)
        assertEquals("330", resolver.resolve(alice, "active"))
        assertEquals("330", resolver.resolve(alice, "network_active"))
        assertEquals("120", resolver.resolve(alice, "afk"))
        assertEquals("120", resolver.resolve(alice, "network_afk"))
        assertEquals("450", resolver.resolve(alice, "total"))
        assertEquals("150", resolver.resolve(alice, "active_day"))
        assertEquals("60", resolver.resolve(alice, "afk_day"))
        assertEquals("1", resolver.resolve(alice, "position"))
        assertEquals("1", resolver.resolve(alice, "network_position"))
        assertEquals("Alice", resolver.resolve(null, "top_1_name"))
        assertEquals("Alice", resolver.resolve(null, "network_top_1_name"))
        assertEquals("2", resolver.resolve(alice, "network_servers"))
        // Local server (server_*)
        assertEquals("90", resolver.resolve(alice, "server_active"))
        assertEquals("1 minute, 30 seconds", resolver.resolve(alice, "server_active_formatted"))
        assertEquals("40", resolver.resolve(alice, "server_afk"))
        assertEquals("130", resolver.resolve(alice, "server_total"))
        assertEquals("130", resolver.resolve(alice, "server_connected"))
        assertEquals("60", resolver.resolve(alice, "server_active_day"))
        assertEquals("30", resolver.resolve(alice, "server_afk_day"))
        assertEquals("2", resolver.resolve(alice, "server_position"))
        assertEquals("Bob", resolver.resolve(null, "server_top_1_name"))
        assertEquals("500", resolver.resolve(null, "server_top_1_time"))
        // Named server (server_<name>_<metric>)
        assertEquals("240", resolver.resolve(alice, "server_skyblock_active"))
        assertEquals("80", resolver.resolve(alice, "server_skyblock_afk"))
        assertEquals("320", resolver.resolve(alice, "server_skyblock_total"))
        assertEquals("90", resolver.resolve(alice, "server_survival_active"))
        assertEquals("0", resolver.resolve(alice, "server_creative_active"))
    }
}
