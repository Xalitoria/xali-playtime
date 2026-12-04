package com.xalitoria.playtime.redis

import kotlinx.serialization.Serializable

/** Cross-server playtime mutation broadcast over Redis pub/sub (`<prefix>:events`). */
@Serializable
data class RedisPlaytimeEvent(
    val origin: String,
    val kind: String,
    val playerUuid: String = "",
    val server: String = "",
    val at: Long = System.currentTimeMillis(),
) {
    companion object {
        const val UPDATED = "UPDATED"
        const val ADJUSTED = "ADJUSTED"
        const val RESET = "RESET"
        const val PURGED = "PURGED"
        const val SERVER_PURGED = "SERVER_PURGED"
        const val SERVER_MERGED = "SERVER_MERGED"
        const val SERVER_IMPORTED = "SERVER_IMPORTED"
        const val INACTIVE_PURGED = "INACTIVE_PURGED"
    }
}
