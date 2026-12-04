package mc.xalitoria.playtime.paper.external

import kotlinx.coroutines.future.await
import net.luckperms.api.LuckPerms
import net.luckperms.api.LuckPermsProvider
import java.util.UUID

/**
 * Asks LuckPerms about a player who need not be online: their groups and inherited permissions, in this server's static
 * contexts (`server=...`). A permission given only in a world can't be seen this way, since an offline player is in none.
 */
class LuckPermsHook(private val api: LuckPerms = LuckPermsProvider.get()) : OfflinePermissions {
    override suspend fun has(player: UUID, permission: String): Boolean {
        val users = api.userManager
        val user = users.loadUser(player).await()
        try {
            return user.cachedData.getPermissionData(api.contextManager.staticQueryOptions).checkPermission(permission).asBoolean()
        } finally {
            // Lets LuckPerms drop a user who was only loaded to be asked; one who is online stays.
            users.cleanupUser(user)
        }
    }
}
