package com.xalitoria.playtime.storage

import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table

/** Every player seen on a server that shares the database. Times are milliseconds since the epoch, in UTC. */
object PlayerTable : Table(PlaytimeStorage.tableName("player")) {
    val uuid = uuid("uuid")
    val name = varchar("name", 24)
    val nameLower = varchar("name_lower", 24)
    val firstSeen = long("first_seen")
    val lastSeen = long("last_seen")

    override val primaryKey = PrimaryKey(uuid)

    init {
        index(false, nameLower, lastSeen)
    }
}

/**
 * What a player has in all servers: active milliseconds, milliseconds spent AFK, milliseconds connected, and how many times they
 * joined. The play time in all is active plus AFK. [connected] is the clock time the player was on, which the two add up to
 * (but for a minute not saved yet); it is kept because it was kept first.
 */
object PlaytimeTable : Table(PlaytimeStorage.tableName("playtime")) {
    val player = reference("player", PlayerTable.uuid, onDelete = ReferenceOption.CASCADE)
    val active = long("active").default(0)
    val afk = long("afk").default(0)
    val connected = long("connected").default(0)
    val joins = integer("joins").default(0)

    // The leaderboard of all time sorts by this.
    init {
        index(false, active)
    }

    override val primaryKey = PrimaryKey(player)
}

/**
 * What a player earned in each slot of time on each server: [at] is when the slot began (milliseconds since the epoch, UTC, a
 * multiple of [PlaytimeStorage.SLOT_MILLIS]) and what is in the row was earned within it. Every question about a stretch of time (today,
 * this week, the last 30 days, the leaderboards, the graphs of Plan, what each server contributes to the network's total) is a sum of the
 * rows whose [at] falls in it, so nothing is ever reset and the stretches follow whatever time zone the server is in.
 *
 * A slot is a quarter of an hour so that the day of every time zone begins on a slot (some are on the half hour and one on the
 * quarter), and a rolling 24 hours is right to the quarter.
 */
object TimelineTable : Table(PlaytimeStorage.tableName("timeline")) {
    val player = reference("player", PlayerTable.uuid, onDelete = ReferenceOption.CASCADE)
    val at = long("at")
    val server = varchar("server", 64)
    val active = long("active").default(0)
    val afk = long("afk").default(0)
    val connected = long("connected").default(0)

    init {
        index(false, player, server)
        index(false, at, player, active)
        index(false, server, at, player, active)
    }

    override val primaryKey = PrimaryKey(player, at, server)
}

/**
 * Optional human-readable display names for each server (`server-display-name` in each server's config.yml),
 * shared across the database so `/playtime servers`, Plan, XaliMenu, and the Velocity proxy can render friendly
 * server names instead of raw storage identifiers.
 */
object ServerTable : Table(PlaytimeStorage.tableName("server")) {
    val server = varchar("server", 64)
    val displayName = varchar("display_name", 128)

    override val primaryKey = PrimaryKey(server)
}

/**
 * Who is left off the leaderboards, as each server found it (`xaliplaytime.leaderboard.exempt`): a row says that on [server]
 * the player has the permission. Kept here because an offline player has no permissions to ask. A server writes only its
 * own rows, so servers whose permissions differ don't undo each other; the network's leaderboards leave out a player with
 * a row of any server, a server's leaderboards those with a row of its own.
 */
object ExemptTable : Table(PlaytimeStorage.tableName("exempt")) {
    val player = reference("player", PlayerTable.uuid, onDelete = ReferenceOption.CASCADE)
    val server = varchar("server", 64).index()

    override val primaryKey = PrimaryKey(player, server)
}
