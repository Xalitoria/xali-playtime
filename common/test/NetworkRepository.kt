import com.xalitoria.playtime.storage.AdminRepository
import com.xalitoria.playtime.storage.NetworkRepository
import com.xalitoria.playtime.storage.NetworkRepository.PlayerServer
import com.xalitoria.playtime.storage.PlayerTable
import com.xalitoria.playtime.storage.PlaytimeStorage
import com.xalitoria.playtime.storage.PlaytimeTable
import com.xalitoria.playtime.storage.ServerTable
import com.xalitoria.playtime.storage.TimelineTable
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.nio.file.Files
import java.util.UUID
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.uuid.toKotlinUuid

/** What the proxy adds up, against a real SQLite file with the servers' rows written by hand. */
class NetworkRepository {
    private val alice = UUID.randomUUID()
    private val bob = UUID.randomUUID()
    private val minute = 60_000L
    private val day = 86_400_000L

    // The middle of day 100 (Saturday April 11, 1970; its week began on Monday, day 95), so today and the week have known edges.
    private val now = 100 * day + day / 2

    // The edges of the periods, as the paper and proxy parts get them from a PeriodClock: this common part has no util.
    private val startOfToday = 100 * day
    private val startOfWeek = 95 * day
    private val sevenDaysAgo = now - 7 * day

    @BeforeTest
    fun database() {
        val file = Files.createTempFile("xaliplaytime-network", ".db").also { it.toFile().deleteOnExit() }
        val database = Database.connect("jdbc:sqlite:$file", "org.sqlite.JDBC")
        PlaytimeStorage.use(database, "xaliplaytime_")
        transaction(database) {
            SchemaUtils.create(PlayerTable, PlaytimeTable, TimelineTable, ServerTable)
            for ([id, name] in [alice to "Alice", bob to "Bob"]) PlayerTable.insert {
                it[uuid] = id.toKotlinUuid()
                it[PlayerTable.name] = name
                it[nameLower] = name.lowercase()
                it[firstSeen] = 0
                it[lastSeen] = 0
            }
            // Alice: 10 on survival today, 20 on survival 6 days ago (the Friday before), 40 on skyblock today, 80 on skyblock 20 days ago. Bob: 5 on survival today.
            fun add(player: UUID, server: String, day: Long, minutes: Long, afkMinutes: Long = 0) = TimelineTable.insert {
                it[TimelineTable.player] = player.toKotlinUuid()
                it[TimelineTable.server] = server
                it[TimelineTable.at] = day * this@NetworkRepository.day + this@NetworkRepository.day / 2
                it[active] = minutes * minute
                it[afk] = afkMinutes * minute
                it[connected] = (minutes + afkMinutes) * minute * 2
            }
            add(alice, "survival", 100, 10, afkMinutes = 3)
            add(alice, "survival", 94, 20, afkMinutes = 7)
            add(alice, "skyblock", 100, 40, afkMinutes = 5)
            add(alice, "skyblock", 80, 80, afkMinutes = 15)
            add(bob, "survival", 100, 5, afkMinutes = 2)
            PlaytimeTable.insert { it[player] = alice.toKotlinUuid(); it[active] = 150 * minute; it[afk] = 30 * minute }
            PlaytimeTable.insert { it[player] = bob.toKotlinUuid(); it[active] = 5 * minute; it[afk] = 2 * minute }
        }
    }

    @Test
    fun `the network is every server added up, the day and the week included`() {
        assertEquals(155 * minute, NetworkRepository.totalActive())
        assertEquals(55 * minute, NetworkRepository.totalActive(from = startOfToday))
        assertEquals(55 * minute, NetworkRepository.totalActive(from = startOfWeek), "day 94 was the Friday before")
        assertEquals(75 * minute, NetworkRepository.totalActive(from = sevenDaysAgo))
        assertEquals(20 * minute, NetworkRepository.totalActive(from = sevenDaysAgo, until = startOfToday))
    }

    @Test
    fun `a server is only its own rows`() {
        assertEquals(35 * minute, NetworkRepository.totalActive(server = "survival"))
        assertEquals(15 * minute, NetworkRepository.totalActive(server = "survival", from = startOfToday))
        assertEquals(0, NetworkRepository.totalActive(server = "creative"))
    }

    @Test
    fun `each server shows its total, its recent time and its players, the busiest first`() {
        val servers = NetworkRepository.servers(recentFrom = sevenDaysAgo)
        assertEquals(listOf("skyblock", "survival"), servers.map { it.server })
        assertEquals(listOf(120 * minute, 35 * minute), servers.map { it.activeMillis })
        assertEquals(listOf(40 * minute, 35 * minute), servers.map { it.recentMillis })
        assertEquals(listOf(1, 2), servers.map { it.players })
    }

    @Test
    fun `the most active players are the network's or one server's`() {
        assertEquals(listOf("Alice" to 150 * minute, "Bob" to 5 * minute), NetworkRepository.top(10).map { it.name to it.activeMillis })
        assertEquals(listOf("Alice" to 30 * minute, "Bob" to 5 * minute), NetworkRepository.top(10, "survival").map { it.name to it.activeMillis })
        assertEquals(1, NetworkRepository.top(1).size)
    }

    @Test
    fun `a player has their time on every server`() {
        val servers = NetworkRepository.playerServers(alice)
        assertEquals(listOf("skyblock" to 120 * minute, "survival" to 30 * minute), servers.map { it.server to it.activeMillis })
        assertEquals(listOf(20 * minute, 10 * minute), servers.map { it.afkMillis })
        assertEquals(listOf(280 * minute, 80 * minute), servers.map { it.connectedMillis })
        assertEquals(70 * minute, NetworkRepository.playerActive(alice, sevenDaysAgo))
        assertEquals(30 * minute, NetworkRepository.playerActive(alice, sevenDaysAgo, server = "survival"))
        assertEquals(15 * minute, NetworkRepository.playerAfk(alice, sevenDaysAgo))
        assertEquals(10 * minute, NetworkRepository.playerAfk(alice, sevenDaysAgo, server = "survival"))
        assertEquals(PlayerServer("survival", 30 * minute, 80 * minute, 10 * minute), NetworkRepository.playerOn(alice, "survival"))
        assertEquals(PlayerServer("creative", 0, 0, 0), NetworkRepository.playerOn(alice, "creative"))
        assertEquals(emptyList(), NetworkRepository.playerServers(UUID.randomUUID()))
    }

    @Test
    fun `AFK totals aggregate across the network and per server`() {
        assertEquals(32 * minute, NetworkRepository.totalAfk())
        assertEquals(10 * minute, NetworkRepository.totalAfk(from = startOfToday))
        assertEquals(12 * minute, NetworkRepository.totalAfk(server = "survival"))
        assertEquals(5 * minute, NetworkRepository.totalAfk(server = "survival", from = startOfToday))
        assertEquals(listOf(20 * minute, 12 * minute), NetworkRepository.servers(recentFrom = sevenDaysAgo).map { it.afkMillis })
    }

    @Test
    fun `server display names are stored and updated cleanly`() {
        assertEquals(emptyMap(), NetworkRepository.serverDisplayNames())
        NetworkRepository.upsertServerDisplayName("survival", "Survival SMP")
        NetworkRepository.upsertServerDisplayName("skyblock", "SkyBlock")
        assertEquals(mapOf("survival" to "Survival SMP", "skyblock" to "SkyBlock"), NetworkRepository.serverDisplayNames())
        NetworkRepository.upsertServerDisplayName("survival", "Survival Classic")
        assertEquals("Survival Classic", NetworkRepository.serverDisplayNames()["survival"])
    }

    @Test
    fun `mergeServer moves and sums colliding timeline slots while preserving network totals`() {
        NetworkRepository.upsertServerDisplayName("survival", "Old Survival")
        val preview = AdminRepository.previewMerge("survival")
        assertEquals(3, preview.rows)
        assertEquals(2, preview.players)
        assertEquals(35 * minute, preview.activeMillis)
        assertEquals(12 * minute, preview.afkMillis)

        // Merging survival into skyblock: Alice has day 100 on BOTH servers (10m+40m=50m active, 3m+5m=8m AFK),
        // plus unique slots (Alice day 94, Bob day 100).
        val merged = AdminRepository.mergeServer("survival", "skyblock")
        assertEquals(preview, merged)
        assertEquals(0L, NetworkRepository.totalActive(server = "survival"))
        assertEquals(155 * minute, NetworkRepository.totalActive(server = "skyblock"))
        assertEquals(32 * minute, NetworkRepository.totalAfk(server = "skyblock"))
        // Whole-network totals remain identical.
        assertEquals(155 * minute, NetworkRepository.totalActive())
        assertEquals(32 * minute, NetworkRepository.totalAfk())
        // Source server's display name entry is removed.
        assertEquals(emptyMap(), NetworkRepository.serverDisplayNames())
        assertEquals(listOf("skyblock"), AdminRepository.servers())
        // Alice on skyblock now has 150m active and 30m AFK; Bob now has 5m active and 2m AFK on skyblock.
        assertEquals(150 * minute, NetworkRepository.playerOn(alice, "skyblock").activeMillis)
        assertEquals(30 * minute, NetworkRepository.playerOn(alice, "skyblock").afkMillis)
        assertEquals(5 * minute, NetworkRepository.playerOn(bob, "skyblock").activeMillis)

        // Moving into a brand-new server name works identically.
        val moved = AdminRepository.mergeServer("skyblock", "realm-one")
        assertEquals(2, moved.players)
        assertEquals(listOf("realm-one"), AdminRepository.servers())
        assertEquals(155 * minute, NetworkRepository.totalActive(server = "realm-one"))

        // Rejects identical source and destination.
        assertFailsWith<IllegalArgumentException> { AdminRepository.mergeServer("realm-one", "realm-one") }
    }
}
