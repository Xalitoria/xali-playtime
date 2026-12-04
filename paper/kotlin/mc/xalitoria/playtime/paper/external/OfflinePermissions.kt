package mc.xalitoria.playtime.paper.external

import java.util.UUID

/** The permissions of a player who need not be online, where a permissions plugin can answer that (see [LuckPermsHook]). */
fun interface OfflinePermissions {
    suspend fun has(player: UUID, permission: String): Boolean
}
