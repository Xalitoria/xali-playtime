package com.xalitoria.playtime.storage

import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.count
import org.jetbrains.exposed.v1.core.countDistinct
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.minus
import org.jetbrains.exposed.v1.core.plus
import org.jetbrains.exposed.v1.core.sum
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.deleteWhere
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
 * What the console commands do to the data of one server: take a player's time on it, or all the time of everyone on it. The
 * paper part runs them for its own `server-name` and the proxy for any name an admin gives, so the rules are here, and each
 * call blocks.
 *
 * Both take the time out of the rows of that server **and** out of the totals in [PlaytimeTable], in one transaction, so the
 * other servers' time stays where it is. Each leaves a row of nothing for the server in the slot of the time it is given, so that the time
 * a player had on a server before the plugin is not brought in again when they next join. Joins and names are not touched.
 */
object AdminRepository {
    /** Active, AFK and connected milliseconds. */
    data class Sums(val active: Long, val afk: Long, val connected: Long)

    /** A player the database has seen. */
    data class Player(val uuid: UUID, val name: String)

    /** A player by name in any case: the one seen last, if a name has changed hands. */
    fun player(name: String): Player? = transaction(PlaytimeStorage.database) {
        PlayerTable.selectAll()
            .where { PlayerTable.nameLower eq name.lowercase() }
            .orderBy(PlayerTable.lastSeen, SortOrder.DESC)
            .limit(1)
            .firstOrNull()?.let { Player(it[PlayerTable.uuid].toJavaUuid(), it[PlayerTable.name]) }
    }

    /** Every server name that has time in the database, in alphabetical order. */
    fun servers(): List<String> = transaction(PlaytimeStorage.database) {
        TimelineTable.select(TimelineTable.server).withDistinct().map { it[TimelineTable.server] }.sorted()
    }

    /** What [player] has on [server]. */
    fun playerOn(player: UUID, server: String): Sums = transaction(PlaytimeStorage.database) { sumsOf(player.toKotlinUuid(), server) }

    /**
     * Takes all the time of [player] on [server] (every day of it), and returns what was taken. Their time on other servers stays.
     * Whoever calls it makes sure the player is in the database, which a name found by [player] is.
     */
    fun resetPlayer(player: UUID, server: String, at: Long): Sums = transaction(PlaytimeStorage.database) {
        val id = player.toKotlinUuid()
        val taken = sumsOf(id, server)
        TimelineTable.deleteWhere { (TimelineTable.player eq id) and (TimelineTable.server eq server) }
        subtract(listOf(id to taken))
        marker(id, at, server)
        taken
    }

    /**
     * Takes all the time of everyone on [server], and returns how many players had a row there (a row of nothing counts). Players
     * stay in the database with their time on other servers.
     */
    fun purgeServer(server: String, at: Long): Int = transaction(PlaytimeStorage.database) {
        val active = TimelineTable.active.sum()
        val afk = TimelineTable.afk.sum()
        val connected = TimelineTable.connected.sum()
        val taken = TimelineTable.select(TimelineTable.player, active, afk, connected)
            .where { TimelineTable.server eq server }
            .groupBy(TimelineTable.player)
            .map { it[TimelineTable.player] to Sums(it[active] ?: 0, it[afk] ?: 0, it[connected] ?: 0) }
        TimelineTable.deleteWhere { TimelineTable.server eq server }
        subtract(taken)
        val slot = PlaytimeStorage.slotOf(at)
        for (chunk in taken.chunked(500)) {
            TimelineTable.batchInsert(chunk, ignore = true, shouldReturnGeneratedValues = false) { entry ->
                this[TimelineTable.player] = entry.first
                this[TimelineTable.at] = slot
                this[TimelineTable.server] = server
            }
        }
        taken.size
    }

    /** What [previewMerge] or [mergeServer] found or moved. */
    data class MergeResult(
        val rows: Int,
        val players: Int,
        val activeMillis: Long,
        val afkMillis: Long,
        val connectedMillis: Long,
    )

    /** Previews how many rows, distinct players, and milliseconds would be moved/merged from [fromServer] into another server. */
    fun previewMerge(fromServer: String): MergeResult = transaction(PlaytimeStorage.database) {
        val rowCount = TimelineTable.at.count()
        val active = TimelineTable.active.sum()
        val afk = TimelineTable.afk.sum()
        val connected = TimelineTable.connected.sum()
        val players = TimelineTable.player.countDistinct()
        val row = TimelineTable.select(rowCount, active, afk, connected, players)
            .where { TimelineTable.server eq fromServer }
            .single()
        val rows = row[rowCount].toInt()
        if (rows == 0) return@transaction MergeResult(0, 0, 0, 0, 0)
        MergeResult(
            rows = rows,
            players = row[players].toInt(),
            activeMillis = row[active] ?: 0L,
            afkMillis = row[afk] ?: 0L,
            connectedMillis = row[connected] ?: 0L,
        )
    }

    /**
     * Atomically moves and merges every [TimelineTable] row belonging to [fromServer] into [toServer].
     *
     * When [toServer] already has a row for the same `(player, at)` slot, their active, AFK, and connected milliseconds
     * are summed together; otherwise a new row is inserted under [toServer]. All rows of [fromServer] are then deleted
     * (along with any [ServerTable] entry for [fromServer]). Whole-network totals in [PlaytimeTable] are unchanged
     * because total play time across the network stays identical.
     */
    fun mergeServer(fromServer: String, toServer: String): MergeResult {
        require(fromServer != toServer) { "Source and destination server cannot be the same ('$fromServer')" }
        require(toServer.isNotBlank() && toServer.length <= 64) { "Destination server name must be 1 to 64 characters" }
        return transaction(PlaytimeStorage.database) {
            val isSqlite = db.dialect.name.contains("sqlite", ignoreCase = true)
            val srcQuery = TimelineTable.selectAll().where { TimelineTable.server eq fromServer }
            val sourceRows = (if (isSqlite) srcQuery else srcQuery.forUpdate())
                .map {
                    TimelineRow(
                        player = it[TimelineTable.player],
                        at = it[TimelineTable.at],
                        active = it[TimelineTable.active],
                        afk = it[TimelineTable.afk],
                        connected = it[TimelineTable.connected],
                    )
                }
            if (sourceRows.isEmpty()) return@transaction MergeResult(0, 0, 0, 0, 0)

            val distinctPlayers = HashSet<Uuid>()
            var totalActive = 0L
            var totalAfk = 0L
            var totalConnected = 0L
            for (src in sourceRows) {
                distinctPlayers.add(src.player)
                totalActive += src.active
                totalAfk += src.afk
                totalConnected += src.connected
            }

            // Upsert each merged row cleanly so concurrent destination writes are never dropped by INSERT IGNORE.
            for (src in sourceRows) {
                val targetWhere = (TimelineTable.player eq src.player) and
                    (TimelineTable.at eq src.at) and
                    (TimelineTable.server eq toServer)
                val updated = TimelineTable.update({ targetWhere }) {
                    it[TimelineTable.active] = TimelineTable.active + src.active
                    it[TimelineTable.afk] = TimelineTable.afk + src.afk
                    it[TimelineTable.connected] = TimelineTable.connected + src.connected
                }
                if (updated == 0) {
                    val inserted = TimelineTable.insertIgnore {
                        it[TimelineTable.player] = src.player
                        it[TimelineTable.at] = src.at
                        it[TimelineTable.server] = toServer
                        it[TimelineTable.active] = src.active
                        it[TimelineTable.afk] = src.afk
                        it[TimelineTable.connected] = src.connected
                    }.insertedCount
                    if (inserted == 0) {
                        TimelineTable.update({ targetWhere }) {
                            it[TimelineTable.active] = TimelineTable.active + src.active
                            it[TimelineTable.afk] = TimelineTable.afk + src.afk
                            it[TimelineTable.connected] = TimelineTable.connected + src.connected
                        }
                    }
                }
                TimelineTable.deleteWhere {
                    (TimelineTable.player eq src.player) and
                        (TimelineTable.at eq src.at) and
                        (TimelineTable.server eq fromServer)
                }
            }
            val remaining = TimelineTable.select(TimelineTable.at).where { TimelineTable.server eq fromServer }.limit(1).any()
            if (!remaining) {
                runCatching { ServerTable.deleteWhere { ServerTable.server eq fromServer } }
                runCatching { ExemptTable.deleteWhere { ExemptTable.server eq fromServer } }
            }

            MergeResult(
                rows = sourceRows.size,
                players = distinctPlayers.size,
                activeMillis = totalActive,
                afkMillis = totalAfk,
                connectedMillis = totalConnected,
            )
        }
    }

    private data class TimelineRow(
        val player: Uuid,
        val at: Long,
        val active: Long,
        val afk: Long,
        val connected: Long,
    )

    private fun JdbcTransaction.sumsOf(id: Uuid, server: String): Sums {
        val active = TimelineTable.active.sum()
        val afk = TimelineTable.afk.sum()
        val connected = TimelineTable.connected.sum()
        val row = TimelineTable.select(active, afk, connected)
            .where { (TimelineTable.player eq id) and (TimelineTable.server eq server) }
            .singleOrNull() ?: return Sums(0, 0, 0)
        return Sums(row[active] ?: 0, row[afk] ?: 0, row[connected] ?: 0)
    }

    /** Takes [taken] off the totals of its players, never below nothing (an admin may have set a total by hand). */
    private fun JdbcTransaction.subtract(taken: List<Pair<Uuid, Sums>>) {
        val isSqlite = db.dialect.name.contains("sqlite", ignoreCase = true)
        for (chunk in taken.chunked(500)) {
            val q = PlaytimeTable.selectAll().where { PlaytimeTable.player inList chunk.map { it.first } }
            val totals = (if (isSqlite) q else q.forUpdate()).associateBy { it[PlaytimeTable.player] }
            for ([id, sums] in chunk) {
                val row = totals[id] ?: continue
                val active = minOf(row[PlaytimeTable.active], sums.active).coerceAtLeast(0L)
                val afk = minOf(row[PlaytimeTable.afk], sums.afk).coerceAtLeast(0L)
                val connected = minOf(row[PlaytimeTable.connected], sums.connected).coerceAtLeast(0L)
                if (active == 0L && afk == 0L && connected == 0L) continue
                PlaytimeTable.update({
                    (PlaytimeTable.player eq id) and
                        (PlaytimeTable.active greaterEq active) and
                        (PlaytimeTable.afk greaterEq afk) and
                        (PlaytimeTable.connected greaterEq connected)
                }) {
                    it[PlaytimeTable.active] = PlaytimeTable.active - active
                    it[PlaytimeTable.afk] = PlaytimeTable.afk - afk
                    it[PlaytimeTable.connected] = PlaytimeTable.connected - connected
                }
            }
        }
    }

    private fun JdbcTransaction.marker(id: Uuid, at: Long, server: String) {
        TimelineTable.insertIgnore {
            it[player] = id
            it[TimelineTable.at] = PlaytimeStorage.slotOf(at)
            it[TimelineTable.server] = server
        }
    }
}
