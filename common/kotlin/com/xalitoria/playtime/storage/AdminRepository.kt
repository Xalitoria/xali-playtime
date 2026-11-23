package com.xalitoria.playtime.storage

import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.minus
import org.jetbrains.exposed.v1.core.sum
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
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
 * other servers' time stays where it is. Each leaves a row of nothing for the server on the day it is given, so that the time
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
        DailyTable.select(DailyTable.server).withDistinct().map { it[DailyTable.server] }.sorted()
    }

    /** What [player] has on [server]. */
    fun playerOn(player: UUID, server: String): Sums = transaction(PlaytimeStorage.database) { sumsOf(player.toKotlinUuid(), server) }

    /**
     * Takes all the time of [player] on [server] (every day of it), and returns what was taken. Their time on other servers stays.
     * Whoever calls it makes sure the player is in the database, which a name found by [player] is.
     */
    fun resetPlayer(player: UUID, server: String, day: Long): Sums = transaction(PlaytimeStorage.database) {
        val id = player.toKotlinUuid()
        val taken = sumsOf(id, server)
        DailyTable.deleteWhere { (DailyTable.player eq id) and (DailyTable.server eq server) }
        subtract(listOf(id to taken))
        marker(id, day, server)
        taken
    }

    /**
     * Takes all the time of everyone on [server], and returns how many players had a row there (a row of nothing counts). Players
     * stay in the database with their time on other servers.
     */
    fun purgeServer(server: String, day: Long): Int = transaction(PlaytimeStorage.database) {
        val active = DailyTable.active.sum()
        val afk = DailyTable.afk.sum()
        val connected = DailyTable.connected.sum()
        val taken = DailyTable.select(DailyTable.player, active, afk, connected)
            .where { DailyTable.server eq server }
            .groupBy(DailyTable.player)
            .map { it[DailyTable.player] to Sums(it[active] ?: 0, it[afk] ?: 0, it[connected] ?: 0) }
        DailyTable.deleteWhere { DailyTable.server eq server }
        subtract(taken)
        for (entry in taken) marker(entry.first, day, server)
        taken.size
    }

    private fun JdbcTransaction.sumsOf(id: Uuid, server: String): Sums {
        val active = DailyTable.active.sum()
        val afk = DailyTable.afk.sum()
        val connected = DailyTable.connected.sum()
        val row = DailyTable.select(active, afk, connected)
            .where { (DailyTable.player eq id) and (DailyTable.server eq server) }
            .singleOrNull() ?: return Sums(0, 0, 0)
        return Sums(row[active] ?: 0, row[afk] ?: 0, row[connected] ?: 0)
    }

    /** Takes [taken] off the totals of its players, never below nothing (an admin may have set a total by hand). */
    private fun JdbcTransaction.subtract(taken: List<Pair<Uuid, Sums>>) {
        for (chunk in taken.chunked(500)) {
            val totals = PlaytimeTable.selectAll().where { PlaytimeTable.player inList chunk.map { it.first } }
                .associateBy { it[PlaytimeTable.player] }
            for ([id, sums] in chunk) {
                val row = totals[id] ?: continue
                val active = minOf(row[PlaytimeTable.active], sums.active)
                val afk = minOf(row[PlaytimeTable.afk], sums.afk)
                val connected = minOf(row[PlaytimeTable.connected], sums.connected)
                if (active == 0L && afk == 0L && connected == 0L) continue
                PlaytimeTable.update({ PlaytimeTable.player eq id }) {
                    it[PlaytimeTable.active] = PlaytimeTable.active - active
                    it[PlaytimeTable.afk] = PlaytimeTable.afk - afk
                    it[PlaytimeTable.connected] = PlaytimeTable.connected - connected
                }
            }
        }
    }

    private fun JdbcTransaction.marker(id: Uuid, day: Long, server: String) {
        DailyTable.insertIgnore {
            it[player] = id
            it[DailyTable.day] = day
            it[DailyTable.server] = server
        }
    }
}
