import com.xalitoria.playtime.storage.AdminRepository
import com.xalitoria.playtime.storage.AdminRepository.Sums
import com.xalitoria.playtime.storage.NetworkRepository
import com.xalitoria.playtime.storage.PlaytimeStorage
import com.xalitoria.playtime.storage.TimelineTable
import com.xalitoria.util.time.Period
import com.xalitoria.util.time.PeriodClock
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.runBlocking
import mc.xalitoria.playtime.paper.data.config.MainConfig
import mc.xalitoria.playtime.paper.data.db.DatabaseManager
import mc.xalitoria.playtime.paper.data.db.repository.PlaytimeRepository
import mc.xalitoria.playtime.paper.data.db.repository.PlaytimeRepository.Adjusted
import mc.xalitoria.playtime.paper.data.db.repository.PlaytimeRepository.OfflineImportCandidate
import mc.xalitoria.playtime.paper.data.db.repository.PlaytimeRepository.Totals
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is kept, against a real SQLite file. The tables read the prefix once, so one database serves a class. */
class PlaytimeStore {
    private val alice = UUID.randomUUID()
    private val bob = UUID.randomUUID()
    private val carol = UUID.randomUUID()
    private val minute = 60_000L
    private val day = PlaytimeRepository.MILLIS_PER_DAY
    private val clock = PeriodClock(ZoneOffset.UTC)

    // A fixed "now" in the middle of day 100 (1970-04-11, a Saturday), so the periods have known edges; `d(n)` is the middle of day n.
    private val now = 100 * day + day / 2
    private fun d(n: Int) = n * day + day / 2

    @BeforeTest
    fun database() {
        val file = Files.createTempFile("xaliplaytime-test", ".db").also { it.toFile().deleteOnExit() }
        val config = HikariConfig().apply {
            jdbcUrl = "jdbc:sqlite:$file"
            driverClassName = "org.sqlite.JDBC"
            maximumPoolSize = 1
            connectionInitSql = "PRAGMA foreign_keys = ON"
        }
        DatabaseManager.attach(HikariDataSource(config), MainConfig().database)
    }

    private fun run(block: suspend () -> Unit) = runBlocking<Unit> { block() }

    @Test
    fun `a player found exempt is off the network's boards and that server's, and back when the server takes it back`() = run {
        for ([id, name] in [alice to "Alice", bob to "Bob"]) PlaytimeRepository.joined(id, name, now)
        PlaytimeRepository.add(alice, 9 * minute, 9 * minute, d(100), server = "survival")
        PlaytimeRepository.add(bob, 5 * minute, 5 * minute, d(100), server = "survival")
        PlaytimeRepository.add(alice, 4 * minute, 4 * minute, d(100), server = "skyblock")

        assertTrue(PlaytimeRepository.setExempt(alice, true, "skyblock"))
        assertTrue(!PlaytimeRepository.setExempt(alice, true, "skyblock"), "recorded once")
        assertTrue(!PlaytimeRepository.setExempt(bob, false, "skyblock"), "nothing to take back")
        for (period in [Period.ALL, Period.DAY]) {
            assertEquals([bob], PlaytimeRepository.top(period, 10, clock, now).map { it.player })
            assertEquals([alice, bob], PlaytimeRepository.top(period, 10, clock, now, server = "survival").map { it.player })
            assertEquals([], PlaytimeRepository.top(period, 10, clock, now, server = "skyblock").map { it.player })
        }
        assertEquals(1, PlaytimeRepository.allTops(10, clock, now).getValue(Period.ALL).single().position)
        assertEquals([bob], NetworkRepository.top(10).map { it.player })
        assertEquals([alice, bob], NetworkRepository.top(10, "survival").map { it.player })

        // A merge drops what the server that is gone had found.
        AdminRepository.mergeServer("skyblock", "survival")
        assertEquals([alice, bob], NetworkRepository.top(10).map { it.player })

        PlaytimeRepository.setExempt(alice, true, "survival")
        assertTrue(PlaytimeRepository.purge(alice))
        assertEquals(emptySet(), PlaytimeRepository.exempt())
    }

    @Test
    fun `top queries support more than 1000 exempt players without hitting SQLite parameter limits`() = run {
        PlaytimeRepository.joined(alice, "Alice", now)
        PlaytimeRepository.add(alice, 5 * minute, 5 * minute, d(100), server = "survival")
        for (i in 0 until 1_050) {
            val hidden = UUID.randomUUID()
            PlaytimeRepository.joined(hidden, "Hidden$i", now)
            PlaytimeRepository.add(hidden, 10 * minute, 10 * minute, d(100), server = "survival")
            PlaytimeRepository.setExempt(hidden, true, "survival")
        }
        assertEquals(listOf(alice), PlaytimeRepository.top(Period.ALL, 10, clock, now).map { it.player })
        assertEquals(listOf(alice), PlaytimeRepository.allTops(10, clock, now, server = "survival").getValue(Period.DAY).map { it.player })
        assertEquals(listOf(alice), NetworkRepository.top(10, "survival").map { it.player })
    }

    @Test
    fun `positive adjustments, setServerActive, and importOfflineBatch respect bounds and excluded online players`() = run {
        PlaytimeRepository.joined(alice, "Alice", now)
        val capped = PlaytimeRepository.setServerActive(alice, Long.MAX_VALUE, d(100), "survival")
        assertEquals(PlaytimeRepository.MAX_PLAYTIME_MILLIS, capped.serverTotals.active)
        val extra = PlaytimeRepository.adjust(alice, 60_000L, d(100), "survival")
        assertEquals(0L, extra.applied)

        val imported = PlaytimeRepository.importOfflineBatch(
            [
                OfflineImportCandidate(bob, "Bob", 60_000L, 1_000_000L, 2_000_000L),
                OfflineImportCandidate(carol, "Carol", 60_000L, 1_000_000L, 2_000_000L),
            ],
            apply = true,
            server = "survival",
            exclude = setOf(bob),
        )
        assertEquals(1, imported.imported)
        assertEquals(1, imported.skipped)
        assertEquals(0L, PlaytimeRepository.serverActive(bob, "survival"))
        assertEquals(60_000L, PlaytimeRepository.serverActive(carol, "survival"))
    }

    @Test
    fun `a player who joins has a row and nothing counted, and joining again counts the join`() = run {
        val first = PlaytimeRepository.joined(alice, "Alice", now)
        assertEquals(0, first.network.active)
        assertEquals(0, first.network.connected)
        assertEquals(0, first.server.active)
        PlaytimeRepository.add(alice, 5 * minute, 7 * minute, d(100))
        val second = PlaytimeRepository.joined(alice, "Alice", now + 1)
        assertEquals(5 * minute, second.network.active)
        assertEquals(7 * minute, second.network.connected)
        assertEquals(5 * minute, second.server.active)
        assertEquals(2, PlaytimeRepository.stats(alice, clock, now)?.joins)
        assertEquals(now, PlaytimeRepository.stats(alice, clock, now)?.firstSeen)
        assertEquals(now + 1, PlaytimeRepository.stats(alice, clock, now)?.lastSeen)
    }

    @Test
    fun `each server's time is kept apart and the totals are all of it`() = run {
        PlaytimeRepository.joined(alice, "Alice", now)
        PlaytimeRepository.add(alice, 3 * minute, 3 * minute, d(100), "survival")
        PlaytimeRepository.add(alice, 4 * minute, 5 * minute, d(100), "skyblock")
        val totals = PlaytimeRepository.add(alice, 1 * minute, 1 * minute, d(100), "survival")
        assertEquals(8 * minute, totals.network.active)
        assertEquals(4 * minute, totals.server.active)
        val servers = NetworkRepository.servers(recentFrom = clock.window(Period.DAY, now).from).associateBy { it.server }
        assertEquals(4 * minute, servers.getValue("survival").activeMillis)
        assertEquals(4 * minute, servers.getValue("skyblock").activeMillis)
        assertEquals(8 * minute, NetworkRepository.totalActive(from = clock.window(Period.DAY, now).from))
        assertEquals(PlaytimeRepository.stats(alice, clock, now)?.activeTodayMillis, 8 * minute)
    }

    @Test
    fun `time from before the plugin is brought in once per server, on the day the player first played`() = run {
        PlaytimeRepository.joined(alice, "Alice", now)
        val totals = PlaytimeRepository.importHistory(alice, 90 * minute, d(40), "survival")
        assertEquals(90 * minute, totals?.network?.active)
        assertEquals(90 * minute, totals?.network?.connected)
        assertEquals(90 * minute, totals?.server?.active)
        // Not again, even after more was added; and nothing to bring in is no row at all.
        assertNull(PlaytimeRepository.importHistory(alice, 90 * minute, d(40), "survival"))
        assertNull(PlaytimeRepository.importHistory(bob, 0, d(40), "survival"))
        // Another server of the same player has its own.
        val skyblock = PlaytimeRepository.importHistory(alice, 30 * minute, d(40), "skyblock")
        assertEquals(120 * minute, skyblock?.network?.active)
        assertEquals(30 * minute, skyblock?.server?.active)
        assertEquals(0, PlaytimeRepository.stats(alice, clock, now)?.activeMonthMillis)
        assertEquals(90 * minute, PlaytimeRepository.serverActive(alice, "survival"))
    }

    @Test
    fun `an admin adds, takes away and sets the time of a server, no more than it has`() = run {
        PlaytimeRepository.joined(alice, "Alice", now)
        PlaytimeRepository.add(alice, 10 * minute, 12 * minute, d(99), "survival")
        PlaytimeRepository.add(alice, 20 * minute, 25 * minute, d(100), "survival")
        PlaytimeRepository.add(alice, 50 * minute, 50 * minute, d(100), "skyblock")

        assertEquals(
            Adjusted(5 * minute, Totals(85 * minute, 92 * minute), Totals(35 * minute, 42 * minute)),
            PlaytimeRepository.adjust(alice, 5 * minute, d(100), "survival"),
        )
        // Newest day first: day 100 has 25, so day 99 is untouched by taking 20.
        val taken = PlaytimeRepository.adjust(alice, -20 * minute, d(100), "survival")
        assertEquals(-20 * minute, taken.applied)
        assertEquals(65 * minute, taken.totals.active)
        assertEquals(15 * minute, taken.serverTotals.active)
        assertEquals(10 * minute, PlaytimeRepository.days(alice, 5, clock, now).single { it.day == 99L }.activeMillis)
        // Only 15 minutes are left on survival; the 50 of skyblock are not touched.
        val less = PlaytimeRepository.adjust(alice, -60 * minute, d(100), "survival")
        assertEquals(-15 * minute, less.applied)
        assertEquals(50 * minute, less.totals.active)
        assertEquals(0, less.serverTotals.active)
        assertEquals(0, PlaytimeRepository.serverActive(alice, "survival"))

        val setUp = PlaytimeRepository.setServerActive(alice, 70 * minute, d(100), "survival")
        assertEquals(120 * minute, setUp.totals.active)
        assertEquals(70 * minute, setUp.serverTotals.active)
        val setDown = PlaytimeRepository.setServerActive(alice, 10 * minute, d(100), "survival")
        assertEquals(60 * minute, setDown.totals.active)
        assertEquals(10 * minute, setDown.serverTotals.active)
        assertEquals(10 * minute, PlaytimeRepository.serverActive(alice, "survival"))
    }

    @Test
    fun `AFK time is added with the rest and the total is active plus AFK`() = run {
        PlaytimeRepository.joined(alice, "Alice", now)
        PlaytimeRepository.add(alice, 10 * minute, 14 * minute, d(100), "survival", afk = 4 * minute)
        val totals = PlaytimeRepository.add(alice, 5 * minute, 6 * minute, d(101), "skyblock", afk = minute)
        assertEquals(Totals(15 * minute, 20 * minute, 5 * minute), totals.network)
        assertEquals(Totals(5 * minute, 6 * minute, minute), totals.server)
        val stats = PlaytimeRepository.stats(alice, clock, now)!!
        assertEquals(5 * minute, stats.afkMillis)
        assertEquals(20 * minute, stats.totalMillis)
        assertEquals(listOf(4 * minute), PlaytimeRepository.days(alice, 30, clock, now).filter { it.day == 100L }.map { it.afkMillis })
        assertEquals(5 * minute, NetworkRepository.playerServers(alice).sumOf { it.afkMillis })
        // What an online player has earned and not saved is added to it for the display.
        assertEquals(8 * minute, stats.plus(3 * minute, 3 * minute, 6 * minute).afkMillis)
    }

    @Test
    fun `an admin's added time is active, and taking time away leaves the AFK time alone`() = run {
        PlaytimeRepository.joined(alice, "Alice", now)
        PlaytimeRepository.add(alice, 10 * minute, 14 * minute, d(100), "survival", afk = 4 * minute)
        PlaytimeRepository.adjust(alice, 5 * minute, d(100), "survival")
        val totals = PlaytimeRepository.adjust(alice, -12 * minute, d(100), "survival").totals
        assertEquals(3 * minute, totals.active)
        assertEquals(4 * minute, totals.afk)
    }

    @Test
    fun `a reset takes the time on one server and keeps the player from being imported again there`() = run {
        PlaytimeRepository.joined(alice, "Alice", now)
        PlaytimeRepository.add(alice, 10 * minute, 12 * minute, d(100), "survival", afk = 2 * minute)
        PlaytimeRepository.add(alice, 20 * minute, 20 * minute, d(100), "skyblock")
        val taken = AdminRepository.resetPlayer(alice, "survival", d(100))
        assertEquals(Sums(10 * minute, 2 * minute, 12 * minute), taken)
        val stats = PlaytimeRepository.stats(alice, clock, now)!!
        assertEquals(20 * minute, stats.activeMillis, "the other server's time stays")
        assertEquals(0, stats.afkMillis)
        assertEquals(0, AdminRepository.playerOn(alice, "survival").active)
        assertEquals(20 * minute, AdminRepository.playerOn(alice, "skyblock").active)
        assertEquals(0, NetworkRepository.totalActive(server = "survival"))
        assertNull(PlaytimeRepository.importHistory(alice, 99 * minute, d(40), "survival"))
        assertEquals(1, stats.joins)
        // Nothing to take is not an error.
        assertEquals(Sums(0, 0, 0), AdminRepository.resetPlayer(bob.also { runBlocking { PlaytimeRepository.joined(it, "Bob", now) } }, "survival", 100))
    }

    @Test
    fun `a purge of a server takes the time of everyone on it and leaves the other servers and the players`() = run {
        for ([player, name] in [alice to "Alice", bob to "Bob", carol to "Carol"]) PlaytimeRepository.joined(player, name, now)
        PlaytimeRepository.add(alice, 10 * minute, 12 * minute, d(100), "survival", afk = 2 * minute)
        PlaytimeRepository.add(alice, 20 * minute, 20 * minute, d(100), "skyblock")
        PlaytimeRepository.add(bob, 30 * minute, 31 * minute, d(99), "survival", afk = minute)
        PlaytimeRepository.add(carol, 5 * minute, 5 * minute, d(100), "skyblock")
        assertEquals(2, AdminRepository.purgeServer("survival", d(100)))
        assertEquals(0, NetworkRepository.totalActive(server = "survival"))
        assertEquals(25 * minute, NetworkRepository.totalActive(server = "skyblock"))
        assertEquals(25 * minute, NetworkRepository.totalActive(), "the totals follow the rows")
        val bobNow = PlaytimeRepository.stats(bob, clock, now)!!
        assertEquals(0, bobNow.activeMillis)
        assertEquals(0, bobNow.afkMillis)
        assertEquals(0, bobNow.connectedMillis)
        assertEquals(1, bobNow.joins)
        assertEquals(20 * minute, PlaytimeRepository.stats(alice, clock, now)?.activeMillis)
        assertEquals(0, PlaytimeRepository.stats(alice, clock, now)?.afkMillis)
        assertNull(PlaytimeRepository.importHistory(bob, 99 * minute, d(40), "survival"), "a purged server's history is not brought in again")
        // Nothing under that name is nothing purged; the names that have time are listed.
        assertEquals(0, AdminRepository.purgeServer("creative", d(100)))
        assertEquals(listOf("skyblock", "survival"), AdminRepository.servers())
    }

    @Test
    fun `a player is found by name in any case, for the console commands`() = run {
        PlaytimeRepository.joined(alice, "Alice", now)
        assertEquals(alice, AdminRepository.player("aLiCe")?.uuid)
        assertNull(AdminRepository.player("nobody"))
    }

    @Test
    fun `a purge deletes the player, and the inactive ones are counted before they are deleted`() = run {
        PlaytimeRepository.joined(alice, "Alice", now)
        PlaytimeRepository.joined(bob, "Bob", now + 10 * day)
        PlaytimeRepository.add(alice, minute, minute, d(100))
        PlaytimeRepository.add(bob, minute, minute, d(100))
        PlaytimeRepository.joined(carol, "Carol", now + 11 * day)
        val before = now + 5 * day
        assertEquals(1, PlaytimeRepository.purgeInactive(before, delete = false, keep = emptySet()))
        assertNotNull(PlaytimeRepository.stats(alice, clock, now))
        assertEquals(0, PlaytimeRepository.purgeInactive(before, delete = true, keep = setOf(alice)))
        assertEquals(1, PlaytimeRepository.purgeInactive(before, delete = true, keep = emptySet()))
        assertNull(PlaytimeRepository.stats(alice, clock, now))
        assertNotNull(PlaytimeRepository.stats(bob, clock, now))
        assertEquals(true, PlaytimeRepository.purge(bob))
        assertEquals(false, PlaytimeRepository.purge(bob))
        assertEquals(0, NetworkRepository.totalActive())
    }

    @Test
    fun `time is added, never set, to the total and to the day`() = run {
        PlaytimeRepository.joined(alice, "Alice", now)
        assertEquals(3 * minute, PlaytimeRepository.add(alice, 3 * minute, 4 * minute, d(100)).network.active)
        val totals = PlaytimeRepository.add(alice, 2 * minute, 2 * minute, d(100))
        assertEquals(5 * minute, totals.network.active)
        assertEquals(6 * minute, totals.network.connected)
        val days = PlaytimeRepository.days(alice, 7, clock, now)
        assertEquals(1, days.size, "both went to one row")
        assertEquals(5 * minute, days.single().activeMillis)
    }

    @Test
    fun `a player the database has not seen has no stats`() = run {
        assertNull(PlaytimeRepository.stats(alice, clock, now))
    }

    private fun at(text: String) = LocalDateTime.parse(text).toInstant(ZoneOffset.UTC).toEpochMilli()

    @Test
    fun `a time is kept in the slot it was earned in, with its timestamp`() = run {
        PlaytimeRepository.joined(alice, "Alice", now)
        val first = at("2026-06-17T10:07:30")
        PlaytimeRepository.add(alice, minute, minute, first)
        PlaytimeRepository.add(alice, 2 * minute, 2 * minute, at("2026-06-17T10:14:59"))   // the same quarter of an hour
        PlaytimeRepository.add(alice, 4 * minute, 4 * minute, at("2026-06-17T10:15:00"))   // the next one
        val slots = transaction(DatabaseManager.database) {
            TimelineTable.selectAll().orderBy(TimelineTable.at).map { it[TimelineTable.at] to it[TimelineTable.active] }
        }
        assertEquals(listOf(at("2026-06-17T10:00:00") to 3 * minute, at("2026-06-17T10:15:00") to 4 * minute), slots)
        assertEquals(0, PlaytimeStorage.slotOf(first) % PlaytimeStorage.SLOT_MILLIS)
        assertEquals(-PlaytimeStorage.SLOT_MILLIS, PlaytimeStorage.slotOf(-1))
    }

    @Test
    fun `the calendar periods are the current day, week, month and year of the clock`() = run {
        // Wednesday June 17, 2026 is in ISO week 25, which began on Monday June 15.
        val wednesday = at("2026-06-17T12:00:00")
        PlaytimeRepository.joined(alice, "Alice", wednesday)
        PlaytimeRepository.add(alice, 1 * minute, 1 * minute, at("2026-06-17T00:00:00"))      // today, from its first moment
        PlaytimeRepository.add(alice, 10 * minute, 10 * minute, at("2026-06-15T09:00:00"))    // Monday: this week
        PlaytimeRepository.add(alice, 100 * minute, 100 * minute, at("2026-06-14T23:45:00"))  // Sunday: last week, this month
        PlaytimeRepository.add(alice, 1000 * minute, 1000 * minute, at("2026-06-01T00:00:00"))  // the first of the month
        PlaytimeRepository.add(alice, 10_000 * minute, 10_000 * minute, at("2026-05-31T23:45:00")) // last month, this year
        PlaytimeRepository.add(alice, 100_000 * minute, 100_000 * minute, at("2026-01-01T00:00:00")) // the first of the year
        PlaytimeRepository.add(alice, 1_000_000 * minute, 1_000_000 * minute, at("2025-12-31T23:45:00")) // last year
        val stats = assertNotNull(PlaytimeRepository.stats(alice, clock, wednesday))
        assertEquals(1 * minute, stats.activeTodayMillis)
        assertEquals(11 * minute, stats.activeWeekMillis)
        assertEquals(1111 * minute, stats.activeMonthMillis)
        assertEquals(111_111 * minute, stats.activeYearMillis)
        assertEquals(1_111_111 * minute, stats.activeMillis)
        assertEquals(1_111_111 * minute, stats.of(Period.ALL))
    }

    @Test
    fun `a rolling period looks back from now and does not care where a calendar period begins`() = run {
        val now = at("2026-06-17T12:00:00")
        PlaytimeRepository.joined(alice, "Alice", now)
        PlaytimeRepository.add(alice, 1 * minute, 1 * minute, at("2026-06-17T11:45:00"))      // 15 minutes ago
        PlaytimeRepository.add(alice, 10 * minute, 10 * minute, at("2026-06-16T12:00:00"))    // exactly 24 hours ago: in
        PlaytimeRepository.add(alice, 100 * minute, 100 * minute, at("2026-06-16T11:45:00"))  // 24 hours and 15 minutes ago: out of the day
        PlaytimeRepository.add(alice, 1000 * minute, 1000 * minute, at("2026-06-10T12:00:00")) // 7 days ago: in the week
        PlaytimeRepository.add(alice, 10_000 * minute, 10_000 * minute, at("2026-06-10T11:45:00")) // out of the week, in the month
        PlaytimeRepository.add(alice, 100_000 * minute, 100_000 * minute, at("2025-06-17T12:00:00")) // 365 days ago: in the year
        PlaytimeRepository.add(alice, 1_000_000 * minute, 1_000_000 * minute, at("2025-06-17T11:45:00")) // out
        val stats = assertNotNull(PlaytimeRepository.stats(alice, clock, now))
        assertEquals(11 * minute, stats.of(Period.ROLLING_DAY))
        assertEquals(1111 * minute, stats.of(Period.ROLLING_WEEK))
        assertEquals(11_111 * minute, stats.of(Period.ROLLING_MONTH))
        assertEquals(111_111 * minute, stats.of(Period.ROLLING_YEAR))
        assertEquals(1, PlaytimeRepository.top(Period.ROLLING_DAY, 10, clock, now).size)
        assertEquals(11 * minute, PlaytimeRepository.top(Period.ROLLING_DAY, 10, clock, now).single().activeMillis)
    }

    @Test
    fun `the periods follow the clock's time zone, so a late evening in New York is already tomorrow in UTC`() = run {
        val newYork = PeriodClock(ZoneId.of("America/New_York"))
        val evening = LocalDateTime.parse("2026-06-17T21:00:00").atZone(ZoneId.of("America/New_York")).toInstant().toEpochMilli() // 01:00 on the 18th in UTC
        PlaytimeRepository.joined(alice, "Alice", evening)
        PlaytimeRepository.add(alice, 5 * minute, 5 * minute, evening)
        val later = evening + 30 * minute
        assertEquals(5 * minute, PlaytimeRepository.stats(alice, newYork, later)?.activeTodayMillis)
        assertEquals(5 * minute, PlaytimeRepository.stats(alice, clock, later)?.activeTodayMillis)
        // At 00:30 on the 18th in New York (04:30 in UTC) the 17th is over there, and it is the same day as the time in UTC.
        val nextDay = LocalDateTime.parse("2026-06-18T00:30:00").atZone(ZoneId.of("America/New_York")).toInstant().toEpochMilli()
        assertEquals(0, PlaytimeRepository.stats(alice, newYork, nextDay)?.activeTodayMillis)
        assertEquals(5 * minute, PlaytimeRepository.stats(alice, clock, nextDay)?.activeTodayMillis)
        assertEquals(5 * minute, PlaytimeRepository.stats(alice, newYork, nextDay)?.activeWeekMillis)
        assertEquals(listOf(clock.dayOf(at("2026-06-18T01:00:00"))), PlaytimeRepository.days(alice, 5, clock, later).map { it.day })
        assertEquals(listOf(newYork.dayOf(evening)), PlaytimeRepository.days(alice, 5, newYork, later).map { it.day })
    }

    @Test
    fun `leaderboards are ordered, share places for equal times and leave out those who did not play`() = run {
        for ([id, name] in [alice to "Alice", bob to "Bob", carol to "Carol"]) PlaytimeRepository.joined(id, name, now)
        PlaytimeRepository.add(alice, 30 * minute, 30 * minute, d(100))
        PlaytimeRepository.add(bob, 30 * minute, 30 * minute, d(100))
        PlaytimeRepository.add(carol, 100 * minute, 100 * minute, d(90))

        val all = PlaytimeRepository.top(Period.ALL, 10, clock, now)
        assertEquals(listOf("Carol", "Alice", "Bob").sorted(), all.map { it.name }.sorted())
        assertEquals("Carol", all.first().name)
        assertEquals(listOf(1, 2, 2), all.map { it.position })

        val today = PlaytimeRepository.top(Period.DAY, 10, clock, now)
        assertEquals(setOf("Alice", "Bob"), today.map { it.name }.toSet(), "Carol played 10 days ago")
        assertEquals(listOf(1, 1), today.map { it.position })

        assertEquals(1, PlaytimeRepository.top(Period.ALL, 1, clock, now).size)
        // Day 90 is Wednesday April 1, 1970: this month, but not this week (which began on Monday April 6, day 95).
        assertEquals(setOf("Alice", "Bob", "Carol"), PlaytimeRepository.top(Period.MONTH, 10, clock, now).map { it.name }.toSet())
        assertEquals(setOf("Alice", "Bob"), PlaytimeRepository.top(Period.WEEK, 10, clock, now).map { it.name }.toSet())
        assertEquals(setOf("Alice", "Bob", "Carol"), PlaytimeRepository.top(Period.YEAR, 10, clock, now).map { it.name }.toSet())
        assertEquals(setOf("Alice", "Bob", "Carol"), PlaytimeRepository.top(Period.ROLLING_MONTH, 10, clock, now).map { it.name }.toSet())
    }

    @Test
    fun `players are found by name in any case, the latest holder of a name first`() = run {
        PlaytimeRepository.joined(alice, "Alice", now)
        assertEquals(alice, PlaytimeRepository.byName("aLiCe")?.uuid)
        assertNull(PlaytimeRepository.byName("Nobody"))
        PlaytimeRepository.joined(bob, "alice", now + 5)
        assertEquals(bob, PlaytimeRepository.byName("ALICE")?.uuid)
    }

    @Test
    fun `the days of a player are the latest ones, newest first`() = run {
        PlaytimeRepository.joined(alice, "Alice", now)
        for (n in 90..100) PlaytimeRepository.add(alice, minute, minute, d(n), "survival")
        PlaytimeRepository.add(alice, 2 * minute, 3 * minute, d(100), "skyblock", afk = minute)
        val days = PlaytimeRepository.days(alice, 3, clock, now)
        assertEquals(listOf(100L, 99L, 98L), days.map { it.day })
        assertEquals(3 * minute, days.first().activeMillis, "same day across servers is summed into one row")
        assertEquals(minute, days.first().afkMillis)
        AdminRepository.resetPlayer(alice, "survival", d(100))
        AdminRepository.resetPlayer(alice, "skyblock", d(100))
        assertTrue(PlaytimeRepository.days(alice, 3, clock, now).isEmpty(), "empty reset markers are omitted")
    }

    @Test
    fun `places are shared by equal times`() {
        val ranked = PlaytimeRepository.rank([Triple(alice, "A", 9L), Triple(bob, "B", 5L), Triple(carol, "C", 5L), Triple(UUID.randomUUID(), "D", 1L)])
        assertEquals(listOf(1, 2, 2, 4), ranked.map { it.position })
    }

    @Test
    fun `proxy mode queries separate local server active and AFK stats and leaderboards from the whole network`() = run {
        PlaytimeRepository.joined(alice, "Alice", now, "survival")
        PlaytimeRepository.joined(bob, "Bob", now, "survival")
        // Alice: 10m active + 2m AFK today on survival, 40m active + 8m AFK today on skyblock, 30m active + 5m AFK 10 days ago on survival.
        PlaytimeRepository.add(alice, 10 * minute, 12 * minute, d(100), "survival", afk = 2 * minute)
        PlaytimeRepository.add(alice, 30 * minute, 35 * minute, d(90), "survival", afk = 5 * minute)
        PlaytimeRepository.add(alice, 40 * minute, 48 * minute, d(100), "skyblock", afk = 8 * minute)
        // Bob: 25m active + 4m AFK today on survival, nothing on skyblock.
        PlaytimeRepository.add(bob, 25 * minute, 29 * minute, d(100), "survival", afk = 4 * minute)

        // Joined on survival returns both network and local server totals.
        val joined = PlaytimeRepository.joined(alice, "Alice", now + 1, "survival")
        assertEquals(Totals(80 * minute, 95 * minute, 15 * minute), joined.network)
        assertEquals(Totals(40 * minute, 47 * minute, 7 * minute), joined.server)

        // Scoped stats for survival return local server, whole network, and per-server breakdown in one call.
        val scoped = assertNotNull(PlaytimeRepository.scopedStats(alice, clock, localServer = "survival", splitLocal = true, now = now))
        assertEquals(80 * minute, scoped.network.activeMillis)
        assertEquals(15 * minute, scoped.network.afkMillis)
        assertEquals(95 * minute, scoped.network.totalMillis)
        assertEquals(50 * minute, scoped.network.activeTodayMillis)
        assertEquals(10 * minute, scoped.network.afkOf(Period.DAY))

        assertEquals(40 * minute, scoped.server.activeMillis)
        assertEquals(7 * minute, scoped.server.afkMillis)
        assertEquals(47 * minute, scoped.server.totalMillis)
        assertEquals(10 * minute, scoped.server.activeTodayMillis)
        assertEquals(2 * minute, scoped.server.afkOf(Period.DAY))
        assertEquals(40 * minute, scoped.server.activeMonthMillis)
        assertEquals(7 * minute, scoped.server.afkOf(Period.MONTH))

        assertEquals(listOf("skyblock", "survival"), scoped.servers.map { it.server })
        assertEquals(listOf(40 * minute, 40 * minute), scoped.servers.map { it.activeMillis })
        assertEquals(listOf(8 * minute, 7 * minute), scoped.servers.map { it.afkMillis })

        // Live pending time on survival adds to network, local server, and survival breakdown only.
        val live = scoped.plus(5 * minute, 1 * minute, 6 * minute, "survival")
        assertEquals(85 * minute, live.network.activeMillis)
        assertEquals(16 * minute, live.network.afkMillis)
        assertEquals(45 * minute, live.server.activeMillis)
        assertEquals(8 * minute, live.server.afkMillis)
        assertEquals(45 * minute, live.servers.single { it.server == "survival" }.activeMillis)
        assertEquals(40 * minute, live.servers.single { it.server == "skyblock" }.activeMillis)

        // Per-server stats via stats(..., server = "skyblock") and days(..., server = "survival").
        val sky = assertNotNull(PlaytimeRepository.stats(alice, clock, now, server = "skyblock"))
        assertEquals(40 * minute, sky.activeMillis)
        assertEquals(8 * minute, sky.afkMillis)
        assertEquals(40 * minute, sky.activeTodayMillis)
        assertEquals(listOf(100L), PlaytimeRepository.days(alice, 30, clock, now, server = "skyblock").map { it.day })
        assertEquals(listOf(100L, 90L), PlaytimeRepository.days(alice, 30, clock, now, server = "survival").map { it.day })

        // Leaderboards: Alice leads network today (50m vs Bob's 25m), but Bob leads survival today (25m vs Alice's 10m).
        assertEquals(listOf("Alice", "Bob"), PlaytimeRepository.top(Period.DAY, 10, clock, now).map { it.name })
        assertEquals(listOf("Bob", "Alice"), PlaytimeRepository.top(Period.DAY, 10, clock, now, server = "survival").map { it.name })
        assertEquals(listOf("Alice", "Bob"), PlaytimeRepository.top(Period.ALL, 10, clock, now, server = "survival").map { it.name })
        assertEquals(listOf("Alice"), PlaytimeRepository.top(Period.ALL, 10, clock, now, server = "skyblock").map { it.name })
    }
}
