package mc.xalitoria.playtime.paper

import com.xalitoria.util.config.YamlFile
import kotlinx.coroutines.CoroutineScope
import mc.xalitoria.playtime.paper.data.config.MainConfig
import mc.xalitoria.playtime.paper.data.config.MessageConfig
import mc.xalitoria.playtime.paper.data.db.repository.PlaytimeRepository
import mc.xalitoria.playtime.paper.external.EssentialsImporter
import mc.xalitoria.playtime.paper.external.MenuHook
import mc.xalitoria.playtime.paper.external.OfflinePermissions
import mc.xalitoria.playtime.paper.external.VanishHook
import mc.xalitoria.playtime.paper.redis.RedisSync
import mc.xalitoria.playtime.paper.service.PlaytimeService
import mc.xalitoria.playtime.paper.webhook.WebhookDispatcher
import org.bukkit.Server
import org.bukkit.plugin.Plugin
import java.nio.file.Path
import java.util.logging.Logger

/**
 * Runtime contract implemented by [XaliPlaytime] and by lightweight test doubles, allowing [PlaytimeService],
 * [mc.xalitoria.playtime.paper.command.PlaytimeCommand], [mc.xalitoria.playtime.paper.api.PlaytimeApiImpl],
 * and incoming webhook handlers to be tested end-to-end against a real SQLite database and real Brigadier
 * dispatcher without a Paper server.
 */
interface PlaytimeRuntime {
    val plugin: Plugin?
    val dataDirectory: Path
    val bukkitServer: Server
    val log: Logger
    val scope: CoroutineScope
    val config: YamlFile<MainConfig>
    val messageConfig: YamlFile<MessageConfig>
    val messages: MessageConfig get() = messageConfig.data
    val service: PlaytimeService
    val vanish: VanishHook
    val offlinePermissions: OfflinePermissions? get() = null
    val menu: MenuHook?
    val redis: RedisSync?
    val webhooks: WebhookDispatcher?

    suspend fun reload()
    fun toggleDebug(): Boolean
    fun debug(message: String, vararg args: Any?)
    fun scanOfflineEssentials(): List<PlaytimeRepository.OfflineImportCandidate> =
        EssentialsImporter.scan(bukkitServer)
}
