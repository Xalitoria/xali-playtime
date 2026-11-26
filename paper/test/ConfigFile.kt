import com.xalitoria.util.message.TimeWords
import com.xalitoria.util.config.DatabaseType
import com.xalitoria.util.config.YamlFile
import com.xalitoria.util.config.databaseType
import mc.xalitoria.playtime.paper.data.config.MainConfig
import mc.xalitoria.playtime.paper.data.config.MessageConfig
import mc.xalitoria.playtime.paper.data.model.Ranked
import mc.xalitoria.playtime.paper.data.model.ScopedStats
import mc.xalitoria.playtime.paper.data.model.ServerBreakdown
import mc.xalitoria.playtime.paper.data.model.Stats
import mc.xalitoria.playtime.paper.external.PlaytimePlaceholders
import mc.xalitoria.playtime.paper.service.OfflineCache
import mc.xalitoria.playtime.paper.tracking.Rules
import mc.xalitoria.playtime.paper.tracking.Session
import com.xalitoria.util.time.Period
import net.xalitoria.playtime.PlaytimeScope
import java.nio.file.Files
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConfigFile {
    private fun MainConfig.counting(counting: MainConfig.Counting) = copy(counting = counting)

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
        assertFalse(config.proxy.enabled)
        val rules = Rules.of(config.counting)
        assertEquals(30_000, rules.afkThreshold)
        assertEquals(120_000, rules.window)
    }

    @Test
    fun `a wrong time names the setting`() {
        val error = assertFailsWith<IllegalArgumentException> { MainConfig().counting(MainConfig.Counting(afkThreshold = "half a minute")).validate() }
        assertTrue("counting.afk-threshold" in error.message!!, error.message)
        assertFailsWith<IllegalArgumentException> { MainConfig().counting(MainConfig.Counting(saveInterval = "0s")).validate() }
    }

    @Test
    fun `a check can't be rarer than the AFK threshold`() {
        val error = assertFailsWith<IllegalArgumentException> {
            MainConfig().counting(MainConfig.Counting(afkThreshold = "10s", checkInterval = "1m")).validate()
        }
        assertTrue("check-interval" in error.message!!, error.message)
    }

    @Test
    fun `the machine, leaderboard and Plan settings are bounded`() {
        val machines = MainConfig.Counting.Machines()
        assertFailsWith<IllegalArgumentException> { MainConfig().counting(MainConfig.Counting(machines = machines.copy(radius = 0))).validate() }
        assertFailsWith<IllegalArgumentException> { MainConfig().counting(MainConfig.Counting(machines = machines.copy(minVariety = 99))).validate() }
        assertFailsWith<IllegalArgumentException> { MainConfig(leaderboard = MainConfig.Leaderboard(size = 0)).validate() }
        assertFailsWith<IllegalArgumentException> { MainConfig(plan = MainConfig.Plan(days = 91)).validate() }
    }

    @Test
    fun `the leaderboards follow the server's clock unless a time zone and a first day of the week are given`() {
        val default = MainConfig().leaderboard.clock()
        assertEquals(java.time.ZoneId.systemDefault(), default.zone)
        assertEquals(java.time.DayOfWeek.MONDAY, default.firstDayOfWeek)
        val set = MainConfig(leaderboard = MainConfig.Leaderboard(timeZone = "Europe/Paris", weekStartsOn = "sunday")).leaderboard.clock()
        assertEquals(java.time.ZoneId.of("Europe/Paris"), set.zone)
        assertEquals(java.time.DayOfWeek.SUNDAY, set.firstDayOfWeek)
        val zone = assertFailsWith<IllegalArgumentException> { MainConfig(leaderboard = MainConfig.Leaderboard(timeZone = "Mars/Olympus")).validate() }
        assertTrue("leaderboard.time-zone" in zone.message!!, zone.message)
        val week = assertFailsWith<IllegalArgumentException> { MainConfig(leaderboard = MainConfig.Leaderboard(weekStartsOn = "someday")).validate() }
        assertTrue("leaderboard.week-starts-on" in week.message!!, week.message)
    }

    @Test
    fun `a file is written with the defaults and read back`() {
        val dir = Files.createTempDirectory("xaliplaytime-config")
        val file = YamlFile(dir.resolve("config.yml"), MainConfig.serializer(), ::MainConfig)
        file.load()
        val text = Files.readString(dir.resolve("config.yml"))
        assertTrue("table-prefix: \"xaliplaytime_\"" in text || "table-prefix: xaliplaytime_" in text, text)
        assertTrue("afk-threshold" in text, text)
        assertTrue("proxy:" in text, text)

        Files.writeString(
            dir.resolve("config.yml"),
            text.replace("save-interval: \"1m\"", "save-interval: \"30s\"")
                .replace("save-interval: 1m", "save-interval: 30s")
                .replace("proxy:\n  enabled: false", "proxy:\n  enabled: true"),
        )
        val again = YamlFile(dir.resolve("config.yml"), MainConfig.serializer(), ::MainConfig)
        again.load()
        assertEquals(30, again.data.counting.saveInterval().inWholeSeconds)
        assertTrue(again.data.proxy.enabled)

        val messages = YamlFile(dir.resolve("en-us.yml"), MessageConfig.serializer(), ::MessageConfig)
        messages.load()
        assertEquals("1 hour 5 minutes", messages.data.words.duration(3900))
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
        assertEquals(Triple("survival", PlaytimePlaceholders.Metric.ACTIVE, false), PlaytimePlaceholders.parseNamedServer("survival_active"))
        assertEquals(Triple("survival_1", PlaytimePlaceholders.Metric.AFK, true), PlaytimePlaceholders.parseNamedServer("survival_1_afk_formatted"))
        assertEquals(Triple("skyblock", PlaytimePlaceholders.Metric.TOTAL, false), PlaytimePlaceholders.parseNamedServer("skyblock_total"))
        assertEquals(Triple("lobby", PlaytimePlaceholders.Metric.CONNECTED, true), PlaytimePlaceholders.parseNamedServer("lobby_connected_formatted"))
        assertNull(PlaytimePlaceholders.parseNamedServer("active"))
        assertNull(PlaytimePlaceholders.parseNamedServer("survival_unknown"))
    }

    @Test
    fun `placeholders resolve local server, whole network, and named server active and AFK values`() {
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
            servers = listOf(
                ServerBreakdown("skyblock", 240 * sec, 320 * sec, 80 * sec),
                ServerBreakdown("survival", 60 * sec, 80 * sec, 20 * sec),
            ),
        )
        val words = TimeWords()
        val resolver = PlaytimePlaceholders(
            serverName = { "survival" },
            sessionOf = { if (it == alice) session else null },
            offlineOf = { if (it == alice) OfflineCache.Read(scoped, 0) else OfflineCache.Read(null, 0) },
            leaderboardOf = { _, scope ->
                if (scope == PlaytimeScope.SERVER) listOf(Ranked(1, bob, "Bob", 500 * sec), Ranked(2, alice, "Alice", 60 * sec))
                else listOf(Ranked(1, alice, "Alice", 300 * sec), Ranked(2, bob, "Bob", 200 * sec))
            },
            positionOf = { uuid, _, scope ->
                if (uuid == alice) if (scope == PlaytimeScope.SERVER) 2 else 1 else 0
            },
            words = { words.duration(it) },
            clock = { now },
        )

        assertEquals("survival", resolver.resolve(null, "server_name"))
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
        assertEquals("1 minute 30 seconds", resolver.resolve(alice, "server_active_formatted"))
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
