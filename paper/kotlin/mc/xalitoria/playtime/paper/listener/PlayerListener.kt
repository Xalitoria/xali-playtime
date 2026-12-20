package mc.xalitoria.playtime.paper.listener

import com.xalitoria.util.message.fail
import kotlinx.coroutines.launch
import mc.xalitoria.playtime.paper.XaliPlaytime
import mc.xalitoria.playtime.paper.data.constants.Permissions
import mc.xalitoria.playtime.paper.service.PlaytimeService.History
import org.bukkit.Statistic
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.server.PluginDisableEvent

/** Brings a player in and out of the count. */
class PlayerListener(private val plugin: XaliPlaytime) : Listener {
    @EventHandler
    fun onJoin(event: PlayerJoinEvent) {
        val player = event.player
        // Read player-bound state on the player's owning region thread before hopping to coroutines.
        val vanished = plugin.vanish.isVanished(player)
        val exempt = player.hasPermission(Permissions.LEADERBOARD_EXEMPT)
        val history = if (plugin.config.data.importing.enable) {
            History(player.getStatistic(Statistic.PLAY_ONE_MINUTE) * MILLIS_PER_TICK, player.firstPlayed)
        } else History.NONE
        plugin.scope.launch {
            try {
                plugin.service.arrive(player, history, vanished = vanished, exempt = exempt)
            } catch (e: Exception) {
                plugin.logger.fail("Failed to start counting ${player.name}", e)
            }
        }
    }

    private companion object {
        const val MILLIS_PER_TICK = 50L
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) = plugin.service.leave(event.player)

    @EventHandler
    fun onPluginDisable(event: PluginDisableEvent) = plugin.service.removeListeners(event.plugin)
}
