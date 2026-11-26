package com.xalitoria.playtime.storage

import org.jetbrains.exposed.v1.jdbc.Database

/**
 * Where the tables are: the table prefix, the name this server writes its time under, and the database the queries of
 * [NetworkRepository] read. Set once, before a table object is first used, as a table reads its name once.
 */
object PlaytimeStorage {
    var prefix = "xaliplaytime_"
        private set

    /** The server whose time is added; a proxy only reads, so it never needs one. */
    var server = "server"
        private set

    lateinit var database: Database
        private set

    fun use(database: Database, prefix: String, server: String = this.server) {
        this.database = database
        this.prefix = prefix
        this.server = server
    }

    fun tableName(name: String): String = prefix + name

    /** The length of a slot of [TimelineTable]: every time zone's midnight is on a multiple of it. */
    const val SLOT_MILLIS = 15 * 60_000L

    /** When the slot that [millis] (since the epoch) falls in began. */
    fun slotOf(millis: Long): Long = Math.floorDiv(millis, SLOT_MILLIS) * SLOT_MILLIS
}
