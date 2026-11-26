package mc.xalitoria.playtime.velocity

import com.velocitypowered.api.proxy.ProxyServer
import org.slf4j.Logger
import java.nio.file.Path
import kotlin.io.path.createDirectories

/**
 * The proxy end of XaliPlaytime: it counts nothing and relays nothing. The servers write the play time to a shared database,
 * and when Plan's web server runs on this proxy this adds it up for Plan's network pages: the time of the whole network, what
 * each server contributes, the most active players, and on a player's page the time over every server (see [ProxyPlanExtension]).
 *
 * Without Plan there is nothing to do, and the plugin says so and stays idle. A database that can't be reached leaves the pages
 * off, with the reason in the log.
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
            return logger.info("Plan's pages, XaliStaff values and admin.enable are all off or missing, so there is nothing for this plugin to do")
        }
        try {
            database = PlaytimeDatabase.connect(config.database, dataDirectory, writable = config.admin.enable)
        } catch (e: Exception) {
            val why = generateSequence<Throwable>(e) { it.cause }.last().message ?: e.javaClass.simpleName
            return logger.warn("The play time database can't be reached ({}), so the Plan pages, XaliStaff values and commands are off: check `database` in config.yml", why)
        }
        if (pages) {
            try {
                hook = PlanHook(logger, { config.plan }, ::debug).also { it.hook() }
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
            proxy.commandManager.register(
                proxy.commandManager.metaBuilder(AdminCommand.LABEL).aliases(*AdminCommand.ALIASES).plugin(plugin).build(),
                AdminCommand(proxy, plugin),
            )
        }
    }

    override fun close() {
        if (config.admin.enable) proxy.commandManager.unregister(AdminCommand.LABEL)
        try { PlaytimeStaffValues.Hook.unregister() } catch (_: Throwable) { /* XaliStaff is gone */ }
        try { hook?.unhook() } catch (e: NoClassDefFoundError) { /* Plan is gone */ }
        database?.close()
    }

    private fun debug(message: String) {
        if (config.debug) logger.info("[debug] {}", message)
    }
}
