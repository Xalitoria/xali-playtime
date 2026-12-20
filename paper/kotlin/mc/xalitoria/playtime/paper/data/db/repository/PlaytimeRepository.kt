package mc.xalitoria.playtime.paper.data.db.repository

import com.xalitoria.playtime.storage.ExemptTable
import com.xalitoria.playtime.storage.PlayerTable
import com.xalitoria.playtime.storage.PlaytimeStorage
import com.xalitoria.playtime.storage.PlaytimeTable
import com.xalitoria.playtime.storage.TimelineTable
import com.xalitoria.util.time.Period
import com.xalitoria.util.time.PeriodClock
import mc.xalitoria.playtime.paper.data.db.DatabaseManager.dbTransaction
import mc.xalitoria.playtime.paper.data.model.Day
import mc.xalitoria.playtime.paper.data.model.Profile
import mc.xalitoria.playtime.paper.data.model.Ranked
import mc.xalitoria.playtime.paper.data.model.ScopedStats
import mc.xalitoria.playtime.paper.data.model.ServerBreakdown
import mc.xalitoria.playtime.paper.data.model.Stats
import org.jetbrains.exposed.v1.core.Case
import org.jetbrains.exposed.v1.core.NotInSubQueryOp
import org.jetbrains.exposed.v1.core.Op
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
import org.jetbrains.exposed.v1.core.vendors.ForUpdateOption
import org.jetbrains.exposed.v1.core.vendors.SQLiteDialect
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.util.UUID
import kotlin.uuid.Uuid
import kotlin.uuid.toJavaUuid
import kotlin.uuid.toKotlinUuid

/**
 * Everything the plugin keeps. Time is only ever added to (`UPDATE ... SET active = active + ?`), never set, so servers that
 * share the database lose nothing of what the others wrote.
 */
object PlaytimeRepository {
    /** Active, connected and AFK milliseconds for one scope (whole network or one server). */
    data class Totals(val active: Long, val connected: Long, val afk: Long = 0)

    /** What [joined], [add] and [importHistory] return: both whole-network totals and this server's local totals. */
    data class ScopedTotals(val network: Totals, val server: Totals)

    /** Makes the row of the player [uuid] or brings their name and time up to date, counts a join, and returns network and local totals. */
    suspend fun joined(
        uuid: UUID,
        name: String,
        now: Long = System.currentTimeMillis(),
        server: String = PlaytimeStorage.server,
        includeServer: Boolean = true,
    ): ScopedTotals = dbTransaction {
        val id = uuid.toKotlinUuid()
        val updated = PlayerTable.update({ PlayerTable.uuid eq id }) {
            it[PlayerTable.name] = name
            it[nameLower] = name.lowercase()
            it[lastSeen] = now
        }
        if (updated == 0 && PlayerTable.insertIgnore {
                it[PlayerTable.uuid] = id
                it[PlayerTable.name] = name
                it[nameLower] = name.lowercase()
                it[firstSeen] = now
                it[lastSeen] = now
            }.insertedCount == 0
        ) {
            // Another server inserted it between the two statements.
            PlayerTable.update({ PlayerTable.uuid eq id }) {
                it[PlayerTable.name] = name
                it[nameLower] = name.lowercase()
                it[lastSeen] = now
            }
        }
        val joinsUpdated = PlaytimeTable.update({ PlaytimeTable.player eq id }) { it[joins] = joins + 1 }
        if (joinsUpdated == 0 && PlaytimeTable.insertIgnore {
                it[player] = id
                it[joins] = 1
            }.insertedCount == 0
        ) {
            PlaytimeTable.update({ PlaytimeTable.player eq id }) { it[joins] = joins + 1 }
        }
        val net = totals(id)
        ScopedTotals(net, if (includeServer) serverTotals(id, server) else net)
    }

    private fun JdbcTransaction.totals(id: Uuid): Totals {
        val row = PlaytimeTable.select(PlaytimeTable.active, PlaytimeTable.connected, PlaytimeTable.afk)
            .where { PlaytimeTable.player eq id }.single()
        return Totals(row[PlaytimeTable.active], row[PlaytimeTable.connected], row[PlaytimeTable.afk])
    }

    private fun JdbcTransaction.addPlaytimeAndTimeline(
        id: Uuid,
        active: Long,
        connected: Long,
        afk: Long,
        slot: Long,
        server: String,
    ) {
        val totalsUpdated = PlaytimeTable.update({ PlaytimeTable.player eq id }) {
            it[PlaytimeTable.active] = PlaytimeTable.active + active
            it[PlaytimeTable.afk] = PlaytimeTable.afk + afk
            it[PlaytimeTable.connected] = PlaytimeTable.connected + connected
        }
        if (totalsUpdated == 0 && PlaytimeTable.insertIgnore {
                it[player] = id
                it[PlaytimeTable.active] = active
                it[PlaytimeTable.afk] = afk
                it[PlaytimeTable.connected] = connected
            }.insertedCount == 0
        ) {
            PlaytimeTable.update({ PlaytimeTable.player eq id }) {
                it[PlaytimeTable.active] = PlaytimeTable.active + active
                it[PlaytimeTable.afk] = PlaytimeTable.afk + afk
                it[PlaytimeTable.connected] = PlaytimeTable.connected + connected
            }
        }
        val row = (TimelineTable.player eq id) and (TimelineTable.at eq slot) and (TimelineTable.server eq server)
        val updated = TimelineTable.update({ row }) {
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
            TimelineTable.update({ row }) {
                it[TimelineTable.active] = TimelineTable.active + active
                it[TimelineTable.afk] = TimelineTable.afk + afk
                it[TimelineTable.connected] = TimelineTable.connected + connected
            }
        }
    }

    private fun JdbcTransaction.serverTotals(id: Uuid, server: String): Totals {
        val active = TimelineTable.active.sum()
        val connected = TimelineTable.connected.sum()
        val afk = TimelineTable.afk.sum()
        val row = TimelineTable.select(active, connected, afk)
            .where { (TimelineTable.player eq id) and (TimelineTable.server eq server) }
            .singleOrNull() ?: return Totals(0, 0, 0)
        return Totals(row[active] ?: 0, row[connected] ?: 0, row[afk] ?: 0)
    }

    /** Active, connected and AFK milliseconds [uuid] has recorded on [server]. */
    suspend fun serverTotals(uuid: UUID, server: String = PlaytimeStorage.server): Totals = dbTransaction {
        serverTotals(uuid.toKotlinUuid(), server)
    }

    /**
     * Adds [active], [afk] and [connected] milliseconds to the player's total and to their slot of time ([at], milliseconds since the
     * epoch; see [PlaytimeStorage.slotOf]) on this server ([server], the `server-name`) and returns network and local totals afterwards. One transaction.
     */
    suspend fun add(
        uuid: UUID,
        active: Long,
        connected: Long,
        at: Long,
        server: String = PlaytimeStorage.server,
        afk: Long = 0,
        includeServer: Boolean = true,
    ): ScopedTotals = dbTransaction {
        val id = uuid.toKotlinUuid()
        addPlaytimeAndTimeline(id, active, connected, afk, PlaytimeStorage.slotOf(at), server)
        val net = totals(id)
        ScopedTotals(net, if (includeServer) serverTotals(id, server) else net)
    }

    /** One player's pending playtime delta for [addBatch]. */
    data class BatchDelta(val player: UUID, val active: Long, val afk: Long, val connected: Long)

    /**
     * Persists a batch of player playtime deltas in a single database transaction and returns each player's updated
     * whole-network totals via one batched `SELECT ... WHERE player IN (...)`.
     */
    suspend fun addBatch(
        entries: List<BatchDelta>,
        at: Long,
        server: String = PlaytimeStorage.server,
    ): Map<UUID, Totals> {
        if (entries.isEmpty()) return emptyMap()
        return dbTransaction {
            val slot = PlaytimeStorage.slotOf(at)
            val ids = ArrayList<Uuid>(entries.size)
            for (e in entries) {
                val id = e.player.toKotlinUuid()
                ids.add(id)
                addPlaytimeAndTimeline(id, e.active, e.connected, e.afk, slot, server)
            }
            val out = HashMap<UUID, Totals>(entries.size * 2)
            for (chunk in ids.chunked(500)) PlaytimeTable
                .select(PlaytimeTable.player, PlaytimeTable.active, PlaytimeTable.connected, PlaytimeTable.afk)
                .where { PlaytimeTable.player inList chunk }
                .forEach { row ->
                    out[row[PlaytimeTable.player].toJavaUuid()] = Totals(
                        row[PlaytimeTable.active],
                        row[PlaytimeTable.connected],
                        row[PlaytimeTable.afk],
                    )
                }
            out
        }
    }

    /**
     * Brings in the time a player had on this server before the plugin: [active] milliseconds, put at [at] on [server] as both
     * active and connected time. Only when the player has no time of this server yet, in one transaction, and the player must
     * have been through [joined]. Returns the totals afterwards, or null when there was nothing to bring in.
     */
    suspend fun importHistory(uuid: UUID, active: Long, at: Long, server: String = PlaytimeStorage.server): ScopedTotals? = dbTransaction {
        if (active <= 0) return@dbTransaction null
        val id = uuid.toKotlinUuid()
        // Serialize concurrent joins on MariaDB/MySQL so two transactions cannot both observe no server rows.
        if (db.dialect !is SQLiteDialect) {
            PlaytimeTable.select(PlaytimeTable.player).where { PlaytimeTable.player eq id }.forUpdate().forEach {}
        }
        if (!TimelineTable.selectAll().where { (TimelineTable.player eq id) and (TimelineTable.server eq server) }.limit(1).empty()) {
            return@dbTransaction null
        }
        add(uuid, active, active, at, server)
    }

    /** The active milliseconds [uuid] has on [server]. */
    suspend fun serverActive(uuid: UUID, server: String = PlaytimeStorage.server): Long = dbTransaction { serverActive(uuid.toKotlinUuid(), server) }

    private fun JdbcTransaction.serverActive(id: Uuid, server: String): Long {
        val sum = TimelineTable.active.sum()
        return TimelineTable.select(sum).where { (TimelineTable.player eq id) and (TimelineTable.server eq server) }.singleOrNull()?.get(sum) ?: 0
    }

    /** What [adjust] did: the milliseconds that were added (positive) or taken away (negative), and the network + server totals afterwards. */
    data class Adjusted(val applied: Long, val totals: Totals, val serverTotals: Totals = totals)

    /**
     * Adds [delta] milliseconds to the player's time on [server] (at [at]), or takes it away: newest slot first, and no more than
     * the server has of it. The player must have been through [joined]. One transaction.
     */
    suspend fun adjust(uuid: UUID, delta: Long, at: Long, server: String = PlaytimeStorage.server): Adjusted = dbTransaction { adjust(uuid.toKotlinUuid(), delta, at, server) }

    /** Sets the player's time on [server] to [target] milliseconds (clamped to `[0, MAX_PLAYTIME_MILLIS]`), by [adjust]ing it by the difference. */
    suspend fun setServerActive(uuid: UUID, target: Long, at: Long, server: String = PlaytimeStorage.server): Adjusted = dbTransaction {
        val id = uuid.toKotlinUuid()
        val bounded = target.coerceIn(0L, MAX_PLAYTIME_MILLIS)
        adjust(id, bounded - serverActive(id, server), at, server)
    }

    private suspend fun JdbcTransaction.adjust(id: Uuid, delta: Long, at: Long, server: String): Adjusted {
        if (delta >= 0) {
            val boundedDelta = delta.coerceAtMost(MAX_PLAYTIME_MILLIS)
            val current = serverActive(id, server)
            val allowed = (MAX_PLAYTIME_MILLIS - current).coerceAtLeast(0L).coerceAtMost(boundedDelta)
            if (allowed == 0L && current >= MAX_PLAYTIME_MILLIS) {
                val net = if (PlaytimeTable.select(PlaytimeTable.player).where { PlaytimeTable.player eq id }.limit(1).any()) {
                    totals(id)
                } else {
                    Totals(0, 0, 0)
                }
                return Adjusted(0L, net, serverTotals(id, server))
            }
            val added = add(id.toJavaUuid(), allowed, allowed, at, server)
            return Adjusted(allowed, added.network, added.server)
        }
        val targetRemove = if (delta == Long.MIN_VALUE) Long.MAX_VALUE else -delta
        var left = targetRemove
        val isSqlite = db.dialect.name.contains("sqlite", ignoreCase = true)
        val rowsQuery = TimelineTable.selectAll()
            .where { (TimelineTable.player eq id) and (TimelineTable.server eq server) and (TimelineTable.active greaterEq 1) }
            .orderBy(TimelineTable.at, SortOrder.DESC)
        val rows = (if (isSqlite) rowsQuery else rowsQuery.forUpdate())
            .map { Triple(it[TimelineTable.at], it[TimelineTable.active], it[TimelineTable.connected]) }
        var connectedTaken = 0L
        for ([rowAt, rowActive, rowConnected] in rows) {
            if (left == 0L) break
            val take = minOf(left, rowActive)
            val takeConnected = minOf(take, rowConnected)
            val updated = TimelineTable.update({
                (TimelineTable.player eq id) and
                    (TimelineTable.at eq rowAt) and
                    (TimelineTable.server eq server) and
                    (TimelineTable.active greaterEq take) and
                    (TimelineTable.connected greaterEq takeConnected)
            }) {
                it[TimelineTable.active] = TimelineTable.active - take
                it[TimelineTable.connected] = TimelineTable.connected - takeConnected
            }
            if (updated > 0) {
                left -= take
                connectedTaken += takeConnected
            }
        }
        val removed = targetRemove - left
        // InnoDB: look first, since `INSERT IGNORE` of a row that exists locks it.
        if (PlaytimeTable.select(PlaytimeTable.player).where { PlaytimeTable.player eq id }.limit(1).empty()) {
            PlaytimeTable.insertIgnore { it[player] = id }
        }
        if (removed > 0L || connectedTaken > 0L) {
            val rowQuery = PlaytimeTable.selectAll().where { PlaytimeTable.player eq id }
            val row = (if (isSqlite) rowQuery else rowQuery.forUpdate()).single()
            val goneActive = minOf(row[PlaytimeTable.active], removed).coerceAtLeast(0L)
            val goneConnected = minOf(row[PlaytimeTable.connected], connectedTaken).coerceAtLeast(0L)
            if (goneActive > 0L || goneConnected > 0L) {
                PlaytimeTable.update({
                    (PlaytimeTable.player eq id) and
                        (PlaytimeTable.active greaterEq goneActive) and
                        (PlaytimeTable.connected greaterEq goneConnected)
                }) {
                    it[PlaytimeTable.active] = PlaytimeTable.active - goneActive
                    it[PlaytimeTable.connected] = PlaytimeTable.connected - goneConnected
                }
            }
        }
        return Adjusted(-removed, totals(id), serverTotals(id, server))
    }

    /** Deletes everything about the player, on every server. Returns whether they were there. */
    suspend fun purge(uuid: UUID): Boolean = dbTransaction { purgeIds([uuid.toKotlinUuid()]) > 0 }

    /** How many players were last seen before [before] (milliseconds since the epoch), and with [delete] they are deleted. */
    suspend fun purgeInactive(before: Long, delete: Boolean, keep: Set<UUID>): Int = dbTransaction {
        val ids = PlayerTable.selectAll().where { PlayerTable.lastSeen less before }.map { it[PlayerTable.uuid] }
            .filter { it.toJavaUuid() !in keep }
        if (delete) purgeIds(ids) else ids.size
    }

    private fun JdbcTransaction.purgeIds(ids: List<Uuid>): Int {
        var gone = 0
        for (chunk in ids.chunked(500)) {
            TimelineTable.deleteWhere { TimelineTable.player inList chunk }
            ExemptTable.deleteWhere { ExemptTable.player inList chunk }
            PlaytimeTable.deleteWhere { PlaytimeTable.player inList chunk }
            gone += PlayerTable.deleteWhere { PlayerTable.uuid inList chunk }
        }
        return gone
    }

    /** The periods that have a window; [Period.ALL] is the player's total. */
    private val TIMED = Period.entries.filter { it != Period.ALL }

    /**
     * What the database has of [uuid] (across the whole network when [server] is null, or strictly on [server]), or null for a
     * player it has not seen. [clock] and [now] fix what today, this week and the rest are. Every period's active and AFK time
     * comes from one query over the player's slots since the earliest of them.
     */
    suspend fun stats(uuid: UUID, clock: PeriodClock, now: Long = System.currentTimeMillis(), server: String? = null): Stats? = dbTransaction {
        val id = uuid.toKotlinUuid()
        val player = PlayerTable.selectAll().where { PlayerTable.uuid eq id }.singleOrNull() ?: return@dbTransaction null
        val total = PlaytimeTable.selectAll().where { PlaytimeTable.player eq id }.singleOrNull()
        val windows = TIMED.associateWith { clock.window(it, now) }
        val earliest = windows.values.minOf { it.from }
        val activeSums = windows.mapValues { entry ->
            Case().When((TimelineTable.at greaterEq entry.value.from) and (TimelineTable.at less entry.value.until), TimelineTable.active)
                .Else(longLiteral(0)).sum()
        }
        val afkSums = windows.mapValues { entry ->
            Case().When((TimelineTable.at greaterEq entry.value.from) and (TimelineTable.at less entry.value.until), TimelineTable.afk)
                .Else(longLiteral(0)).sum()
        }
        var periodWhere: Op<Boolean> = (TimelineTable.player eq id) and (TimelineTable.at greaterEq earliest)
        if (server != null) periodWhere = periodWhere and (TimelineTable.server eq server)
        val row = TimelineTable.select(activeSums.values.toList() + afkSums.values.toList()).where { periodWhere }.single()
        val scoped = if (server == null) {
            Totals(
                total?.get(PlaytimeTable.active) ?: 0,
                total?.get(PlaytimeTable.connected) ?: 0,
                total?.get(PlaytimeTable.afk) ?: 0,
            )
        } else {
            serverTotals(id, server)
        }
        Stats(
            player = uuid,
            name = player[PlayerTable.name],
            activeMillis = scoped.active,
            connectedMillis = scoped.connected,
            afkMillis = scoped.afk,
            periods = activeSums.mapValues { row[it.value] ?: 0 } + (Period.ALL to scoped.active),
            joins = total?.get(PlaytimeTable.joins) ?: 0,
            firstSeen = player[PlayerTable.firstSeen],
            lastSeen = player[PlayerTable.lastSeen],
            afkPeriods = afkSums.mapValues { row[it.value] ?: 0 } + (Period.ALL to scoped.afk),
        )
    }

    /**
     * Reads both the whole-network stats and [localServer]'s stats (plus the per-server breakdown across the network) in one
     * transaction, or null if the player has never been seen. When [splitLocal] is false (standalone), the local stats reuse the
     * network query without extra SQL expressions.
     */
    suspend fun scopedStats(
        uuid: UUID,
        clock: PeriodClock,
        localServer: String = PlaytimeStorage.server,
        splitLocal: Boolean = true,
        now: Long = System.currentTimeMillis(),
    ): ScopedStats? = dbTransaction {
        val id = uuid.toKotlinUuid()
        val player = PlayerTable.selectAll().where { PlayerTable.uuid eq id }.singleOrNull() ?: return@dbTransaction null
        val total = PlaytimeTable.selectAll().where { PlaytimeTable.player eq id }.singleOrNull()
        val joins = total?.get(PlaytimeTable.joins) ?: 0
        val firstSeen = player[PlayerTable.firstSeen]
        val lastSeen = player[PlayerTable.lastSeen]
        val name = player[PlayerTable.name]

        val serverActiveCol = TimelineTable.active.sum()
        val serverConnectedCol = TimelineTable.connected.sum()
        val serverAfkCol = TimelineTable.afk.sum()
        val servers = TimelineTable.select(TimelineTable.server, serverActiveCol, serverConnectedCol, serverAfkCol)
            .where { TimelineTable.player eq id }
            .groupBy(TimelineTable.server)
            .map {
                ServerBreakdown(
                    server = it[TimelineTable.server],
                    activeMillis = it[serverActiveCol] ?: 0,
                    connectedMillis = it[serverConnectedCol] ?: 0,
                    afkMillis = it[serverAfkCol] ?: 0,
                )
            }
            .sortedWith(compareByDescending<ServerBreakdown> { it.activeMillis }.thenBy { it.server })

        val windows = TIMED.associateWith { clock.window(it, now) }
        val earliest = windows.values.minOf { it.from }
        val netActiveSums = windows.mapValues { entry ->
            Case().When((TimelineTable.at greaterEq entry.value.from) and (TimelineTable.at less entry.value.until), TimelineTable.active)
                .Else(longLiteral(0)).sum()
        }
        val netAfkSums = windows.mapValues { entry ->
            Case().When((TimelineTable.at greaterEq entry.value.from) and (TimelineTable.at less entry.value.until), TimelineTable.afk)
                .Else(longLiteral(0)).sum()
        }
        val localActiveSums = if (splitLocal) windows.mapValues { entry ->
            Case().When(
                (TimelineTable.server eq localServer) and (TimelineTable.at greaterEq entry.value.from) and (TimelineTable.at less entry.value.until),
                TimelineTable.active,
            ).Else(longLiteral(0)).sum()
        } else emptyMap()
        val localAfkSums = if (splitLocal) windows.mapValues { entry ->
            Case().When(
                (TimelineTable.server eq localServer) and (TimelineTable.at greaterEq entry.value.from) and (TimelineTable.at less entry.value.until),
                TimelineTable.afk,
            ).Else(longLiteral(0)).sum()
        } else emptyMap()

        val columns = netActiveSums.values.toList() + netAfkSums.values.toList() + localActiveSums.values.toList() + localAfkSums.values.toList()
        val row = TimelineTable.select(columns).where { (TimelineTable.player eq id) and (TimelineTable.at greaterEq earliest) }.single()

        val netActive = total?.get(PlaytimeTable.active) ?: 0
        val netConnected = total?.get(PlaytimeTable.connected) ?: 0
        val netAfk = total?.get(PlaytimeTable.afk) ?: 0
        val network = Stats(
            player = uuid,
            name = name,
            activeMillis = netActive,
            connectedMillis = netConnected,
            afkMillis = netAfk,
            periods = netActiveSums.mapValues { row[it.value] ?: 0 } + (Period.ALL to netActive),
            joins = joins,
            firstSeen = firstSeen,
            lastSeen = lastSeen,
            afkPeriods = netAfkSums.mapValues { row[it.value] ?: 0 } + (Period.ALL to netAfk),
        )
        val local = if (!splitLocal) network else {
            val here = servers.firstOrNull { it.server == localServer }
            val hereActive = here?.activeMillis ?: 0
            val hereConnected = here?.connectedMillis ?: 0
            val hereAfk = here?.afkMillis ?: 0
            Stats(
                player = uuid,
                name = name,
                activeMillis = hereActive,
                connectedMillis = hereConnected,
                afkMillis = hereAfk,
                periods = localActiveSums.mapValues { row[it.value] ?: 0 } + (Period.ALL to hereActive),
                joins = joins,
                firstSeen = firstSeen,
                lastSeen = lastSeen,
                afkPeriods = localAfkSums.mapValues { row[it.value] ?: 0 } + (Period.ALL to hereAfk),
            )
        }
        ScopedStats(network = network, server = local, servers = servers)
    }

    /**
     * The last [days] calendar days of [uuid] on [clock] (today is the first) that have anything, summed across servers
     * (or only on [server]), newest first. A [Day]'s number is the day on the clock, as `PeriodClock.dayOf` gives it.
     */
    suspend fun days(uuid: UUID, days: Int, clock: PeriodClock, now: Long = System.currentTimeMillis(), server: String? = null): List<Day> = dbTransaction {
        val from = clock.startOf(clock.dayOf(now) - days + 1)
        var where: Op<Boolean> = (TimelineTable.player eq uuid.toKotlinUuid()) and (TimelineTable.at greaterEq from)
        if (server != null) where = where and (TimelineTable.server eq server)
        TimelineTable.selectAll()
            .where { where }
            .groupBy { clock.dayOf(it[TimelineTable.at]) }
            .map { (key, value) ->
                Day(key, value.sumOf { it[TimelineTable.active] }, value.sumOf { it[TimelineTable.connected] }, value.sumOf { it[TimelineTable.afk] })
            }
            .filter { it.activeMillis > 0 || it.afkMillis > 0 || it.connectedMillis > 0 }
            .sortedByDescending { it.day }
    }

    /** Aggregate database summary for webhooks and telemetry. */
    data class Summary(val players: Long, val totalActiveMillis: Long, val totalAfkMillis: Long, val servers: Int)

    /** Reads high-level aggregate totals across the database in one transaction. */
    suspend fun summary(): Summary = dbTransaction {
        val players = PlayerTable.selectAll().count()
        val activeSum = PlaytimeTable.active.sum()
        val afkSum = PlaytimeTable.afk.sum()
        val totals = PlaytimeTable.select(activeSum, afkSum).singleOrNull()
        val servers = TimelineTable.select(TimelineTable.server).withDistinct().count().toInt()
        Summary(
            players = players,
            totalActiveMillis = totals?.get(activeSum) ?: 0L,
            totalAfkMillis = totals?.get(afkSum) ?: 0L,
            servers = servers,
        )
    }

    /**
     * The first [limit] places of [period] on [clock] as of [now] with something to show, across the network (when [server] is
     * null) or only on [server], most active time first; equal times share a place.
     */
    suspend fun top(period: Period, limit: Int, clock: PeriodClock, now: Long = System.currentTimeMillis(), server: String? = null): List<Ranked> = dbTransaction {
        val rows = topRows(period, limit, clock, now, server)
        val names = names(rows.map { it.first.toJavaUuid() })
        rank(rows.map { Triple(it.first.toJavaUuid(), names[it.first.toJavaUuid()] ?: "?", it.second) })
    }

    /**
     * Loads the top [limit] places for every [Period] in one transaction with a single batched name lookup, avoiding
     * N separate transactions per board refresh.
     */
    suspend fun allTops(limit: Int, clock: PeriodClock, now: Long = System.currentTimeMillis(), server: String? = null): Map<Period, List<Ranked>> = dbTransaction {
        val raw = Period.entries.associateWith { period -> topRows(period, limit, clock, now, server) }
        val uuids = raw.values.asSequence().flatten().mapTo(HashSet()) { it.first.toJavaUuid() }
        val names = names(uuids)
        raw.mapValues { entry ->
            rank(entry.value.map { Triple(it.first.toJavaUuid(), names[it.first.toJavaUuid()] ?: "?", it.second) })
        }
    }

    private fun JdbcTransaction.topRows(
        period: Period, limit: Int, clock: PeriodClock, now: Long, server: String?,
    ): List<Pair<Uuid, Long>> {
        val exemptQuery = if (server != null) {
            ExemptTable.select(ExemptTable.player).where { ExemptTable.server eq server }
        } else {
            ExemptTable.select(ExemptTable.player)
        }
        return if (period == Period.ALL && server == null) {
            PlaytimeTable.select(PlaytimeTable.player, PlaytimeTable.active)
                .where { (PlaytimeTable.active greaterEq 1) and NotInSubQueryOp(PlaytimeTable.player, exemptQuery) }
                .orderBy(PlaytimeTable.active, SortOrder.DESC)
                .limit(limit)
                .map { it[PlaytimeTable.player] to it[PlaytimeTable.active] }
        } else {
            val sum = TimelineTable.active.sum()
            TimelineTable.select(TimelineTable.player, sum)
                .where {
                    val base = (TimelineTable.active greaterEq 1) and NotInSubQueryOp(TimelineTable.player, exemptQuery)
                    when {
                        period == Period.ALL -> base and (TimelineTable.server eq server!!)
                        server != null -> {
                            val window = clock.window(period, now)
                            base and (TimelineTable.server eq server) and (TimelineTable.at greaterEq window.from) and (TimelineTable.at less window.until)
                        }
                        else -> {
                            val window = clock.window(period, now)
                            base and (TimelineTable.at greaterEq window.from) and (TimelineTable.at less window.until)
                        }
                    }
                }
                .groupBy(TimelineTable.player)
                .orderBy(sum, SortOrder.DESC)
                .limit(limit)
                .mapNotNull { row -> row[sum]?.takeIf { it > 0 }?.let { row[TimelineTable.player] to it } }
        }
    }

    private fun JdbcTransaction.names(uuids: Collection<UUID>): Map<UUID, String> {
        if (uuids.isEmpty()) return emptyMap()
        return PlayerTable.selectAll().where { PlayerTable.uuid inList uuids.map { it.toKotlinUuid() } }
            .associate { it[PlayerTable.uuid].toJavaUuid() to it[PlayerTable.name] }
    }

    /** The players left off the leaderboards: those found exempt on any server, or only on [server]. */
    suspend fun exempt(server: String? = null): Set<UUID> = dbTransaction {
        val query = ExemptTable.select(ExemptTable.player)
        if (server != null) query.where { ExemptTable.server eq server }
        query.mapTo(HashSet()) { it[ExemptTable.player].toJavaUuid() }
    }

    /** Records whether [uuid], who must have a row, is exempt on [server]. Returns whether that changed anything. */
    suspend fun setExempt(uuid: UUID, exempt: Boolean, server: String = PlaytimeStorage.server): Boolean = dbTransaction {
        val id = uuid.toKotlinUuid()
        val row = (ExemptTable.player eq id) and (ExemptTable.server eq server)
        // Look first: most players are not exempt, and InnoDB locks around a row that a DELETE does not find.
        val held = !ExemptTable.select(ExemptTable.player).where { row }.limit(1).empty()
        when {
            held == exempt -> false
            exempt -> ExemptTable.insertIgnore {
                it[player] = id
                it[ExemptTable.server] = server
            }.insertedCount > 0
            else -> ExemptTable.deleteWhere { (ExemptTable.player eq id) and (ExemptTable.server eq server) } > 0
        }
    }

    /** A player by name in any case. The one seen last, if a name has changed hands. */
    suspend fun byName(name: String): Profile? = dbTransaction {
        PlayerTable.selectAll()
            .where { PlayerTable.nameLower eq name.lowercase() }
            .orderBy(PlayerTable.lastSeen, SortOrder.DESC)
            .limit(1)
            .firstOrNull()?.let { Profile(it[PlayerTable.uuid].toJavaUuid(), it[PlayerTable.name]) }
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

    /** A player record for JSON export, including per-server breakdowns. */
    data class ExportedPlayer(
        val uuid: UUID,
        val name: String,
        val firstSeen: Long,
        val lastSeen: Long,
        val joins: Int,
        val activeMillis: Long,
        val afkMillis: Long,
        val connectedMillis: Long,
        val servers: List<ServerBreakdown>,
    )

    /** Reads every player and their per-server breakdowns in one transaction for `/playtime admin export`. */
    suspend fun exportAll(): List<ExportedPlayer> = dbTransaction {
        val players = PlayerTable.selectAll().map { row ->
            ExportPlayerRow(
                uuid = row[PlayerTable.uuid],
                name = row[PlayerTable.name],
                firstSeen = row[PlayerTable.firstSeen],
                lastSeen = row[PlayerTable.lastSeen],
            )
        }
        val totals = PlaytimeTable.selectAll().associate { row ->
            row[PlaytimeTable.player] to PlaytimeTotalRow(
                active = row[PlaytimeTable.active],
                afk = row[PlaytimeTable.afk],
                connected = row[PlaytimeTable.connected],
                joins = row[PlaytimeTable.joins],
            )
        }
        val activeCol = TimelineTable.active.sum()
        val afkCol = TimelineTable.afk.sum()
        val connectedCol = TimelineTable.connected.sum()
        val byPlayerServer = HashMap<Uuid, MutableList<ServerBreakdown>>()
        TimelineTable.select(TimelineTable.player, TimelineTable.server, activeCol, afkCol, connectedCol)
            .groupBy(TimelineTable.player, TimelineTable.server)
            .forEach { row ->
                byPlayerServer.computeIfAbsent(row[TimelineTable.player]) { ArrayList() }.add(ServerBreakdown(
                    server = row[TimelineTable.server],
                    activeMillis = row[activeCol] ?: 0L,
                    connectedMillis = row[connectedCol] ?: 0L,
                    afkMillis = row[afkCol] ?: 0L,
                ))
            }
        players.map { p ->
            val t = totals[p.uuid]
            val servers = byPlayerServer[p.uuid]
                ?.sortedWith(compareByDescending<ServerBreakdown> { it.activeMillis }.thenBy { it.server })
                .orEmpty()
            ExportedPlayer(
                uuid = p.uuid.toJavaUuid(),
                name = p.name,
                firstSeen = p.firstSeen,
                lastSeen = p.lastSeen,
                joins = t?.joins ?: 0,
                activeMillis = t?.active ?: 0L,
                afkMillis = t?.afk ?: 0L,
                connectedMillis = t?.connected ?: 0L,
                servers = servers,
            )
        }.sortedWith(compareByDescending<ExportedPlayer> { it.activeMillis }.thenBy { it.name.lowercase() })
    }

    private data class ExportPlayerRow(val uuid: Uuid, val name: String, val firstSeen: Long, val lastSeen: Long)
    private data class PlaytimeTotalRow(val active: Long, val afk: Long, val connected: Long, val joins: Int)

    /** One offline EssentialsX / Minecraft candidate ready for bulk import. */
    data class OfflineImportCandidate(
        val uuid: UUID,
        val name: String,
        val activeMillis: Long,
        val firstPlayed: Long,
        val lastSeen: Long,
    )

    /** Outcome of dry-running or applying [importOfflineBatch]. */
    data class OfflineImportResult(
        val imported: Int,
        val skipped: Int,
        val totalMillis: Long,
    )

    /**
     * Checks or imports [candidates] for [server]: skips players who have `activeMillis <= 0` or already have any
     * [TimelineTable] row on [server]. Existing [PlayerTable] rows (e.g. from another server on the network) keep
     * their joins and timestamps untouched; new players are inserted without inflating `joins`.
     */
    suspend fun importOfflineBatch(
        candidates: List<OfflineImportCandidate>,
        apply: Boolean,
        server: String = PlaytimeStorage.server,
        exclude: Set<UUID> = emptySet(),
    ): OfflineImportResult = dbTransaction {
        val positive = candidates.filter { it.activeMillis > 0L && it.uuid !in exclude }
        var skipped = candidates.size - positive.size
        if (positive.isEmpty()) return@dbTransaction OfflineImportResult(0, skipped, 0L)

        if (apply && db.dialect !is SQLiteDialect) {
            val candidateIds = positive.map { it.uuid.toKotlinUuid() }
            for (chunk in candidateIds.chunked(500)) {
                PlaytimeTable.select(PlaytimeTable.player)
                    .where { PlaytimeTable.player inList chunk }
                    .forUpdate(ForUpdateOption.ForUpdate)
                    .forEach {}
            }
        }

        val existingOnServer = TimelineTable.select(TimelineTable.player)
            .where { TimelineTable.server eq server }
            .withDistinct()
            .mapTo(HashSet()) { it[TimelineTable.player] }

        val eligible = ArrayList<OfflineImportCandidate>()
        for (c in positive) if (c.uuid.toKotlinUuid() in existingOnServer) skipped++ else eligible.add(c)
        val totalMillis = eligible.sumOf { it.activeMillis }
        if (!apply || eligible.isEmpty()) return@dbTransaction OfflineImportResult(eligible.size, skipped, totalMillis)

        val now = System.currentTimeMillis()
        for (c in eligible) {
            val id = c.uuid.toKotlinUuid()
            val first = c.firstPlayed.coerceAtLeast(0L)
            val seen = maxOf(first, c.lastSeen.coerceAtLeast(0L)).let { if (it > 0L) it else now }
            PlayerTable.insertIgnore {
                it[PlayerTable.uuid] = id
                it[PlayerTable.name] = c.name.take(24)
                it[nameLower] = c.name.take(24).lowercase()
                it[firstSeen] = if (first > 0L) first else seen
                it[lastSeen] = seen
            }
            addPlaytimeAndTimeline(id, c.activeMillis, c.activeMillis, 0L, PlaytimeStorage.slotOf(first), server)
        }
        OfflineImportResult(eligible.size, skipped, totalMillis)
    }

    /** A day of elapsed time, for "not seen for 30 days"; the days of the leaderboards are the clock's. */
    const val MILLIS_PER_DAY = 86_400_000L

    /** Maximum playtime accepted for admin adjustments or webhooks (1,000 years in milliseconds). */
    const val MAX_PLAYTIME_MILLIS = 365_000L * MILLIS_PER_DAY
}
