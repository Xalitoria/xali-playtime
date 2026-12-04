import com.mojang.brigadier.CommandDispatcher
import com.velocitypowered.api.command.CommandSource
import com.velocitypowered.api.proxy.ConsoleCommandSource
import com.velocitypowered.api.proxy.Player
import com.velocitypowered.api.proxy.ProxyServer
import com.velocitypowered.api.proxy.server.RegisteredServer
import com.velocitypowered.api.proxy.server.ServerInfo
import com.xalitoria.playtime.redis.RedisPlaytimeEvent
import com.xalitoria.playtime.storage.AdminRepository
import com.xalitoria.playtime.storage.NetworkRepository
import com.xalitoria.playtime.storage.PlayerTable
import com.xalitoria.playtime.storage.PlaytimeStorage
import com.xalitoria.playtime.storage.PlaytimeTable
import com.xalitoria.playtime.storage.ServerTable
import com.xalitoria.playtime.storage.TimelineTable
import com.xalitoria.util.config.DatabaseConfig
import com.xalitoria.util.message.PLAIN
import mc.xalitoria.playtime.velocity.AdminCommand
import mc.xalitoria.playtime.velocity.PlaytimeDatabase
import net.kyori.adventure.text.Component
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.uuid.toKotlinUuid

/** End-to-end tests of every `/xaliplaytimev` Velocity Brigadier console command, permissions, tab completion, and Redis events. */
class AdminCommandTest {
    private val tempDir = Files.createTempDirectory("xaliplaytime-vel-cmd")
    private lateinit var db: PlaytimeDatabase
    private val alice = UUID.randomUUID()
    private val bob = UUID.randomUUID()
    private val minute = 60_000L
    private val published = CopyOnWriteArrayList<Triple<String, UUID?, String>>()
    private val consoleMessages = CopyOnWriteArrayList<String>()
    private lateinit var dispatcher: CommandDispatcher<CommandSource>
    private lateinit var console: ConsoleCommandSource
    private lateinit var player: Player

    @BeforeTest
    fun setUp() {
        db = PlaytimeDatabase.connect(
            DatabaseConfig(type = "sqlite", tablePrefix = "xaliplaytime_", sqlite = DatabaseConfig.Sqlite("vel.db")),
            tempDir,
            writable = true,
        )
        transaction(PlaytimeStorage.database) {
            SchemaUtils.create(PlayerTable, PlaytimeTable, TimelineTable, ServerTable)
            for ([id, name] in listOf(alice to "Alice", bob to "Bob")) {
                PlayerTable.insert {
                    it[uuid] = id.toKotlinUuid()
                    it[PlayerTable.name] = name
                    it[nameLower] = name.lowercase()
                    it[firstSeen] = 1_000L
                    it[lastSeen] = 2_000L
                }
            }
            val slot = PlaytimeStorage.slotOf(100_000_000L)
            TimelineTable.insert {
                it[TimelineTable.player] = alice.toKotlinUuid(); it[at] = slot; it[server] = "survival-old"
                it[active] = 20 * minute; it[afk] = 5 * minute; it[connected] = 25 * minute
            }
            TimelineTable.insert {
                it[TimelineTable.player] = alice.toKotlinUuid(); it[at] = slot; it[server] = "survival"
                it[active] = 10 * minute; it[afk] = 2 * minute; it[connected] = 12 * minute
            }
            TimelineTable.insert {
                it[TimelineTable.player] = bob.toKotlinUuid(); it[at] = slot; it[server] = "survival-old"
                it[active] = 15 * minute; it[afk] = 3 * minute; it[connected] = 18 * minute
            }
            PlaytimeTable.insert { it[PlaytimeTable.player] = alice.toKotlinUuid(); it[active] = 30 * minute; it[afk] = 7 * minute; it[connected] = 37 * minute }
            PlaytimeTable.insert { it[PlaytimeTable.player] = bob.toKotlinUuid(); it[active] = 15 * minute; it[afk] = 3 * minute; it[connected] = 18 * minute }
            NetworkRepository.upsertServerDisplayName("survival", "Survival SMP")
        }

        console = Proxy.newProxyInstance(
            ConsoleCommandSource::class.java.classLoader,
            arrayOf(ConsoleCommandSource::class.java),
        ) { _, method, args ->
            when (method.name) {
                "sendMessage" -> {
                    val component = args?.firstOrNull { it is Component } as? Component
                    if (component != null) consoleMessages.add(PLAIN.serialize(component))
                    Unit
                }
                else -> null
            }
        } as ConsoleCommandSource

        player = Proxy.newProxyInstance(
            Player::class.java.classLoader,
            arrayOf(Player::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getUsername" -> "Alice"
                else -> null
            }
        } as Player

        val regServer = { name: String ->
            val info = ServerInfo(name, InetSocketAddress("127.0.0.1", 25565))
            Proxy.newProxyInstance(RegisteredServer::class.java.classLoader, arrayOf(RegisteredServer::class.java)) { _, m, _ ->
                if (m.name == "getServerInfo") info else null
            } as RegisteredServer
        }
        val proxy = Proxy.newProxyInstance(ProxyServer::class.java.classLoader, arrayOf(ProxyServer::class.java)) { _, method, _ ->
            when (method.name) {
                "getAllServers" -> listOf(regServer("survival"), regServer("survival-old"), regServer("lobby"))
                "getAllPlayers" -> listOf(player)
                else -> null
            }
        } as ProxyServer

        val command = AdminCommand(
            proxy = proxy,
            plugin = Any(),
            displayNames = { mapOf("survival-old" to "Legacy Survival") },
            publishEvent = { kind, uuid, srv -> published.add(Triple(kind, uuid, srv)) },
            schedule = { it.run() }, // Synchronous execution for deterministic tests.
        )
        dispatcher = CommandDispatcher<CommandSource>().apply { register(command.builder()) }
    }

    @AfterTest
    fun tearDown() {
        db.close()
        tempDir.toFile().deleteRecursively()
    }

    private fun exec(input: String): List<String> {
        consoleMessages.clear()
        dispatcher.execute(input, console)
        return consoleMessages.toList()
    }

    @Test
    fun `non-console sources cannot use or see xaliplaytimev`() {
        val parsed = dispatcher.parse("xaliplaytimev servers", player)
        assertFalse(parsed.context.nodes.any(), "non-console player must fail Brigadier requires check")
    }

    @Test
    fun `servers command lists display names, player counts, and totals`() {
        val out = exec("xaliplaytimev servers")
        assertTrue(out.any { "Legacy Survival (survival-old)" in it && "2 players" in it }, out.toString())
        assertTrue(out.any { "Survival SMP (survival)" in it && "1 players" in it }, out.toString())
    }

    @Test
    fun `merge and move commands preview then atomically merge timeline data and publish Redis event`() {
        // Reject same server.
        val same = exec("xaliplaytimev merge survival survival")
        assertTrue(same.any { "cannot be the same" in it }, same.toString())

        // Preview without confirm leaves database untouched.
        val preview = exec("xaliplaytimev merge survival-old survival")
        assertTrue(preview.any { "2 players" in it && "confirm" in it }, preview.toString())
        assertEquals(35 * minute, NetworkRepository.totalActive(server = "survival-old"))

        // Confirmed merge combines colliding Alice slot (20m+10m=30m) and moves Bob (15m).
        val done = exec("xaliplaytimev merge survival-old survival confirm")
        assertTrue(done.any { "Moved/merged 2 players" in it }, done.toString())
        assertEquals(0L, NetworkRepository.totalActive(server = "survival-old"))
        assertEquals(45 * minute, NetworkRepository.totalActive(server = "survival"))
        assertEquals(45 * minute, NetworkRepository.totalActive())
        assertEquals(listOf(Triple<String, UUID?, String>(RedisPlaytimeEvent.SERVER_MERGED, null, "survival")), published)

        // `move` alias moves into a brand-new server name cleanly.
        published.clear()
        val moved = exec("xaliplaytimev move survival realm2 confirm")
        assertTrue(moved.any { "into realm2" in it }, moved.toString())
        assertEquals(listOf("realm2"), AdminRepository.servers())
        assertEquals(listOf(Triple<String, UUID?, String>(RedisPlaytimeEvent.SERVER_MERGED, null, "realm2")), published)
    }

    @Test
    fun `reset and purge commands work end to end and broadcast Redis events`() {
        // Unknown server and unknown player.
        assertTrue(exec("xaliplaytimev reset nope Alice").any { "No play time is kept under nope" in it })
        assertTrue(exec("xaliplaytimev reset survival Nobody").any { "No player called Nobody" in it })

        // Reset Alice on survival.
        val reset = exec("xaliplaytimev reset survival Alice")
        assertTrue(reset.any { "Took 12 minutes of Alice's time on survival" in it }, reset.toString())
        assertEquals(0L, AdminRepository.playerOn(alice, "survival").active)
        assertEquals(20 * minute, AdminRepository.playerOn(alice, "survival-old").active)
        assertEquals(Triple(RedisPlaytimeEvent.RESET, alice, "survival"), published.last())

        // Purge preview vs confirmed.
        val ask = exec("xaliplaytimev purge survival-old")
        assertTrue(ask.any { "confirm" in it }, ask.toString())
        assertEquals(35 * minute, NetworkRepository.totalActive(server = "survival-old"))

        val purged = exec("xaliplaytimev purge survival-old confirm")
        assertTrue(purged.any { "Took the play time of 2 players on survival-old" in it }, purged.toString())
        assertEquals(0L, NetworkRepository.totalActive(server = "survival-old"))
        assertEquals(Triple(RedisPlaytimeEvent.SERVER_PURGED, null, "survival-old"), published.last())
    }

    @Test
    fun `tab completion suggests subcommands, proxy servers, and online players`() {
        val sub = dispatcher.getCompletionSuggestions(dispatcher.parse("xaliplaytimev ", console)).get().list.map { it.text }
        assertTrue(listOf("servers", "reset", "purge", "merge", "move").all { it in sub }, sub.toString())

        val srv = dispatcher.getCompletionSuggestions(dispatcher.parse("xaliplaytimev merge surv", console)).get().list.map { it.text }
        assertEquals(listOf("survival", "survival-old"), srv.sorted())

        val players = dispatcher.getCompletionSuggestions(dispatcher.parse("xaliplaytimev reset survival Al", console)).get().list.map { it.text }
        assertEquals(listOf("Alice"), players)
    }
}
