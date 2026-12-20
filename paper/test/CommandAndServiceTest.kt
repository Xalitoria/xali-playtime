import com.mojang.brigadier.CommandDispatcher
import com.xalitoria.playtime.redis.RedisPlaytimeEvent
import com.xalitoria.playtime.storage.NetworkRepository
import com.xalitoria.util.config.YamlFile
import com.xalitoria.util.message.PLAIN
import com.xalitoria.util.time.Period
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import io.papermc.paper.command.brigadier.CommandSourceStack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mc.xalitoria.playtime.paper.PlaytimeRuntime
import mc.xalitoria.playtime.paper.api.PlaytimeApiImpl
import mc.xalitoria.playtime.paper.command.PlaytimeCommand
import mc.xalitoria.playtime.paper.data.config.MainConfig
import mc.xalitoria.playtime.paper.data.config.MessageConfig
import mc.xalitoria.playtime.paper.data.constants.Permissions
import mc.xalitoria.playtime.paper.data.db.DatabaseManager
import mc.xalitoria.playtime.paper.data.db.repository.PlaytimeRepository
import mc.xalitoria.playtime.paper.data.db.repository.PlaytimeRepository.OfflineImportCandidate
import mc.xalitoria.playtime.paper.external.EssentialsImporter
import mc.xalitoria.playtime.paper.external.MenuHook
import mc.xalitoria.playtime.paper.external.OfflinePermissions
import mc.xalitoria.playtime.paper.external.VanishHook
import mc.xalitoria.playtime.paper.listener.PlayerListener
import mc.xalitoria.playtime.paper.redis.RedisSync
import mc.xalitoria.playtime.paper.service.PlaytimeEvent
import mc.xalitoria.playtime.paper.service.PlaytimeService
import mc.xalitoria.playtime.paper.tracking.PlaytimeTracker
import mc.xalitoria.playtime.paper.tracking.Rules
import mc.xalitoria.playtime.paper.tracking.Session
import mc.xalitoria.playtime.paper.webhook.PlaytimeWebhookHandler
import mc.xalitoria.playtime.paper.webhook.WebhookDispatcher
import net.kyori.adventure.text.Component
import net.xalitoria.playtime.PlaytimeListener
import net.xalitoria.playtime.PlaytimePeriod
import net.xalitoria.playtime.PlaytimeScope
import org.bukkit.Server
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.server.PluginDisableEvent
import org.bukkit.plugin.Plugin
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.logging.Logger
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * End-to-end tests of EVERY `/xaliplaytime` player and admin command, permissions, tab completions, staff vanish
 * respect, server display names, JSON export, offline EssentialsX bulk import, reactive Flows, Redis remote event
 * handling, incoming webhook handler, and [PlaytimeApiImpl] against a real SQLite DB and Brigadier dispatcher.
 */
class CommandAndServiceTest {
    private val tempDir = Files.createTempDirectory("xaliplaytime-cmd-test")
    private val runtime = TestRuntime(tempDir)
    private val command = PlaytimeCommand(runtime)
    private val dispatcher = CommandDispatcher<CommandSourceStack>().apply { register(command.builder()) }
    private val json = Json { ignoreUnknownKeys = true }

    @AfterTest
    fun tearDown() {
        runtime.scope.cancel()
        DatabaseManager.close()
        tempDir.toFile().deleteRecursively()
    }

    private fun runCmd(sender: CommandSender, input: String) = runBlocking<Unit> {
        dispatcher.execute(input, runtime.source(sender))
        runtime.scope.coroutineContext[Job]?.children?.toList()?.forEach { it.join() }
    }

    private fun suggest(sender: CommandSender, input: String): List<String> {
        val parsed = dispatcher.parse(input, runtime.source(sender))
        return dispatcher.getCompletionSuggestions(parsed).get().list.map { it.text }
    }

    private suspend fun joinPlayer(
        name: String,
        permissions: Set<String> = setOf(Permissions.USE),
        vanished: Boolean = false,
    ): FakePlayer {
        val uuid = UUID.randomUUID()
        val fake = FakePlayer(uuid, name, permissions.toMutableSet(), vanished)
        runtime.onlinePlayers[uuid] = fake
        runtime.service.arrive(fake.player)
        return fake
    }

    @Test
    fun `exempt players are left off the boards, online by their permission and offline by what the permissions plugin says`() = runBlocking<Unit> {
        val now = System.currentTimeMillis()
        val staff = joinPlayer("Staff", setOf(Permissions.USE, Permissions.LEADERBOARD_EXEMPT))
        val player = joinPlayer("Player")
        val offline = [UUID.randomUUID(), UUID.randomUUID()]
        offline.forEachIndexed { index, id -> PlaytimeRepository.joined(id, "Offline$index") }
        for ([index, id] in [staff.uuid, offline[0], offline[1], player.uuid].withIndex()) {
            PlaytimeRepository.add(id, (10 - index) * 60_000L, 600_000L, now)
        }
        fun board() = runtime.service.leaderboard(Period.ALL).map { it.name }

        // Without a permissions plugin that can be asked, only what was seen online counts.
        runtime.service.refreshBoards()
        assertEquals(["Offline0", "Offline1", "Player"], board())
        assertEquals(0, runtime.service.positionOf(staff.uuid, Period.ALL))

        // A board of one: the offline player who moves up is asked about in the same refresh.
        runtime.config.save(runtime.config.data.copy(leaderboard = runtime.config.data.leaderboard.copy(size = 1)))
        val exempt = offline.toMutableSet()
        runtime.offlinePermissions = OfflinePermissions { id, _ -> id in exempt }
        runtime.service.refreshBoards()
        assertEquals(["Player"], board())
        assertEquals(offline.toSet() + staff.uuid, PlaytimeRepository.exempt())

        // Taken back while offline: found once the cached answer is dropped, as a reload does.
        exempt.clear()
        runtime.service.resyncSessions()
        runtime.service.refreshBoards()
        assertEquals(["Offline0"], board())

        // A lookup that fails leaves the player as they were.
        runtime.offlinePermissions = OfflinePermissions { _, _ -> error("storage is down") }
        runtime.service.resyncSessions()
        runtime.service.refreshBoards()
        assertEquals(["Offline0"], board())
    }

    @Test
    fun `help, info, servers, top, and menu commands work in standalone and proxy modes with server display names`() = runBlocking<Unit> {
        val alice = joinPlayer("Alice", setOf(Permissions.USE, Permissions.OTHERS))
        val bob = joinPlayer("Bob", setOf(Permissions.USE))
        val now = System.currentTimeMillis()
        PlaytimeRepository.add(alice.uuid, 3_600_000L, 4_200_000L, now, server = "survival", afk = 600_000L)
        PlaytimeRepository.add(alice.uuid, 1_800_000L, 1_800_000L, now, server = "skyblock", afk = 0L)
        PlaytimeRepository.add(bob.uuid, 600_000L, 600_000L, now, server = "survival", afk = 0L)
        NetworkRepository.upsertServerDisplayName("skyblock", "SkyBlock Isles")
        runtime.service.syncServerDisplayNames()
        runtime.service.refreshBoards()

        // /xaliplaytime help (non-admin vs admin)
        runCmd(bob.player, "xaliplaytime help")
        assertTrue(bob.text().any { "HELP" in it && "/xaliplaytime menu" in it }, bob.text().toString())
        assertTrue(bob.text().none { "admin export" in it }, "non-admin must not see admin help")
        bob.clear()

        // Standalone /xaliplaytime (self) and /xaliplaytime info Bob
        runCmd(alice.player, "xaliplaytime")
        assertTrue(alice.text().any { "Active: 1 hour, 30 minutes" in it }, alice.text().toString())
        assertTrue(alice.text().any { "AFK: 10 minutes" in it }, alice.text().toString())
        assertTrue(alice.text().any { "Position: #1" in it }, alice.text().toString())
        assertTrue(alice.text().any { "Joined 1 time" in it }, alice.text().toString())
        alice.clear()

        // Proxy mode uses server display name ("Survival SMP") instead of raw server-name ("survival").
        runtime.setProxyMode(true)
        runtime.service.refreshBoards()
        runCmd(alice.player, "xaliplaytime info Alice")
        assertTrue(alice.text().any { "Survival SMP:" in it }, alice.text().toString())
        assertTrue(alice.text().any { "Network:" in it }, alice.text().toString())
        alice.clear()

        // Custom info/top templates with {total} in titles, omitted blank lines, and {command} in top footer work end to end.
        Files.writeString(
            tempDir.resolve("language/en-us.yml"),
            """
            info:
              header: "&7&m    <reset> {#5f5>}&lPLAYTIME{#cfc<} &7&m    &r"
              server-title: "&a{server}&7: &f{total}"
              network-title: "&b&lNETWORK&7: &f{total}"
              summary: |-
                &7- Active: &f{active}
                &7- AFK: &f{afk}
              periods: ""
              position: "&cPosition: &f#{position}"
              details: "&cJoined: &f{joins|number} {joins|plural:time,times} &7- &cFirst Seen: &f{first_seen}"
              footer: "&7End for {player} ({network_total})"
            top:
              yours: "&7Your rank: #{position} ({time})"
              footer: "&7Page {current_page}/{last_page} /{command}"
            """.trimIndent(),
        )
        runtime.messageConfig.load()
        runCmd(alice.player, "xaliplaytime info Alice")
        assertTrue(alice.text().any { "Survival SMP: 1 hour, 10 minutes" in it }, alice.text().toString())
        assertTrue(alice.text().any { "NETWORK: 1 hour, 40 minutes" in it }, alice.text().toString())
        assertTrue(alice.text().none { "Today:" in it }, "blank periods template must be omitted: ${alice.text()}")
        assertTrue(alice.text().any { "End for Alice (1 hour, 40 minutes)" in it }, alice.text().toString())
        alice.clear()

        runCmd(alice.player, "xaliplaytime servers")
        assertTrue(alice.text().any { "Survival SMP: 1 hour, 10 minutes" in it }, alice.text().toString())
        assertTrue(alice.text().any { "SkyBlock Isles: 30 minutes" in it }, alice.text().toString())
        assertTrue(alice.text().any { "NETWORK: 1 hour, 40 minutes" in it }, alice.text().toString())
        alice.clear()

        runCmd(alice.player, "xaliplaytime top")
        assertTrue(alice.text().any { "Your rank: #1 (1 hour, 30 minutes)" in it }, alice.text().toString())
        assertTrue(alice.text().any { "Page 1/1 /xaliplaytime top network all" in it }, alice.text().toString())
        alice.clear()

        // Restore default messages for the remaining assertions in this test.
        Files.deleteIfExists(tempDir.resolve("language/en-us.yml"))
        runtime.messageConfig.load()

        // /xaliplaytime servers shows display names for both survival and skyblock.
        runCmd(alice.player, "xaliplaytime servers")
        assertTrue(alice.text().any { "Survival SMP:" in it }, alice.text().toString())
        assertTrue(alice.text().any { "SkyBlock Isles:" in it }, alice.text().toString())
        assertTrue(alice.text().any { "Network:" in it }, alice.text().toString())
        alice.clear()

        // /xaliplaytime top (network, server with display name, period, pagination).
        runCmd(alice.player, "xaliplaytime top")
        assertTrue(alice.text().any { "Most active on the network, of all time (1/1)" in it }, alice.text().toString())
        assertTrue(alice.text().any { "#1 Alice - 1 hour, 30 minutes" in it }, alice.text().toString())
        alice.clear()

        runCmd(alice.player, "xaliplaytime top server week 1")
        assertTrue(alice.text().any { "Most active on Survival SMP, this week (1/1)" in it }, alice.text().toString())
        assertTrue(alice.text().any { "#1 Alice - 1 hour" in it }, alice.text().toString())
        alice.clear()

        // /xaliplaytime menu without XaliMenu installed reports unavailable.
        runCmd(alice.player, "xaliplaytime menu")
        assertTrue(alice.text().any { "menu is unavailable" in it }, alice.text().toString())
        alice.clear()
        runCmd(alice.player, "xaliplaytime menu top")
        assertTrue(alice.text().any { "menu is unavailable" in it }, alice.text().toString())
        alice.clear()
        runCmd(alice.player, "xaliplaytime menu servers")
        assertTrue(alice.text().any { "menu is unavailable" in it }, alice.text().toString())

        // Console running player-only root / menu gets player-only message.
        runCmd(runtime.console, "xaliplaytime")
        assertTrue(runtime.consoleMessages.any { "must be a player" in it }, runtime.consoleMessages.toString())
        runtime.consoleMessages.clear()
        runCmd(runtime.console, "xaliplaytime menu")
        assertTrue(runtime.consoleMessages.any { "must be a player" in it }, runtime.consoleMessages.toString())
    }

    @Test
    fun `staff vanish respect hides vanished staff from tab completion, AFK status, live pending time, and webhooks`() = runBlocking<Unit> {
        val viewer = joinPlayer("Viewer", setOf(Permissions.USE, Permissions.OTHERS))
        val bypass = joinPlayer("Mod", setOf(Permissions.USE, Permissions.OTHERS, Permissions.VANISH_BYPASS))
        val vanishedStaff = joinPlayer("HiddenAdmin", setOf(Permissions.USE, Permissions.ADMIN), vanished = true)

        // Store 10m in DB, then put an AFK session with 5m pending active time in memory.
        val now = System.currentTimeMillis()
        PlaytimeRepository.add(vanishedStaff.uuid, 600_000L, 600_000L, now, server = "survival")
        val rules = Rules(afkThreshold = 30_000L, checkInterval = 5_000L, machines = false, window = 120_000L, radius = 6.0, minVariety = 2)
        val pastStart = PlaytimeTracker.now() - 600_000L // started 10m ago, no activity since -> AFK right now!
        val afkSession = Session(vanishedStaff.uuid, 600_000L, 600_000L, rules, pastStart, name = vanishedStaff.name, vanished = true)
        afkSession.giveBack(300_000L) // +5m unsaved pending active time
        runtime.service.tracker.trackForTest(afkSession)

        // Tab completion hides vanishedStaff from regular viewer, shows to Mod with VANISH_BYPASS and console.
        val viewerSuggestions = suggest(viewer.player, "xaliplaytime info ")
        assertFalse("HiddenAdmin" in viewerSuggestions, "vanished staff leaked in tab completion: $viewerSuggestions")
        assertTrue("Viewer" in viewerSuggestions && "Mod" in viewerSuggestions)

        val modSuggestions = suggest(bypass.player, "xaliplaytime info ")
        assertTrue("HiddenAdmin" in modSuggestions, modSuggestions.toString())

        val consoleSuggestions = suggest(runtime.console, "xaliplaytime info ")
        assertTrue("HiddenAdmin" in consoleSuggestions, consoleSuggestions.toString())

        // Regular viewer running /xaliplaytime info HiddenAdmin sees ONLY saved 10m (not 15m) and NO "Away from keyboard".
        runCmd(viewer.player, "xaliplaytime info HiddenAdmin")
        assertTrue(viewer.text().any { "Active: 10 minutes" in it }, viewer.text().toString())
        assertTrue(viewer.text().none { "Away from keyboard" in it }, "vanished AFK status leaked: ${viewer.text()}")

        // Staff with VANISH_BYPASS sees live time (15m+) and AFK indicator.
        runCmd(bypass.player, "xaliplaytime info HiddenAdmin")
        assertTrue(bypass.text().any { "Active: 15 minutes" in it }, bypass.text().toString())
        assertTrue(bypass.text().any { "Away from keyboard" in it }, bypass.text().toString())

        // Webhook /playtime/online hides vanished staff unless includeAll = true.
        val webhookHandler = PlaytimeWebhookHandler(runtime)
        val onlineDefault = json.parseToJsonElement(webhookHandler.online(includeAll = false)).jsonObject
        val defaultNames = onlineDefault["players"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        assertFalse("HiddenAdmin" in defaultNames, defaultNames.toString())

        val onlineAll = json.parseToJsonElement(webhookHandler.online(includeAll = true)).jsonObject
        val allNames = onlineAll["players"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        assertTrue("HiddenAdmin" in allNames, allNames.toString())
    }

    @Test
    fun `every admin command works end to end including export, offline EssentialsX import, console-only guards, and flows`() = runBlocking<Unit> {
        val admin = joinPlayer("Admin", setOf(Permissions.USE, Permissions.OTHERS, Permissions.ADMIN))
        val target = joinPlayer("Target", setOf(Permissions.USE))
        val events = CopyOnWriteArrayList<PlaytimeEvent>()
        val eventScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val collector = eventScope.launch { runtime.service.events.collect { events.add(it) } }

        // /xaliplaytime admin shows admin help.
        runCmd(admin.player, "xaliplaytime admin")
        assertTrue(admin.text().any { "admin export" in it && "admin import-essentials" in it }, admin.text().toString())
        admin.clear()

        // /xaliplaytime admin save
        runCmd(admin.player, "xaliplaytime admin save")
        assertTrue(admin.text().any { "Saved the time of 2 players." in it }, admin.text().toString())
        admin.clear()

        // /xaliplaytime admin add / remove / removed-less / set / invalid-time
        runCmd(admin.player, "xaliplaytime admin add Target notatime")
        assertTrue(admin.text().any { "is not a time" in it }, admin.text().toString())
        admin.clear()

        runCmd(admin.player, "xaliplaytime admin add Target 9999999d")
        assertTrue(admin.text().any { "is not a time" in it }, admin.text().toString())
        admin.clear()

        runCmd(admin.player, "xaliplaytime admin add Target 1h 30m")
        assertTrue(admin.text().any { "Added 1 hour, 30 minutes to Target" in it }, admin.text().toString())
        admin.clear()

        runCmd(admin.player, "xaliplaytime admin remove Target 30m")
        assertTrue(admin.text().any { "Took 30 minutes from Target" in it && "1 hour now" in it }, admin.text().toString())
        admin.clear()

        runCmd(admin.player, "xaliplaytime admin remove Target 5h")
        assertTrue(admin.text().any { "There was only 1 hour of Target's time" in it }, admin.text().toString())
        admin.clear()

        runCmd(admin.player, "xaliplaytime admin set Target 45m")
        assertTrue(admin.text().any { "Target has 45 minutes on this server now" in it }, admin.text().toString())
        admin.clear()

        // Console-only enforcement for reset, purge-server, and import-essentials.
        runCmd(admin.player, "xaliplaytime admin reset Target")
        assertTrue(admin.text().any { "only be run from the console" in it }, admin.text().toString())
        admin.clear()

        runCmd(admin.player, "xaliplaytime admin purge-server")
        assertTrue(admin.text().any { "only be run from the console" in it }, admin.text().toString())
        admin.clear()

        runCmd(admin.player, "xaliplaytime admin import-essentials")
        assertTrue(admin.text().any { "only be run from the console" in it }, admin.text().toString())
        admin.clear()

        // /xaliplaytime admin export (rejects path traversal, writes valid JSON with display names).
        runCmd(admin.player, "xaliplaytime admin export ..escape")
        assertTrue(admin.text().any { "not a valid export filename" in it }, admin.text().toString())
        assertTrue(runCatching { PlaytimeService.sanitizeExportFilename("../escape") }.isFailure)
        admin.clear()

        runCmd(admin.player, "xaliplaytime admin export snapshot1")
        assertTrue(admin.text().any { "Exported 2 players to exports/snapshot1.json." in it }, admin.text().toString())
        val exportedFile = tempDir.resolve("exports/snapshot1.json")
        assertTrue(exportedFile.exists())
        val exportJson = json.parseToJsonElement(exportedFile.readText()).jsonObject
        assertEquals("Survival SMP", exportJson["serverDisplayName"]!!.jsonPrimitive.content)
        val exportedPlayers = exportJson["players"]!!.jsonArray
        assertTrue(exportedPlayers.any { it.jsonObject["name"]!!.jsonPrimitive.content == "Target" && it.jsonObject["activeMillis"]!!.jsonPrimitive.content == "2700000" })
        admin.clear()

        // Console /xaliplaytime admin import-essentials (dry-run preview -> confirmed import -> second run reports nothing).
        val offline1 = UUID.randomUUID()
        val offline2 = UUID.randomUUID()
        runtime.offlineCandidates = [
            OfflineImportCandidate(offline1, "OldHero", 7_200_000L, 1_000_000L, 2_000_000L),
            OfflineImportCandidate(offline2, "ZeroPlayer", 0L, 1_000_000L, 2_000_000L),
            // Target already has rows on survival -> must be skipped!
            OfflineImportCandidate(target.uuid, "Target", 99_000_000L, 1_000_000L, 2_000_000L),
        ]
        runtime.consoleMessages.clear()
        runCmd(runtime.console, "xaliplaytime admin import-essentials")
        assertTrue(runtime.consoleMessages.any { "Found 1 offline player (2 hours) ready to import on Survival SMP" in it }, runtime.consoleMessages.toString())
        assertNull(PlaytimeRepository.byName("OldHero"), "dry run must not write to DB")

        runtime.consoleMessages.clear()
        runCmd(runtime.console, "xaliplaytime admin import-essentials confirm")
        assertTrue(runtime.consoleMessages.any { "Imported 1 offline player (2 hours) on Survival SMP (2 skipped)." in it }, runtime.consoleMessages.toString())
        assertEquals(7_200_000L, PlaytimeRepository.stats(offline1, runtime.service.clock)?.activeMillis)
        assertEquals(2_700_000L, PlaytimeRepository.stats(target.uuid, runtime.service.clock)?.activeMillis, "existing player must not be overwritten")

        runtime.consoleMessages.clear()
        runCmd(runtime.console, "xaliplaytime admin import-essentials confirm")
        assertTrue(runtime.consoleMessages.any { "No offline EssentialsX players need importing" in it }, runtime.consoleMessages.toString())

        // Console reset + purge-server + purge + purge-inactive.
        runtime.consoleMessages.clear()
        runCmd(runtime.console, "xaliplaytime admin reset Target")
        assertTrue(runtime.consoleMessages.any { "Took all the time of Target on this server." in it }, runtime.consoleMessages.toString())
        assertEquals(0L, PlaytimeRepository.serverActive(target.uuid, "survival"))

        runtime.consoleMessages.clear()
        runCmd(runtime.console, "xaliplaytime admin purge-server")
        assertTrue(runtime.consoleMessages.any { "confirm" in it }, runtime.consoleMessages.toString())

        runtime.consoleMessages.clear()
        runCmd(runtime.console, "xaliplaytime admin purge-server confirm")
        assertTrue(runtime.consoleMessages.any { "Took the play time of" in it }, runtime.consoleMessages.toString())

        // Purge offline player.
        runCmd(admin.player, "xaliplaytime admin purge OldHero")
        assertTrue(admin.text().any { "Deleted OldHero from the database." in it }, admin.text().toString())
        assertNull(PlaytimeRepository.byName("OldHero"))
        admin.clear()

        // Purge inactive (online players are protected!).
        val ancient = UUID.randomUUID()
        PlaytimeRepository.joined(ancient, "AncientOne", now = System.currentTimeMillis() - 90 * PlaytimeRepository.MILLIS_PER_DAY)
        runCmd(admin.player, "xaliplaytime admin purge-inactive 30")
        assertTrue(admin.text().any { "1 player were not seen for 30 days" in it || "1 player" in it }, admin.text().toString())
        admin.clear()
        runCmd(admin.player, "xaliplaytime admin purge-inactive 30 confirm")
        assertTrue(admin.text().any { "Deleted 1 player not seen for 30 days." in it }, admin.text().toString())
        assertNull(PlaytimeRepository.byName("AncientOne"))
        assertNotNull(PlaytimeRepository.byName("Admin"), "online players must never be purged")
        admin.clear()

        // Debug toggle + reload + menus reset (unavailable).
        runCmd(admin.player, "xaliplaytime admin debug")
        assertTrue(admin.text().any { "Debug logging is on." in it }, admin.text().toString())
        admin.clear()
        runCmd(admin.player, "xaliplaytime admin debug")
        assertTrue(admin.text().any { "Debug logging is off." in it }, admin.text().toString())
        admin.clear()

        runCmd(admin.player, "xaliplaytime admin reload")
        assertTrue(admin.text().any { "Configuration reloaded" in it }, admin.text().toString())
        assertEquals(1, runtime.reloads)
        admin.clear()

        runCmd(admin.player, "xaliplaytime admin menus reset")
        assertTrue(admin.text().any { "XaliMenu is not installed" in it }, admin.text().toString())

        // Verify reactive Flows captured domain events.
        assertTrue(events.any { it is PlaytimeEvent.AdminAdjusted })
        assertTrue(events.any { it is PlaytimeEvent.ServerImported })
        assertTrue(events.any { it is PlaytimeEvent.PlayerReset })
        assertTrue(events.any { it is PlaytimeEvent.ServerPurged })
        assertTrue(events.any { it is PlaytimeEvent.PlayerPurged })
        assertTrue(events.any { it is PlaytimeEvent.InactivePurged })
        assertTrue(events.any { it is PlaytimeEvent.BoardsRefreshed })
        collector.cancel()
        eventScope.cancel()
    }

    @Test
    fun `Redis remote events resync live sessions, EssentialsImporter parses userdata YAML, and PlaytimeApiImpl serves data`() = runBlocking<Unit> {
        val alice = joinPlayer("Alice")
        PlaytimeRepository.add(alice.uuid, 120_000L, 120_000L, System.currentTimeMillis(), server = "survival")

        // Simulate remote Redis ADJUSTED event -> live session picks up updated DB baseline.
        runtime.service.handleRemoteEvent(RedisPlaytimeEvent(
            origin = "remote-server",
            kind = RedisPlaytimeEvent.ADJUSTED,
            playerUuid = alice.uuid.toString(),
            server = "survival",
        ))
        val api = PlaytimeApiImpl(runtime)
        assertTrue(api.cachedActive(alice.uuid) >= 120_000L)
        assertEquals("survival", api.serverName())
        runtime.service.refreshBoards()
        assertEquals(1, api.top(PlaytimePeriod.ALL, 10, PlaytimeScope.NETWORK).size)
        assertEquals(1, api.position(alice.uuid, PlaytimePeriod.ALL))

        // EssentialsX userdata YAML parsing test.
        val sampleId = UUID.randomUUID()
        val sampleYaml = """
            teleportenabled: true
            last-account-name: 'RetroPlayer'
            timestamps:
              lastteleport: 1700000000000
              login: 1700000001000
              logout: 1700000009000
        """.trimIndent()
        val parsed = EssentialsImporter.parseUserdata(sampleId, sampleYaml)
        assertEquals("RetroPlayer", parsed.name)
        assertEquals(1_700_000_001_000L, parsed.loginMillis)
        assertEquals(1_700_000_009_000L, parsed.logoutMillis)
    }

    @Test
    fun `playtime listeners are unregistered by removeListeners and PlayerListener handles PluginDisableEvent`() = runBlocking<Unit> {
        val owner = Proxy.newProxyInstance(Plugin::class.java.classLoader, arrayOf(Plugin::class.java)) { proxy, method, args ->
            when (method.name) {
                "isEnabled" -> true
                "getName" -> "DummyPlugin"
                "hashCode" -> 42
                "equals" -> args?.firstOrNull() === proxy
                else -> null
            }
        } as Plugin
        val listener = PlaytimeListener { _, _ -> }
        val api = PlaytimeApiImpl(runtime)
        api.addListener(owner, listener)
        val field = PlaytimeService::class.java.getDeclaredField("listeners").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val list = field.get(runtime.service) as List<Pair<Plugin, *>>
        assertTrue(list.any { it.second === listener })
        api.removeListeners(owner)
        assertFalse(list.any { it.second === listener })
        val handler = PlayerListener::class.java.getMethod("onPluginDisable", PluginDisableEvent::class.java)
        assertNotNull(handler.getAnnotation(EventHandler::class.java))
    }

    // --- Lightweight test doubles ---------------------------------------------------------------------------

    private class FakePlayer(
        val uuid: UUID,
        val name: String,
        val permissions: MutableSet<String>,
        var vanished: Boolean,
    ) {
        val messages = CopyOnWriteArrayList<String>()

        val player: Player = Proxy.newProxyInstance(
            Player::class.java.classLoader,
            arrayOf(Player::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getUniqueId" -> uuid
                "getName" -> name
                "isOnline" -> true
                "hasPermission" -> {
                    val perm = args?.firstOrNull()?.toString() ?: ""
                    perm in permissions
                }
                "sendMessage" -> {
                    val comp = args?.firstOrNull { it is Component } as? Component
                    if (comp != null) messages.add(PLAIN.serialize(comp))
                    Unit
                }
                "equals" -> args?.firstOrNull() === this
                "hashCode" -> uuid.hashCode()
                "toString" -> "FakePlayer($name)"
                else -> null
            }
        } as Player

        fun text(): List<String> = messages.toList()
        fun clear() = messages.clear()
    }

    private class TestRuntime(override val dataDirectory: Path) : PlaytimeRuntime {
        override val plugin: Plugin? = null
        override val log: Logger = Logger.getLogger("XaliPlaytime-CmdTest")
        override val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        override var config: YamlFile<MainConfig> = YamlFile(
            dataDirectory.resolve("config.yml"),
            MainConfig.serializer(),
            { MainConfig(serverName = "survival", serverDisplayName = "Survival SMP") },
            MainConfig.YAML,
        ).also { it.load() }
        override var messageConfig: YamlFile<MessageConfig> = YamlFile(
            dataDirectory.resolve("language/en-us.yml"),
            MessageConfig.serializer(),
            ::MessageConfig,
            MainConfig.YAML,
        ).also { it.load() }

        val onlinePlayers = LinkedHashMap<UUID, FakePlayer>()
        val consoleMessages = CopyOnWriteArrayList<String>()
        var offlineCandidates: List<OfflineImportCandidate> = []
        var reloads = 0
        private var debugFlag = false

        val console: ConsoleCommandSender = Proxy.newProxyInstance(
            ConsoleCommandSender::class.java.classLoader,
            arrayOf(ConsoleCommandSender::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getName" -> "CONSOLE"
                "hasPermission" -> true
                "sendMessage" -> {
                    val comp = args?.firstOrNull { it is Component } as? Component
                    if (comp != null) consoleMessages.add(PLAIN.serialize(comp))
                    Unit
                }
                else -> null
            }
        } as ConsoleCommandSender

        override val bukkitServer: Server = Proxy.newProxyInstance(
            Server::class.java.classLoader,
            arrayOf(Server::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getOnlinePlayers" -> onlinePlayers.values.map { it.player }
                "getPlayer" -> {
                    val arg = args?.firstOrNull()
                    when (arg) {
                        is UUID -> onlinePlayers[arg]?.player
                        is String -> onlinePlayers.values.firstOrNull { it.name.equals(arg, ignoreCase = true) }?.player
                        else -> null
                    }
                }
                else -> null
            }
        } as Server

        override val vanish: VanishHook = object : VanishHook {
            override fun isVanished(player: Player): Boolean = onlinePlayers[player.uniqueId]?.vanished == true
            override fun canSee(viewer: CommandSender?, target: Player): Boolean {
                val targetVanished = isVanished(target)
                if (!targetVanished) return true
                if (viewer == null) return false
                if (viewer !is Player) return true
                return viewer.uniqueId == target.uniqueId || viewer.hasPermission(Permissions.VANISH_BYPASS)
            }
        }

        override var offlinePermissions: OfflinePermissions? = null
        override val menu: MenuHook? = null
        override val redis: RedisSync? = null
        override val webhooks: WebhookDispatcher? = null

        override val service: PlaytimeService

        init {
            val dbFile = dataDirectory.resolve("test.db")
            val hikari = HikariConfig().apply {
                jdbcUrl = "jdbc:sqlite:$dbFile"
                driverClassName = "org.sqlite.JDBC"
                maximumPoolSize = 1
                connectionInitSql = "PRAGMA foreign_keys = ON"
            }
            DatabaseManager.attach(HikariDataSource(hikari), config.data.database, config.data.serverName)
            service = PlaytimeService(this)
            service.configure()
        }

        fun setProxyMode(enabled: Boolean) {
            config.save(config.data.copy(proxy = MainConfig.Proxy(enabled = enabled)))
            config.load()
        }

        fun source(sender: CommandSender): CommandSourceStack = Proxy.newProxyInstance(
            CommandSourceStack::class.java.classLoader,
            arrayOf(CommandSourceStack::class.java),
        ) { _, method, _ ->
            if (method.name == "getSender") sender else null
        } as CommandSourceStack

        override suspend fun reload() {
            reloads++
            service.configure()
            service.syncServerDisplayNames()
            service.refreshBoards()
        }

        override fun toggleDebug(): Boolean {
            debugFlag = !debugFlag
            return debugFlag
        }

        override fun debug(message: String, vararg args: Any?) {}

        override fun scanOfflineEssentials(): List<OfflineImportCandidate> = offlineCandidates
    }
}
