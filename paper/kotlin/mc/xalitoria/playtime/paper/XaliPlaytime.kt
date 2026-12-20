package mc.xalitoria.playtime.paper

import com.xalitoria.util.config.YamlFile
import com.xalitoria.util.config.databaseType
import com.xalitoria.util.message.fail
import com.xalitoria.util.paper.coroutineScope
import com.xalitoria.util.paper.register
import com.xalitoria.util.paper.runTask
import com.xalitoria.util.redis.RedisLog
import com.xalitoria.util.strings.formatArgs
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import mc.xalitoria.playtime.paper.api.PlaytimeApiImpl
import mc.xalitoria.playtime.paper.command.PlaytimeCommand
import mc.xalitoria.playtime.paper.data.config.MainConfig
import mc.xalitoria.playtime.paper.data.config.MessageConfig
import mc.xalitoria.playtime.paper.data.constants.Permissions
import mc.xalitoria.playtime.paper.data.db.DatabaseManager
import mc.xalitoria.playtime.paper.external.LuckPermsHook
import mc.xalitoria.playtime.paper.external.MenuHook
import mc.xalitoria.playtime.paper.external.OfflinePermissions
import mc.xalitoria.playtime.paper.external.MetadataVanishHook
import mc.xalitoria.playtime.paper.external.PlaytimeExpansion
import mc.xalitoria.playtime.paper.external.VanishHook
import mc.xalitoria.playtime.paper.external.plan.PlanHook
import mc.xalitoria.playtime.paper.listener.PlayerListener
import mc.xalitoria.playtime.paper.redis.RedisSync
import mc.xalitoria.playtime.paper.service.PlaytimeService
import mc.xalitoria.playtime.paper.tracking.ActivityListener
import mc.xalitoria.playtime.paper.webhook.IncomingWebhookServer
import mc.xalitoria.playtime.paper.webhook.PlaytimeWebhookHandler
import mc.xalitoria.playtime.paper.webhook.WebhookDispatcher
import net.xalitoria.playtime.XaliPlaytimeApi
import org.bukkit.Server
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.server.PluginEnableEvent
import org.bukkit.permissions.Permission
import org.bukkit.permissions.PermissionDefault
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.ServicePriority
import org.bukkit.plugin.java.JavaPlugin
import java.nio.file.Files
import java.nio.file.Path
import java.util.logging.Logger
import kotlin.io.path.exists
import kotlin.io.path.getLastModifiedTime

/** Paper/Folia entry point for XaliPlaytime: tracks active/AFK playtime, leaderboards, webhooks, Redis sync, menus, Plan pages, and [XaliPlaytimeApi]. */
class XaliPlaytime : JavaPlugin(), PlaytimeRuntime {
    override val plugin: Plugin get() = this
    override val dataDirectory: Path get() = dataPath
    override val bukkitServer: Server get() = server
    override val log: Logger get() = logger

    @Volatile
    override lateinit var config: YamlFile<MainConfig>
        private set

    @Volatile
    override lateinit var messageConfig: YamlFile<MessageConfig>
        private set

    @Volatile
    private var sharedMessages: MessageConfig? = null

    override val messages: MessageConfig get() = sharedMessages ?: messageConfig.data

    override lateinit var scope: CoroutineScope
        private set

    override lateinit var service: PlaytimeService
        private set

    override var vanish: VanishHook = MetadataVanishHook
        private set

    override var menu: MenuHook? = null
        private set

    override var offlinePermissions: OfflinePermissions? = null
        private set

    override var redis: RedisSync? = null
        private set

    override var webhooks: WebhookDispatcher? = null
        private set

    private var incomingWebhook: IncomingWebhookServer? = null
    private var expansion: PlaytimeExpansion? = null

    override fun onEnable() {
        scope = coroutineScope()

        try {
            config = loadConfig()
            messageConfig = loadMessages(config.data)
        } catch (e: Exception) {
            logger.fail("The configuration is wrong; disabling.", e)
            server.pluginManager.disablePlugin(this)
            return
        }
        applyDebug()

        val pm = server.pluginManager
        try {
            DatabaseManager.connect(this, config.data.database, config.data.serverName)
        } catch (e: Exception) {
            logger.fail("Failed to connect to the database; disabling.", e)
            pm.disablePlugin(this)
            return
        }
        debug("Connected to the {0} database", config.data.database.type)
        warnProxyDatabase(config.data)

        // Everyone may see their play time unless a permissions plugin says otherwise.
        pm.addPermission(Permission(Permissions.USE, PermissionDefault.TRUE))
        pm.addPermission(Permission(Permissions.OTHERS, PermissionDefault.OP))
        pm.addPermission(Permission(Permissions.ADMIN, PermissionDefault.OP))
        pm.addPermission(Permission(Permissions.VANISH_BYPASS, PermissionDefault.OP))
        pm.addPermission(Permission(Permissions.LEADERBOARD_EXEMPT, PermissionDefault.FALSE))
        if (pm.isPluginEnabled("LuckPerms")) offlinePermissions = LuckPermsHook()

        vanish = VanishHook.detect(this) { debug(it) }

        service = PlaytimeService(this)
        service.start()
        pm.registerEvents(PlayerListener(this), this)
        pm.registerEvents(ActivityListener(service.tracker), this)
        // Players who are online already (a plugin reload) are counted from now on.
        for (player in server.onlinePlayers) {
            val vanished = vanish.isVanished(player)
            val exempt = player.hasPermission(Permissions.LEADERBOARD_EXEMPT)
            scope.launch { try { service.arrive(player, vanished = vanished, exempt = exempt) } catch (e: CancellationException) { throw e } catch (_: Exception) {} }
        }

        server.servicesManager.register(XaliPlaytimeApi::class.java, PlaytimeApiImpl(this), this, ServicePriority.Normal)
        if (pm.isPluginEnabled("PlaceholderAPI")) expansion = PlaytimeExpansion(this).also { it.register() }
        hookMenu()
        // Plan can't be ordered against this plugin, so it is hooked whenever it enables.
        fun registerPlan() = try { PlanHook.hook(this) } catch (e: NoClassDefFoundError) { debug("Plan's API is not available: {0}", e) }
        val plan = pm.getPlugin("Plan")
        if (plan != null && plan.isEnabled) {
            registerPlan()
        } else {
            pm.registerEvent(
                PluginEnableEvent::class.java, object : Listener {}, EventPriority.MONITOR,
                { _, event -> if ((event as PluginEnableEvent).plugin.name == "Plan") registerPlan() }, this,
            )
        }
        startRedis()
        startWebhooks()

        val command = PlaytimeCommand(this)
        lifecycleManager.registerEventHandler(LifecycleEvents.COMMANDS) { event ->
            event.registrar().register(this, command.builder().build(), command.description, command.aliases)
        }
        debug("Enabled")
    }

    override fun onDisable() {
        server.servicesManager.unregisterAll(this)
        expansion?.unregister()
        if (server.pluginManager.getPlugin("Plan") != null) try { PlanHook.unhook() } catch (_: NoClassDefFoundError) { }
        stopWebhooks()
        stopRedis()
        if (::service.isInitialized) {
            // Plugin threads are about to stop, so what the players earned is written now, with bounded concurrency.
            val sessions = service.tracker.stopAll()
            runBlocking {
                withTimeoutOrNull(SHUTDOWN_SAVE_MILLIS) {
                    val gate = Semaphore(8)
                    coroutineScope {
                        sessions.map { session ->
                            async { gate.withPermit { service.save(session, final = true) } }
                        }.awaitAll()
                    }
                } ?: logger.warning("Saving the play time of ${sessions.size} players took too long; the last minutes were not saved")
            }
        }
        if (::scope.isInitialized) {
            scope.cancel("XaliPlaytime is disabling")
            runBlocking { withTimeoutOrNull(SHUTDOWN_SAVE_MILLIS) { scope.coroutineContext[Job]?.cancelAndJoin() } }
        }
        DatabaseManager.close()
    }

    /**
     * Reads the configuration and the language file again, saves what the players online have earned, and connects to the database
     * again with the settings as they are now. If a file is wrong, or the new database can't be reached, this throws saying what is
     * wrong and everything stays as it was. Players already counted keep the rules they started with, and the Plan section and
     * the table prefix are read only at the start.
     */
    override suspend fun reload() {
        val newConfig = loadConfig()
        val newMessages = loadMessages(newConfig.data)
        service.whileSaved {
            withContext(Dispatchers.IO) { DatabaseManager.reconnect(this@XaliPlaytime, newConfig.data.database, newConfig.data.serverName) }
        }
        config = newConfig
        messageConfig = newMessages
        sharedMessages = null
        applyDebug()
        warnProxyDatabase(newConfig.data)
        service.configure()
        service.syncServerDisplayNames()
        service.resyncSessions()
        service.offline.invalidateAll()
        service.refreshBoards()
        runTask {
            if (menu == null) hookMenu() else if (config.data.menu.enabled) menu?.registerMenus()
        }
        startRedis()
        redis?.let { sync ->
            val lang = config.data.language
            val path = dataPath.resolve("language").resolve("$lang.yml")
            if (path.exists()) scope.launch(Dispatchers.IO) {
                try {
                    val text = Files.readString(path)
                    val age = (System.currentTimeMillis() - path.getLastModifiedTime().toMillis()).coerceAtLeast(0L)
                    sync.publishLocale(lang, text, age)
                } catch (_: Exception) {}
            }
        }
        startWebhooks()
        debug("Reloaded")
    }

    private fun hookMenu() {
        if (!config.data.menu.enabled || !server.pluginManager.isPluginEnabled("XaliMenu")) return
        try {
            val hook = MenuHook(this)
            if (config.data.menu.writeMenus) {
                val written = hook.writeMenus()
                if (written.isNotEmpty()) logger.info("Wrote default XaliMenu files: ${written.joinToString()}")
            }
            hook.registerMenus()
            menu = hook
            debug("Hooked XaliMenu (namespace xaliplaytime)")
        } catch (e: Throwable) {
            logger.warning("XaliMenu is enabled, but its API could not be hooked: ${e.message}")
        }
    }

    private fun startRedis() {
        stopRedis()
        val cfg = config.data.redis
        if (!cfg.enable) return
        val sync = RedisSync(
            config = cfg,
            log = object : RedisLog {
                override fun info(message: String) = logger.info(message)
                override fun warn(message: String, error: Throwable?) {
                    if (error != null) logger.fail(message, error) else logger.warning(message)
                }
                override fun debug(message: String) = this@XaliPlaytime.debug(message)
            },
            onEvent = { event ->
                scope.launch {
                    runCatching { service.handleRemoteEvent(event) }
                        .onFailure { logger.warning("Failed to process remote Redis event (${event.kind}): ${it.message}") }
                }
            },
            onLocale = { language, yaml ->
                if (language.equals(config.data.language, ignoreCase = true)) {
                    runCatching {
                        val parsed = MainConfig.YAML.decodeFromString(MessageConfig.serializer(), yaml)
                        sharedMessages = parsed
                        service.rebuildMessages()
                        debug("Synced language '{0}' from Redis in memory (commands.reload={1})", language, parsed.commands.reload)
                    }.onFailure { logger.warning("Ignored invalid remote locale '$language' from Redis: ${it.message}") }
                }
            },
        )
        sync.start()
        redis = sync
    }

    private fun stopRedis() {
        try { redis?.close() } catch (_: Throwable) {}
        redis = null
    }

    private fun startWebhooks() {
        stopWebhooks()
        val cfg = config.data.webhooks
        if (cfg.outgoing.enabled) webhooks = WebhookDispatcher(cfg.outgoing, scope, logger).also { it.start() }
        if (cfg.incoming.enabled) {
            val server = IncomingWebhookServer(cfg.incoming, PlaytimeWebhookHandler(this), logger)
            if (runCatching { server.start() }.onFailure { logger.fail("Failed to start incoming webhook server", it) }.getOrDefault(false)) {
                incomingWebhook = server
            }
        }
    }

    private fun stopWebhooks() {
        try { webhooks?.close() } catch (_: Throwable) {}
        webhooks = null
        try { incomingWebhook?.close() } catch (_: Throwable) {}
        incomingWebhook = null
    }

    private fun warnProxyDatabase(cfg: MainConfig) {
        if (cfg.proxy.enabled && !cfg.database.databaseType.isRemote) {
            logger.warning("proxy.enabled is true, but database.type is '${cfg.database.type}'; servers on a network need a shared mariadb or mysql database to share play time.")
        }
    }

    private fun loadConfig(): YamlFile<MainConfig> {
        val file = YamlFile(dataPath.resolve("config.yml"), MainConfig.serializer(), ::MainConfig, MainConfig.YAML)
        file.load()
        file.data.validate()
        return file
    }

    private fun loadMessages(config: MainConfig): YamlFile<MessageConfig> {
        val file = YamlFile(dataPath.resolve("language").resolve(config.language + ".yml"), MessageConfig.serializer(), ::MessageConfig, MainConfig.YAML)
        file.load()
        return file
    }

    /** Starts from `debug` in the configuration. */
    private fun applyDebug() {
        debugOn = config.data.debug
        updateDebugger()
    }

    /** Turns the debug log on or off until the next reload, and returns whether it is on. */
    override fun toggleDebug(): Boolean {
        debugOn = !debugOn
        updateDebugger()
        return debugOn
    }

    override fun debug(message: String, vararg args: Any?) = Companion.debug(message, *args)

    private fun updateDebugger() {
        debugger =
            if (debugOn) { message: String, args: Array<out Any?> -> logger.info(message.formatArgs(*args)) }
            else { _: String, _: Array<out Any?> -> }
    }

    private var debugOn = false

    companion object {
        private const val SHUTDOWN_SAVE_MILLIS = 5_000L
        private var debugger: (String, Array<out Any?>) -> Unit = { _, _ -> }
        fun debug(message: String, vararg args: Any?) = debugger(message, args)
    }
}
