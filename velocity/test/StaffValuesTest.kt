import mc.xalitoria.playtime.velocity.PlaytimeStaffValues
import mc.xalitoria.playtime.velocity.PlaytimeStaffValues.ServerStats
import mc.xalitoria.playtime.velocity.PlaytimeStaffValues.Snapshot
import net.xalitoria.staff.value.StaffValues
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StaffValuesTest {
    @AfterTest
    fun cleanUp() {
        StaffValues.clear()
    }

    @Test
    fun `cold miss schedules async load without blocking and subsequent reads use cached values until TTL`() {
        val alice = UUID(1, 2)
        var now = 1_000L
        var loads = 0
        var reloads = 0
        val pending = ArrayDeque<Runnable>()
        var snap = Snapshot(
            activeMillis = 3_660_000L, // 1h 1m
            afkMillis = 120_000L,      // 2m
            todayActiveMillis = 1_800_000L, // 30m
            weekActiveMillis = 3_600_000L,  // 1h
            servers = 3,
            byServer = mapOf("survival" to ServerStats(activeMillis = 1_200_000L, afkMillis = 60_000L)), // 20m active, 1m afk
        )
        var server: String? = "Survival"
        val provider = PlaytimeStaffValues(
            load = { loads++; snap },
            schedule = { pending.addLast(it) },
            onLoaded = { reloads++ },
            clock = { now },
            ttlMillis = 15_000L,
            currentServer = { server },
        )

        // Cold read returns null immediately and queues exactly one load.
        assertNull(provider.value(null, alice, "playtime-active"))
        assertNull(provider.value(null, alice, "playtime-afk"))
        assertEquals(1, pending.size, "duplicate cold requests must be deduplicated")
        assertEquals(0, loads)

        // Complete background load.
        pending.removeFirst().run()
        assertEquals(1, loads)
        assertEquals(1, reloads, "first load notifies XaliStaff to refresh panels")

        // Cached reads serve all 9 placeholders (network + current server) without re-querying.
        assertEquals("1h 1m", provider.value(null, alice, "playtime-active"))
        assertEquals("2m", provider.value(null, alice, "playtime-afk"))
        assertEquals("1h 3m", provider.value(null, alice, "playtime-total"))
        assertEquals("30m", provider.value(null, alice, "playtime-today"))
        assertEquals("1h", provider.value(null, alice, "playtime-week"))
        assertEquals("3", provider.value(null, alice, "playtime-servers"))
        assertEquals("20m", provider.value(null, alice, "playtime-server-active"))
        assertEquals("1m", provider.value(null, alice, "playtime-server-afk"))
        assertEquals("21m", provider.value(null, alice, "playtime-server-total"))
        server = "creative"
        assertEquals("0s", provider.value(null, alice, "playtime-server-active"))
        assertEquals("0s", provider.value(null, alice, "playtime-server-afk"))
        assertNull(provider.value(null, alice, "unknown"))
        assertEquals(0, pending.size)

        // Past TTL: returns stale value immediately and refreshes in the background without extra reload spam.
        now += 20_000L
        snap = snap.copy(servers = 4)
        assertEquals("3", provider.value(null, alice, "playtime-servers"))
        assertEquals(1, pending.size)
        pending.removeFirst().run()
        assertEquals(2, loads)
        assertEquals(1, reloads)
        assertEquals("4", provider.value(null, alice, "playtime-servers"))
    }

    @Test
    fun `registers and unregisters cleanly in StaffValues`() {
        val provider = PlaytimeStaffValues(schedule = { it.run() })
        val reg = StaffValues.register(provider)
        assertEquals(listOf("xaliplaytime"), StaffValues.providers().map { it.id() })
        assertEquals(9, provider.values().size)
        reg.close()
        assertEquals(emptyList(), StaffValues.providers())
    }
}
