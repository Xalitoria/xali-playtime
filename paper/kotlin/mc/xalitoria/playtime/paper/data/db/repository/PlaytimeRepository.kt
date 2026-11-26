package mc.xalitoria.playtime.paper.data.db.repository

import mc.xalitoria.playtime.paper.data.db.DatabaseManager.dbTransaction
import com.xalitoria.playtime.storage.PlayerTable
import com.xalitoria.playtime.storage.PlaytimeStorage
import com.xalitoria.playtime.storage.PlaytimeTable
import com.xalitoria.playtime.storage.TimelineTable
import com.xalitoria.util.time.Period
import com.xalitoria.util.time.PeriodClock
import mc.xalitoria.playtime.paper.data.model.Day
import mc.xalitoria.playtime.paper.data.model.Profile
import mc.xalitoria.playtime.paper.data.model.Ranked
import mc.xalitoria.playtime.paper.data.model.Stats
import org.jetbrains.exposed.v1.core.Case
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.longLiteral
import org.jetbrains.exposed.v1.core.minus
import org.jetbrains.exposed.v1.core.plus
import org.jetbrains.exposed.v1.core.sum
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.util.UUID
import kotlin.uuid.toJavaUuid
import kotlin.uuid.toKotlinUuid

/**
 * Everything the plugin keeps. Time is only ever added to (`UPDATE ... SET active = active + ?`), never set, so servers that
 * share the database lose nothing of what the others wrote.
 */
object PlaytimeRepository {
    /** What [joined] returns: what the player has already, to carry on from. */
    data class Totals(val active: Long, val connected: Long, val afk: Long = 0)

    /** Makes the row of the player [uuid] or brings their name and time up to date, counts a join, and returns their totals. */
    suspend fun joined(uuid: UUID, name: String, now: Long = System.currentTimeMillis()): Totals = dbTransaction {
        val id = uuid.toKotlinUuid()
        val updated = PlayerTable.update({ PlayerTable.uuid eq id }) {
            it[PlayerTable.name] = name
            it[nameLower] = name.lowercase()
            it[lastSeen] = now
        }
        if (updated == 0) {
            val inserted = PlayerTable.insertIgnore {
                it[PlayerTable.uuid] = id
                it[PlayerTable.name] = name
                it[nameLower] = name.lowercase()
                it[firstSeen] = now
                it[lastSeen] = now
            }
            // Another server inserted it between the two statements.
            if (inserted.insertedCount == 0) PlayerTable.update({ PlayerTable.uuid eq id }) { it[lastSeen] = now }
        }
        ensureTotals(id)
        PlaytimeTable.update({ PlaytimeTable.player eq id }) { it[joins] = joins + 1 }
        totals(id)
    }

    /** The row of the player in [PlaytimeTable] exists afterwards. InnoDB: look first, since `INSERT IGNORE` of a row that exists locks it. */
    private fun JdbcTransaction.ensureTotals(id: kotlin.uuid.Uuid) {
        if (PlaytimeTable.selectAll().where { PlaytimeTable.player eq id }.empty()) {
            PlaytimeTable.insertIgnore { it[player] = id }
        }
    }

    private fun JdbcTransaction.totals(id: kotlin.uuid.Uuid): Totals {
        val row = PlaytimeTable.selectAll().where { PlaytimeTable.player eq id }.single()
        return Totals(row[PlaytimeTable.active], row[PlaytimeTable.connected], row[PlaytimeTable.afk])
    }

    /**
     * Adds [active], [afk] and [connected] milliseconds to the player's total and to their slot of time ([at], milliseconds since the
     * epoch; see [PlaytimeStorage.slotOf]) on this server ([server], the `server-name`) and returns the totals afterwards. One transaction.
     */
    suspend fun add(uuid: UUID, active: Long, connected: Long, at: Long, server: String = PlaytimeStorage.server, afk: Long = 0): Totals = dbTransaction {
        val id = uuid.toKotlinUuid()
        ensureTotals(id)
        PlaytimeTable.update({ PlaytimeTable.player eq id }) {
            it[PlaytimeTable.active] = PlaytimeTable.active + active
            it[PlaytimeTable.afk] = PlaytimeTable.afk + afk
            it[PlaytimeTable.connected] = PlaytimeTable.connected + connected
        }
        val slot = PlaytimeStorage.slotOf(at)
        val row = (TimelineTable.player eq id) and (TimelineTable.at eq slot) and (TimelineTable.server eq server)
        var updated = TimelineTable.update({ row }) {
            it[TimelineTable.active] = TimelineTable.active + active
            it[TimelineTable.afk] = TimelineTable.afk + afk
            it[TimelineTable.connected] = TimelineTable.connected + connected
        }
        if (updated == 0 && TimelineTable.insertIgnore {
                it[player] = id
                it[TimelineTable.at] = slot
                it[TimelineTable.server] = server
                it[TimelineTable.active] = active
                it[TimelineTable.afk] = afk
                it[TimelineTable.connected] = connected
            }.insertedCount == 0
        ) {
            // Another server made the slot's row between the two statements.
            updated = TimelineTable.update({ row }) {
                it[TimelineTable.active] = TimelineTable.active + active
                it[TimelineTable.afk] = TimelineTable.afk + afk
                it[TimelineTable.connected] = TimelineTable.connected + connected
            }
        }
        totals(id)
    }

    /**
     * Brings in the time a player had on this server before the plugin: [active] milliseconds, put at [at] on [server] as both
     * active and connected time. Only when the player has no time of this server yet, in one transaction, and the player must
     * have been through [joined]. Returns the totals afterwards, or null when there was nothing to bring in.
     */
    suspend fun importHistory(uuid: UUID, active: Long, at: Long, server: String = PlaytimeStorage.server): Totals? = dbTransaction {
        if (active <= 0 || hasServerRows(uuid.toKotlinUuid(), server)) return@dbTransaction null
        add(uuid, active, active, at, server)
    }

    private fun JdbcTransaction.hasServerRows(id: kotlin.uuid.Uuid, server: String): Boolean =
        !TimelineTable.selectAll().where { (TimelineTable.player eq id) and (TimelineTable.server eq server) }.limit(1).empty()

    /** The active milliseconds [uuid] has on [server]. */
    suspend fun serverActive(uuid: UUID, server: String = PlaytimeStorage.server): Long = dbTransaction { serverActive(uuid.toKotlinUuid(), server) }

    private fun JdbcTransaction.serverActive(id: kotlin.uuid.Uuid, server: String): Long {
        val sum = TimelineTable.active.sum()
        return TimelineTable.select(sum).where { (TimelineTable.player eq id) and (TimelineTable.server eq server) }.singleOrNull()?.get(sum) ?: 0
    }

    /** What [adjust] did: the milliseconds that were added (positive) or taken away (negative), and the totals afterwards. */
    data class Adjusted(val applied: Long, val totals: Totals)

    /**
     * Adds [delta] milliseconds to the player's time on [server] (at [at]), or takes it away: newest slot first, and no more than
     * the server has of it. The player must have been through [joined]. One transaction.
     */
    suspend fun adjust(uuid: UUID, delta: Long, at: Long, server: String = PlaytimeStorage.server): Adjusted = dbTransaction { adjust(uuid.toKotlinUuid(), delta, at, server) }

    /** Sets the player's time on [server] to [target] milliseconds, by [adjust]ing it by the difference. */
    suspend fun setServerActive(uuid: UUID, target: Long, at: Long, server: String = PlaytimeStorage.server): Adjusted = dbTransaction {
        val id = uuid.toKotlinUuid()
        adjust(id, target - serverActive(id, server), at, server)
    }

    private suspend fun JdbcTransaction.adjust(id: kotlin.uuid.Uuid, delta: Long, at: Long, server: String): Adjusted {
        if (delta >= 0) return Adjusted(delta, add(id.toJavaUuid(), delta, delta, at, server))
        var left = -delta
        val rows = TimelineTable.selectAll()
            .where { (TimelineTable.player eq id) and (TimelineTable.server eq server) and (TimelineTable.active greaterEq 1) }
            .orderBy(TimelineTable.at, SortOrder.DESC)
            .map { Triple(it[TimelineTable.at], it[TimelineTable.active], it[TimelineTable.connected]) }
        var connectedTaken = 0L
        for ([rowAt, rowActive, rowConnected] in rows) {
            if (left == 0L) break
            val take = minOf(left, rowActive)
            val takeConnected = minOf(take, rowConnected)
            TimelineTable.update({ (TimelineTable.player eq id) and (TimelineTable.at eq rowAt) and (TimelineTable.server eq server) }) {
                it[TimelineTable.active] = TimelineTable.active - take
                it[TimelineTable.connected] = TimelineTable.connected - takeConnected
            }
            left -= take
            connectedTaken += takeConnected
        }
        val removed = -delta - left
        ensureTotals(id)
        val row = PlaytimeTable.selectAll().where { PlaytimeTable.player eq id }.single()
        PlaytimeTable.update({ PlaytimeTable.player eq id }) {
            it[PlaytimeTable.active] = minOf(row[PlaytimeTable.active], removed).let { gone -> PlaytimeTable.active - gone }
            it[PlaytimeTable.connected] = minOf(row[PlaytimeTable.connected], connectedTaken).let { gone -> PlaytimeTable.connected - gone }
        }
        return Adjusted(-removed, totals(id))
    }

    /** Deletes everything about the player, on every server. Returns whether they were there. */
    suspend fun purge(uuid: UUID): Boolean = dbTransaction { purgeIds(listOf(uuid.toKotlinUuid())) > 0 }

    /** How many players were last seen before [before] (milliseconds since the epoch), and with [delete] they are deleted. */
    suspend fun purgeInactive(before: Long, delete: Boolean, keep: Set<UUID>): Int = dbTransaction {
        val ids = PlayerTable.selectAll().where { PlayerTable.lastSeen less before }.map { it[PlayerTable.uuid] }
            .filter { it.toJavaUuid() !in keep }
        if (delete) purgeIds(ids) else ids.size
    }

    private fun JdbcTransaction.purgeIds(ids: List<kotlin.uuid.Uuid>): Int {
        var gone = 0
        for (chunk in ids.chunked(500)) {
            TimelineTable.deleteWhere { TimelineTable.player inList chunk }
            PlaytimeTable.deleteWhere { PlaytimeTable.player inList chunk }
            gone += PlayerTable.deleteWhere { PlayerTable.uuid inList chunk }
        }
        return gone
    }

    /** The periods that have a window; [Period.ALL] is the player's total. */
    private val TIMED = Period.entries.filter { it != Period.ALL }

    /**
     * What the database has of [uuid], or null for a player it has not seen. [clock] and [now] fix what today, this week and the
     * rest are. The time of every period comes from one query over the player's slots since the earliest of them.
     */
    suspend fun stats(uuid: UUID, clock: PeriodClock, now: Long = System.currentTimeMillis()): Stats? = dbTransaction {
        val id = uuid.toKotlinUuid()
        val player = PlayerTable.selectAll().where { PlayerTable.uuid eq id }.singleOrNull() ?: return@dbTransaction null
        val total = PlaytimeTable.selectAll().where { PlaytimeTable.player eq id }.singleOrNull()
        val windows = TIMED.associateWith { clock.window(it, now) }
        val earliest = windows.values.minOf { it.from }
        val sums = windows.mapValues { entry ->
            Case().When((TimelineTable.at greaterEq entry.value.from) and (TimelineTable.at less entry.value.until), TimelineTable.active)
                .Else(longLiteral(0)).sum()
        }
        val row = TimelineTable.select(sums.values.toList()).where { (TimelineTable.player eq id) and (TimelineTable.at greaterEq earliest) }.single()
        val active = total?.get(PlaytimeTable.active) ?: 0
        Stats(
            player = uuid,
            name = player[PlayerTable.name],
            activeMillis = active,
            connectedMillis = total?.get(PlaytimeTable.connected) ?: 0,
            afkMillis = total?.get(PlaytimeTable.afk) ?: 0,
            periods = sums.mapValues { row[it.value] ?: 0 } + (Period.ALL to active),
            joins = total?.get(PlaytimeTable.joins) ?: 0,
            firstSeen = player[PlayerTable.firstSeen],
            lastSeen = player[PlayerTable.lastSeen],
        )
    }

    /**
     * The last [days] calendar days of [uuid] on [clock] (today is the first) that have anything, summed across servers, newest first. A
     * [Day]'s number is the day on the clock, as `PeriodClock.dayOf` gives it.
     */
    suspend fun days(uuid: UUID, days: Int, clock: PeriodClock, now: Long = System.currentTimeMillis()): List<Day> = dbTransaction {
        val from = clock.startOf(clock.dayOf(now) - days + 1)
        TimelineTable.selectAll()
            .where { (TimelineTable.player eq uuid.toKotlinUuid()) and (TimelineTable.at greaterEq from) }
            .groupBy { clock.dayOf(it[TimelineTable.at]) }
            .map { entry ->
                val rows = entry.value
                Day(entry.key, rows.sumOf { it[TimelineTable.active] }, rows.sumOf { it[TimelineTable.connected] }, rows.sumOf { it[TimelineTable.afk] })
            }
            .filter { it.activeMillis > 0 || it.afkMillis > 0 || it.connectedMillis > 0 }
            .sortedByDescending { it.day }
    }

    /**
     * The first [limit] places of [period] on [clock] as of [now] with something to show, most active time first; equal times share a
     * place. The time of a period is what the slots inside its window add up to.
     */
    suspend fun top(period: Period, limit: Int, clock: PeriodClock, now: Long = System.currentTimeMillis()): List<Ranked> = dbTransaction {
        val rows: List<Pair<kotlin.uuid.Uuid, Long>> = if (period == Period.ALL) {
            PlaytimeTable.selectAll()
                .where { PlaytimeTable.active greaterEq 1 }
                .orderBy(PlaytimeTable.active, SortOrder.DESC)
                .limit(limit)
                .map { it[PlaytimeTable.player] to it[PlaytimeTable.active] }
        } else {
            val window = clock.window(period, now)
            val sum = TimelineTable.active.sum()
            TimelineTable.select(TimelineTable.player, sum)
                .where { (TimelineTable.at greaterEq window.from) and (TimelineTable.at less window.until) }
                .groupBy(TimelineTable.player)
                .orderBy(sum, SortOrder.DESC)
                .limit(limit)
                .mapNotNull { row -> row[sum]?.takeIf { it > 0 }?.let { row[TimelineTable.player] to it } }
        }
        val names = names(rows.map { it.first.toJavaUuid() })
        rank(rows.map { Triple(it.first.toJavaUuid(), names[it.first.toJavaUuid()] ?: "?", it.second) })
    }

    private fun JdbcTransaction.names(uuids: Collection<UUID>): Map<UUID, String> {
        if (uuids.isEmpty()) return emptyMap()
        return PlayerTable.selectAll().where { PlayerTable.uuid inList uuids.map { it.toKotlinUuid() } }
            .associate { it[PlayerTable.uuid].toJavaUuid() to it[PlayerTable.name] }
    }

    /** A player by name in any case. The one seen last, if a name has changed hands. */
    suspend fun byName(name: String): Profile? = dbTransaction {
        PlayerTable.selectAll()
            .where { PlayerTable.nameLower eq name.lowercase() }
            .orderBy(PlayerTable.lastSeen, SortOrder.DESC)
            .limit(1)
            .firstOrNull()?.let { mc.xalitoria.playtime.paper.data.model.Profile(it[PlayerTable.uuid].toJavaUuid(), it[PlayerTable.name]) }
    }

    /** The places of [times], already in order, with equal times on one place (1, 2, 2, 4). */
    fun rank(times: List<Triple<UUID, String, Long>>): List<Ranked> {
        var position = 0
        var previous = -1L
        return times.mapIndexed { index, entry ->
            if (entry.third != previous) position = index + 1
            previous = entry.third
            Ranked(position, entry.first, entry.second, entry.third)
        }
    }

    /** A day of elapsed time, for "not seen for 30 days"; the days of the leaderboards are the clock's. */
    const val MILLIS_PER_DAY = 86_400_000L
}
