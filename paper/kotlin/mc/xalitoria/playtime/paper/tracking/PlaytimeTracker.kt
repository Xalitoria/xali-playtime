package mc.xalitoria.playtime.paper.tracking

import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

/**
 * Watches the players who are online: a [Session] each, and a task on the player's own scheduler that looks at them every
 * `counting.check-interval`. The task runs where the player is (a region thread on Folia), which is the only place their
 * position may be read. An event handler that finds no session returns at once.
 */
class PlaytimeTracker(
    private val plugin: Plugin?,
    @Volatile var rules: Rules,
    private val isVanished: (Player) -> Boolean = { false },
    private val onAfkChange: (UUID, Boolean) -> Unit = { _, _ -> },
    private val isExempt: (Player) -> Boolean = { false },
    private val onExemptChange: (UUID, Boolean) -> Unit = { _, _ -> },
) {
    private val sessions = ConcurrentHashMap<UUID, Session>()
    private val tasks = ConcurrentHashMap<UUID, ScheduledTask>()

    val isEmpty: Boolean get() = sessions.isEmpty()
    val tracked: Collection<Session> get() = sessions.values

    fun session(uuid: UUID): Session? = sessions[uuid]

    /**
     * Starts watching [player]; [stored], [storedConnected] and [storedAfk] are the network-wide milliseconds the database already
     * has, and [storedServer], [storedServerConnected] and [storedServerAfk] are this server's own. Returns the session, or null
     * if they are watched already.
     */
    fun start(
        player: Player,
        stored: Long,
        storedConnected: Long,
        storedAfk: Long = 0,
        storedServer: Long = stored,
        storedServerConnected: Long = storedConnected,
        storedServerAfk: Long = storedAfk,
        vanished: Boolean = isVanished(player),
        exempt: Boolean = isExempt(player),
    ): Session? {
        val uuid = player.uniqueId
        val session = Session(
            uuid,
            stored,
            storedConnected,
            rules,
            now(),
            storedAfk,
            storedServer,
            storedServerConnected,
            storedServerAfk,
            name = player.name,
            vanished = vanished,
            exempt = exempt,
        )
        if (sessions.putIfAbsent(uuid, session) != null) return null
        val owner = plugin
        if (owner != null) {
            val ticks = max(1L, rules.checkInterval / MILLIS_PER_TICK)
            val task = player.scheduler.runAtFixedRate(
                owner,
                {
                    if (player.isOnline) {
                        session.name = player.name
                        session.vanished = isVanished(player)
                        val exemptNow = isExempt(player)
                        if (exemptNow != session.exempt) {
                            session.exempt = exemptNow
                            onExemptChange(session.player, exemptNow)
                        }
                        session.sample(now(), player.x, player.z, player.yaw, player.pitch, player.isInsideVehicle)?.let { onAfkChange(session.player, it) }
                    }
                },
                { if (sessions.remove(uuid, session)) tasks.remove(uuid)?.cancel() },
                ticks,
                ticks,
            )
            if (task == null) {
                sessions.remove(uuid, session)
                return null
            }
            tasks[uuid] = task
            // If stop() ran concurrently between putIfAbsent and tasks[uuid] = task, cancel the task now.
            if (sessions[uuid] !== session) {
                tasks.remove(uuid, task)
                task.cancel()
                return null
            }
        }
        return session
    }

    /** Registers a pre-built [session] directly (for unit tests without a Folia player scheduler). */
    internal fun trackForTest(session: Session) {
        sessions[session.player] = session
    }

    /**
     * Stops watching [uuid] and returns their session, or null if they weren't watched. [player] is given when they are
     * still there on their own thread, for one last look that credits the time since the last check.
     */
    fun stop(uuid: UUID, player: Player? = null): Session? {
        val session = sessions.remove(uuid) ?: return null
        tasks.remove(uuid)?.cancel()
        if (player != null && plugin != null) session.sample(now(), player.x, player.z, player.yaw, player.pitch, player.isInsideVehicle)
        session.finish(now())
        return session
    }

    /** Records that the player [uuid] did [activity]; nothing happens for a player who isn't watched. */
    fun mark(uuid: UUID, activity: Activity) {
        val session = sessions[uuid] ?: return
        session.mark(activity, now())?.let { onAfkChange(uuid, it) }
    }

    /** Stops every watch, for when the plugin stops; the sessions are returned so the time can be saved. */
    fun stopAll(): List<Session> {
        val all = sessions.values.toList()
        sessions.clear()
        tasks.values.forEach { it.cancel() }
        tasks.clear()
        all.forEach { it.finish(now()) }
        return all
    }

    companion object {
        private const val MILLIS_PER_TICK = 50L

        /** A clock that only goes forward, in milliseconds; all of a session's times are on it. */
        fun now(): Long = System.nanoTime() / 1_000_000
    }
}
