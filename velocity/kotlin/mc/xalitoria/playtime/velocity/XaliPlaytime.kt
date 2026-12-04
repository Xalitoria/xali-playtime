package mc.xalitoria.playtime.velocity

import com.velocitypowered.api.proxy.ProxyServer
import com.xalitoria.playtime.redis.RedisPlaytimeEvent
import com.xalitoria.util.message.sendInfo
import com.xalitoria.util.message.sendWarn
import com.xalitoria.util.redis.RedisLink
import com.xalitoria.util.redis.RedisLog
import com.xalitoria.util.velocity.registerBrigadier
import kotlinx.serialization.json.Json
import org.slf4j.Logger
import java.nio.file.Path
import java.util.UUID
import kotlin.io.path.createDirectories

/**
 * The proxy end of XaliPlaytime: reads the shared database for Plan's network pages and XaliStaff `{playtime-*}` values,
 * exposes console admin commands (`/xaliplaytimev servers|reset|purge|merge|move`) when `admin.enable` is true, and
 * optionally connects to Redis pub/sub to broadcast admin mutations to Paper servers and invalidate XaliStaff caches.
 */
class XaliPlaytime(
    private val proxy: ProxyServer,
    private val logger: Logger,
    private val dataDirectory: Path,
    /** The loader Velocity knows as the plugin. */
    private val plugin: Any,
) : Runnable, AutoCloseable {
    private var config = ProxyConfig()
    private var database: PlaytimeDatabase? = null
    private var hook: PlanHook? = null
    private var redis: RedisLink? = null
    private val origin = UUID.randomUUID().toString()
    private val json = Json { ignoreUnknownKeys = true }

    override fun run() {
        dataDirectory.createDirectories()
        config = try {
            ProxyConfig.load(dataDirectory.resolve("config.yml"))
        } catch (e: Exception) {
            logger.error("Could not read config.yml; the network's play time is off until it is fixed", e)
            return
        }
        ProxyTime.clock = config.clock()
        val pages = config.plan.enable && proxy.pluginManager.isLoaded("plan")
        val staff = config.staff.enable && proxy.pluginManager.isLoaded("xalistaff")
        if (!pages && !config.admin.enable && !staff) {
            return logger.sendInfo("Plan's pages, XaliStaff values and admin.enable are all off or missing, so there is nothing for this plugin to do")
        }
        try {
            database = PlaytimeDatabase.connect(config.database, dataDirectory, writable = config.admin.enable)
        } catch (e: Exception) {
            val why = generateSequence<Throwable>(e) { it.cause }.last().message ?: e.javaClass.simpleName
            return logger.sendWarn("The play time database can't be reached ($why), so the Plan pages, XaliStaff values and commands are off: check `database` in config.yml")
        }
        if (config.redis.enable) startRedis()
        if (pages) {
            try {
                hook = PlanHook(logger, { config.plan }, { config.serverDisplayNames }, ::debug).also { it.hook() }
            } catch (e: NoClassDefFoundError) {
                logger.warn("Plan is loaded but its API couldn't be used, so its pages are off", e)
            }
        }
        if (staff) {
            try {
                PlaytimeStaffValues.Hook.register(proxy, plugin, ::debug)
                logger.info("XaliStaff found: network playtime {playtime-*} values are available in modules.yml")
            } catch (e: Throwable) {
                logger.warn("XaliStaff is loaded but its value API couldn't be used, so playtime values are off", e)
            }
        }
        if (config.admin.enable) {
            val command = AdminCommand(
                proxy = proxy,
                plugin = plugin,
                displayNames = { config.serverDisplayNames },
                publishEvent = ::publishRedisEvent,
            )
            proxy.commandManager.registerBrigadier(plugin, command.builder().build(), *AdminCommand.ALIASES)
        }
    }

    private fun startRedis() {
        val channel = "${config.redis.prefix}:events"
        redis = RedisLink(
            config = config.redis,
            channels = listOf(channel),
            log = object : RedisLog {
                override fun info(message: String) = logger.info(message)
                override fun warn(message: String, error: Throwable?) {
                    if (error != null) logger.warn(message, error) else logger.warn(message)
                }
                override fun debug(message: String) = this@XaliPlaytime.debug(message)
            },
            threadName = "xaliplaytime-velocity-redis",
            whenDown = "proxy commands and XaliStaff caches continue using the database until Redis is back",
            listener = object : RedisLink.Listener {
                override fun message(channel: String, message: String) {
                    val event = runCatching { json.decodeFromString(RedisPlaytimeEvent.serializer(), message) }.getOrNull() ?: return
                    if (event.origin == origin) return
                    when (event.kind) {
                        RedisPlaytimeEvent.UPDATED,
                        RedisPlaytimeEvent.ADJUSTED,
                        RedisPlaytimeEvent.RESET,
                        RedisPlaytimeEvent.PURGED,
                        -> runCatching { UUID.fromString(event.playerUuid) }.getOrNull()?.let { PlaytimeStaffValues.Hook.invalidate(it) }
                        else -> PlaytimeStaffValues.Hook.invalidateAll()
                    }
                }
            },
        ).also { it.start() }
    }

    private fun publishRedisEvent(kind: String, playerUuid: UUID?, server: String) {
        if (playerUuid != null) PlaytimeStaffValues.Hook.invalidate(playerUuid) else PlaytimeStaffValues.Hook.invalidateAll()
        val client = redis?.commands ?: return
        val channel = "${config.redis.prefix}:events"
        val payload = json.encodeToString(
            RedisPlaytimeEvent.serializer(),
            RedisPlaytimeEvent(origin = origin, kind = kind, playerUuid = playerUuid?.toString().orEmpty(), server = server),
        )
        runCatching { client.publish(channel, payload) }
            .onFailure { logger.warn("Failed to publish Redis playtime event ($kind)", it) }
    }

    override fun close() {
        if (config.admin.enable) {
            proxy.commandManager.unregister(AdminCommand.LABEL)
            AdminCommand.ALIASES.forEach { proxy.commandManager.unregister(it) }
        }
        runCatching { redis?.close() }
        redis = null
        try { PlaytimeStaffValues.Hook.unregister() } catch (_: Throwable) { /* XaliStaff is gone */ }
        try { hook?.unhook() } catch (_: NoClassDefFoundError) { /* Plan is gone */ }
        database?.close()
    }

    private fun debug(message: String) {
        if (config.debug) logger.info("[debug] {}", message)
    }
}
