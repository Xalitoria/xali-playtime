package com.xalitoria.playtime.storage

import org.jetbrains.exposed.v1.core.Case
import org.jetbrains.exposed.v1.core.NotInSubQueryOp
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.countDistinct
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.longLiteral
import org.jetbrains.exposed.v1.core.sum
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.util.UUID
import kotlin.uuid.Uuid
import kotlin.uuid.toJavaUuid
import kotlin.uuid.toKotlinUuid

/**
 * The play time added up over the servers that share the database, for Plan: a server writes its time under its own name
 * (`server-name`), so the network's time is the sum of the rows and each server's is the sum of its own. Only reads, and each
 * call blocks: Plan asks off the platform's threads.
 */
object NetworkRepository {
    /** What one server has added up: all of it, what was earned since a given time, how many different players, and total AFK time. */
    data class ServerTotal(val server: String, val activeMillis: Long, val recentMillis: Long, val players: Int, val afkMillis: Long = 0)

    /** Single ranked player row returned by network leaderboard queries. */
    data class Entry(val player: UUID, val name: String, val activeMillis: Long)

    /** A player's time on one server. */
    data class PlayerServer(val server: String, val activeMillis: Long, val connectedMillis: Long, val afkMillis: Long = 0)

    /** Combined total + today active/AFK totals for a single server, computed in one query. */
    data class ServerAggregate(val activeTotal: Long, val afkTotal: Long, val activeToday: Long, val afkToday: Long)

    /** Combined per-server breakdown plus today/week network active totals for one player, in one transaction. */
    data class PlayerStaffSummary(val servers: List<PlayerServer>, val todayActiveMillis: Long, val weekActiveMillis: Long)

    /** Reads total and today's active/AFK milliseconds for [server] in a single query. */
    fun serverAggregate(server: String, todayFrom: Long): ServerAggregate = transaction(PlaytimeStorage.database) {
        val activeTotal = TimelineTable.active.sum()
        val afkTotal = TimelineTable.afk.sum()
        val activeToday = Case().When(TimelineTable.at greaterEq todayFrom, TimelineTable.active).Else(longLiteral(0)).sum()
        val afkToday = Case().When(TimelineTable.at greaterEq todayFrom, TimelineTable.afk).Else(longLiteral(0)).sum()
        val row = TimelineTable.select(activeTotal, afkTotal, activeToday, afkToday)
            .where { TimelineTable.server eq server }
            .singleOrNull()
        ServerAggregate(
            activeTotal = row?.get(activeTotal) ?: 0L,
            afkTotal = row?.get(afkTotal) ?: 0L,
            activeToday = row?.get(activeToday) ?: 0L,
            afkToday = row?.get(afkToday) ?: 0L,
        )
    }

    /** Reads per-server breakdown plus today/week active milliseconds for [player] in a single transaction. */
    fun playerStaffSummary(player: UUID, todayFrom: Long, weekFrom: Long): PlayerStaffSummary = transaction(PlaytimeStorage.database) {
        val id = player.toKotlinUuid()
        val active = TimelineTable.active.sum()
        val connected = TimelineTable.connected.sum()
        val afk = TimelineTable.afk.sum()
        val servers = TimelineTable.select(TimelineTable.server, active, connected, afk)
            .where { TimelineTable.player eq id }
            .groupBy(TimelineTable.server)
            .map { PlayerServer(it[TimelineTable.server], it[active] ?: 0, it[connected] ?: 0, it[afk] ?: 0) }
            .sortedWith(compareByDescending<PlayerServer> { it.activeMillis }.thenBy { it.server })
        val earliest = minOf(todayFrom, weekFrom)
        val todaySum = Case().When(TimelineTable.at greaterEq todayFrom, TimelineTable.active).Else(longLiteral(0)).sum()
        val weekSum = Case().When(TimelineTable.at greaterEq weekFrom, TimelineTable.active).Else(longLiteral(0)).sum()
        val timed = TimelineTable.select(todaySum, weekSum)
            .where { (TimelineTable.player eq id) and (TimelineTable.at greaterEq earliest) }
            .singleOrNull()
        PlayerStaffSummary(
            servers = servers,
            todayActiveMillis = timed?.get(todaySum) ?: 0L,
            weekActiveMillis = timed?.get(weekSum) ?: 0L,
        )
    }

    /**
     * Active milliseconds of everyone: on every server, or only on [server]; since counting began, or what was earned from [from]
     * (included) to [until] (not included), milliseconds since the epoch. A stretch of time is worked out by the caller on the clock it
     * wants (`PeriodClock` of util), since a day is whatever the server's time zone says.
     */
    fun totalActive(server: String? = null, from: Long = Long.MIN_VALUE, until: Long = Long.MAX_VALUE): Long = transaction(PlaytimeStorage.database) {
        if (server == null && from == Long.MIN_VALUE && until == Long.MAX_VALUE) {
            val sum = PlaytimeTable.active.sum()
            return@transaction PlaytimeTable.select(sum).singleOrNull()?.get(sum) ?: 0
        }
        val sum = TimelineTable.active.sum()
        var where: Op<Boolean> = (TimelineTable.at greaterEq from) and (TimelineTable.at less until)
        if (server != null) where = where and (TimelineTable.server eq server)
        TimelineTable.select(sum).where { where }.singleOrNull()?.get(sum) ?: 0
    }

    /** AFK milliseconds of everyone: on every server, or only on [server]; since counting began, or within `[from, until)`. */
    fun totalAfk(server: String? = null, from: Long = Long.MIN_VALUE, until: Long = Long.MAX_VALUE): Long = transaction(PlaytimeStorage.database) {
        if (server == null && from == Long.MIN_VALUE && until == Long.MAX_VALUE) {
            val sum = PlaytimeTable.afk.sum()
            return@transaction PlaytimeTable.select(sum).singleOrNull()?.get(sum) ?: 0
        }
        val sum = TimelineTable.afk.sum()
        var where: Op<Boolean> = (TimelineTable.at greaterEq from) and (TimelineTable.at less until)
        if (server != null) where = where and (TimelineTable.server eq server)
        TimelineTable.select(sum).where { where }.singleOrNull()?.get(sum) ?: 0
    }

    /** Every server that has added time, the one with the most first. `recentMillis` is what was earned from [recentFrom] on. */
    fun servers(recentFrom: Long = Long.MIN_VALUE): List<ServerTotal> = transaction(PlaytimeStorage.database) {
        val sum = TimelineTable.active.sum()
        val afk = TimelineTable.afk.sum()
        val players = TimelineTable.player.countDistinct()
        val recent = TimelineTable.select(TimelineTable.server, sum)
            .where { TimelineTable.at greaterEq recentFrom }
            .groupBy(TimelineTable.server)
            .associate { it[TimelineTable.server] to (it[sum] ?: 0) }
        TimelineTable.select(TimelineTable.server, sum, afk, players)
            .groupBy(TimelineTable.server)
            .map { ServerTotal(it[TimelineTable.server], it[sum] ?: 0, recent[it[TimelineTable.server]] ?: 0, it[players].toInt(), it[afk] ?: 0) }
            .sortedWith(compareByDescending<ServerTotal> { it.activeMillis }.thenBy { it.server })
    }

    /**
     * The players left off the leaderboards (see [ExemptTable]): those with a row of any server, or only of [server]. Empty
     * if the table has not yet been created by a Paper server (for a read-only proxy starting first).
     */
    fun exempt(server: String? = null): Set<Uuid> = runCatching {
        transaction(PlaytimeStorage.database) {
            val query = ExemptTable.select(ExemptTable.player)
            if (server != null) query.where { ExemptTable.server eq server }
            query.mapTo(HashSet()) { it[ExemptTable.player] }
        }
    }.getOrDefault(emptySet())

    /** The [limit] players with the most active time, on every server or only on [server]. Players with none, and the [exempt], are left out. */
    fun top(limit: Int, server: String? = null): List<Entry> {
        val useExempt = runCatching {
            transaction(PlaytimeStorage.database) { ExemptTable.select(ExemptTable.player).limit(1).any() }
            true
        }.getOrDefault(false)
        return transaction(PlaytimeStorage.database) {
            val exemptQuery = if (server != null) {
                ExemptTable.select(ExemptTable.player).where { ExemptTable.server eq server }
            } else {
                ExemptTable.select(ExemptTable.player)
            }
            val sum = TimelineTable.active.sum()
            val rows = if (server == null) {
                PlaytimeTable.selectAll()
                    .where {
                        val active = PlaytimeTable.active greaterEq 1
                        if (useExempt) active and NotInSubQueryOp(PlaytimeTable.player, exemptQuery) else active
                    }
                    .orderBy(PlaytimeTable.active, SortOrder.DESC)
                    .limit(limit)
                    .map { it[PlaytimeTable.player] to it[PlaytimeTable.active] }
            } else {
                TimelineTable.select(TimelineTable.player, sum)
                    .where {
                        val base = (TimelineTable.server eq server) and (TimelineTable.active greaterEq 1)
                        if (useExempt) base and NotInSubQueryOp(TimelineTable.player, exemptQuery) else base
                    }
                    .groupBy(TimelineTable.player)
                    .orderBy(sum, SortOrder.DESC)
                    .limit(limit)
                    .mapNotNull { row -> row[sum]?.takeIf { it > 0 }?.let { row[TimelineTable.player] to it } }
            }
            if (rows.isEmpty()) return@transaction []
            val names = PlayerTable.selectAll().where { PlayerTable.uuid inList rows.map { it.first } }
                .associate { it[PlayerTable.uuid] to it[PlayerTable.name] }
            rows.map { Entry(it.first.toJavaUuid(), names[it.first] ?: "?", it.second) }
        }
    }

    /** Where [player] has played, the server with their longest time first. */
    fun playerServers(player: UUID): List<PlayerServer> = transaction(PlaytimeStorage.database) {
        val active = TimelineTable.active.sum()
        val connected = TimelineTable.connected.sum()
        val afk = TimelineTable.afk.sum()
        TimelineTable.select(TimelineTable.server, active, connected, afk)
            .where { TimelineTable.player eq player.toKotlinUuid() }
            .groupBy(TimelineTable.server)
            .map { PlayerServer(it[TimelineTable.server], it[active] ?: 0, it[connected] ?: 0, it[afk] ?: 0) }
            .sortedWith(compareByDescending<PlayerServer> { it.activeMillis }.thenBy { it.server })
    }

    /** What [player] has on one specific [server]; zeros if they have never played there. */
    fun playerOn(player: UUID, server: String): PlayerServer = transaction(PlaytimeStorage.database) {
        val active = TimelineTable.active.sum()
        val connected = TimelineTable.connected.sum()
        val afk = TimelineTable.afk.sum()
        val row = TimelineTable.select(active, connected, afk)
            .where { (TimelineTable.player eq player.toKotlinUuid()) and (TimelineTable.server eq server) }
            .singleOrNull()
        PlayerServer(server, row?.get(active) ?: 0, row?.get(connected) ?: 0, row?.get(afk) ?: 0)
    }

    /** How long [player] was active over every server (or only on [server]) from [from] (included) to [until] (not included), milliseconds since the epoch. */
    fun playerActive(player: UUID, from: Long, until: Long = Long.MAX_VALUE, server: String? = null): Long = transaction(PlaytimeStorage.database) {
        val sum = TimelineTable.active.sum()
        var where: Op<Boolean> = (TimelineTable.player eq player.toKotlinUuid()) and (TimelineTable.at greaterEq from) and (TimelineTable.at less until)
        if (server != null) where = where and (TimelineTable.server eq server)
        TimelineTable.select(sum).where { where }.singleOrNull()?.get(sum) ?: 0
    }

    /** How long [player] was AFK over every server (or only on [server]) from [from] (included) to [until] (not included), milliseconds since the epoch. */
    fun playerAfk(player: UUID, from: Long = Long.MIN_VALUE, until: Long = Long.MAX_VALUE, server: String? = null): Long = transaction(PlaytimeStorage.database) {
        val sum = TimelineTable.afk.sum()
        var where: Op<Boolean> = (TimelineTable.player eq player.toKotlinUuid()) and (TimelineTable.at greaterEq from) and (TimelineTable.at less until)
        if (server != null) where = where and (TimelineTable.server eq server)
        TimelineTable.select(sum).where { where }.singleOrNull()?.get(sum) ?: 0
    }

    /**
     * Reads all registered server display names (`server -> displayName`). Returns an empty map if the server table
     * has not yet been created by a Paper server (for a read-only proxy starting first).
     */
    fun serverDisplayNames(): Map<String, String> = runCatching {
        transaction(PlaytimeStorage.database) {
            ServerTable.selectAll().associate { it[ServerTable.server] to it[ServerTable.displayName] }
        }
    }.getOrDefault(emptyMap())

    /** Stores or updates the display name of [server] in [ServerTable]. */
    fun upsertServerDisplayName(server: String, displayName: String) {
        if (server.isBlank() || displayName.isBlank()) return
        transaction(PlaytimeStorage.database) {
            val updated = ServerTable.update({ ServerTable.server eq server }) {
                it[ServerTable.displayName] = displayName
            }
            if (updated == 0 && ServerTable.insertIgnore {
                    it[ServerTable.server] = server
                    it[ServerTable.displayName] = displayName
                }.insertedCount == 0
            ) {
                ServerTable.update({ ServerTable.server eq server }) {
                    it[ServerTable.displayName] = displayName
                }
            }
        }
    }
}
