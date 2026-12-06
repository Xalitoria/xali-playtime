package mc.xalitoria.playtime.paper.tracking

import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The active time one player has earned, the time they were AFK, and how long they have been connected.
 *
 * Nothing here looks at the server: [mark] says something happened and [sample] says where the player is, so the rules
 * run (and are tested) without one. A player costs a few fields, an event handler costs one short lock, and a check
 * costs a handful of arithmetic operations. There is no per-move work: movement is not read from move events but from
 * the player's key presses ([Activity.INPUT]) and from a look at where they are every [Rules.checkInterval].
 *
 * Every activity keeps the player active for [Rules.afkThreshold] after it, so the active time is the union of those
 * periods. Every other moment they are connected is AFK time, so active plus AFK is the time connected. With
 * [Rules.machines] on, time is held back until a window has been judged by [Rules.isHuman], and what a failing window
 * earned is counted as AFK time, since nobody was playing. With it off, time counts as it passes.
 *
 * Any thread may call anything: activity arrives on the player's thread, but also from chat's own, and the totals are
 * read when they are saved.
 */
class Session(
    val player: UUID,
    /** Network-wide active milliseconds the database held at the last [synced]; starts as what it held when the player arrived. */
    stored: Long,
    /** Network-wide connected milliseconds the database held at the last [synced]; starts as what it held when the player arrived. */
    storedConnected: Long,
    private val rules: Rules,
    start: Long,
    /** Network-wide AFK milliseconds the database held when the player arrived. */
    storedAfk: Long = 0,
    /** Local server active milliseconds the database held when the player arrived. */
    storedServer: Long = stored,
    /** Local server connected milliseconds the database held when the player arrived. */
    storedServerConnected: Long = storedConnected,
    /** Local server AFK milliseconds the database held when the player arrived. */
    storedServerAfk: Long = storedAfk,
    /** Snapshot of the player's username updated on their owning region thread (safe to read off-thread). */
    @Volatile var name: String = "",
    /** Snapshot of whether the player is vanished, updated on their owning region thread (safe to read off-thread). */
    @Volatile var vanished: Boolean = false,
    /** Snapshot of whether the player is left off the leaderboards, updated on their owning region thread. */
    @Volatile var exempt: Boolean = false,
) {
    /** Set while a save of this player's time is under way, so that a second one is not started on top of it. */
    val saving = AtomicBoolean()

    /** What passed the judge and has not been handed to [take] yet. */
    private val committed = AtomicLong()

    /** AFK time that has been worked out and has not been handed to [takeAfk] yet. */
    private val afkCommitted = AtomicLong()

    @Volatile
    private var stored = stored

    @Volatile
    private var storedAfk = storedAfk

    @Volatile
    private var storedConnected = storedConnected

    @Volatile
    private var storedServer = storedServer

    @Volatile
    private var storedServerAfk = storedServerAfk

    @Volatile
    private var storedServerConnected = storedServerConnected

    private var connectedSyncedAt = start
    private var connectedSaved = start

    // The current stretch of activity: from when it began to when it ends unless there is more, and how much of it has
    // been counted. The arrival is the first activity: someone just connected.
    private var stretchStart = start
    private var activeUntil = start + rules.afkThreshold
    private var creditedTo = start

    // AFK time has been counted up to here: the gaps between stretches, and what has passed since the last one ended.
    private var afkTo = start
    // Tracks the last reported AFK state so callers can emit AFK transition events without polling.
    private var reportedAfk = false

    // The window being judged: when it began, what it earned, and the kinds of activity and the area it covered.
    private var windowStart = start
    private var windowCredit = 0L
    private var kinds = 0

    // Which way the player faced at the last sample, to tell that they looked around.
    private var hasPosition = false
    private var x = 0.0
    private var z = 0.0
    private var yaw = 0f
    private var pitch = 0f
    private var minX = 0.0
    private var maxX = 0.0
    private var minZ = 0.0
    private var maxZ = 0.0

    /** Records that [activity] happened at [now]. Returns `false` if the player just returned from AFK, or null if unchanged. */
    @Synchronized
    fun mark(activity: Activity, now: Long): Boolean? {
        kinds = kinds or activity.bit
        if (now > activeUntil) {
            // The last stretch ended with nothing after it: count what is left of it and the time AFK since, and begin another.
            credit(activeUntil)
            creditIdle(now)
            stretchStart = now
            creditedTo = now
        }
        activeUntil = max(activeUntil, now + rules.afkThreshold)
        return checkAfkTransition(now)
    }

    /**
     * A look at the player at [now]: where they are and which way they face ([riding] when they sit in a vehicle, whose
     * turns are not theirs). Counts the active time up to [now], and judges the window when it ends.
     * Returns the new AFK state (`true` = became AFK, `false` = returned active) only when it flipped, else null.
     */
    @Synchronized
    fun sample(now: Long, x: Double, z: Double, yaw: Float, pitch: Float, riding: Boolean): Boolean? {
        if (hasPosition) {
            if (!riding && (angle(yaw, this.yaw) > TURN || abs(pitch - this.pitch) > TURN)) mark(Activity.LOOK, now)
            minX = min(minX, x); maxX = max(maxX, x)
            minZ = min(minZ, z); maxZ = max(maxZ, z)
        } else {
            hasPosition = true
            resetArea(x, z)
        }
        this.x = x
        this.z = z
        this.yaw = yaw
        this.pitch = pitch

        credit(now)
        if (rules.machines && now - windowStart >= rules.window) judge(now)
        return checkAfkTransition(now)
    }

    private fun checkAfkTransition(now: Long): Boolean? {
        val afkNow = now > activeUntil
        if (afkNow == reportedAfk) return null
        reportedAfk = afkNow
        return afkNow
    }

    /** Judges what is left of the window when the player leaves or the plugin stops, after one last [sample]. */
    @Synchronized
    fun finish(now: Long) {
        credit(now)
        if (rules.machines && windowCredit > 0) judge(now)
    }

    /** Counts as AFK the time between the end of the last stretch of activity and [now] that was not counted yet. */
    private fun creditIdle(now: Long) {
        val from = max(afkTo, activeUntil)
        if (now <= from) return
        afkCommitted.addAndGet(now - from)
        afkTo = now
    }

    /** Counts the active time of this stretch that has passed by [now] and was not counted yet, and the AFK time after it. */
    private fun credit(now: Long) {
        creditIdle(now)
        val to = min(now, activeUntil)
        val from = max(creditedTo, stretchStart)
        if (to <= from) return
        creditedTo = to
        if (rules.machines) windowCredit += to - from else committed.addAndGet(to - from)
    }

    private fun judge(now: Long) {
        val spread = max(maxX - minX, maxZ - minZ)
        if (windowCredit > 0) {
            // What a window that fails earned was spent by something that was not playing: it is AFK time, not nothing.
            if (rules.isHuman(kinds, confined = spread <= rules.radius)) committed.addAndGet(windowCredit) else afkCommitted.addAndGet(windowCredit)
        }
        windowCredit = 0
        kinds = 0
        windowStart = now
        // The next window is measured from where the player stands now, not from the whole path of this one.
        resetArea(x, z)
    }

    private fun resetArea(x: Double, z: Double) {
        minX = x; maxX = x; minZ = z; maxZ = z
    }

    /** Hands over the time that has passed the judge since the last call, in milliseconds, to be saved. */
    fun take(): Long = committed.getAndSet(0)

    /** Hands back time that [take] returned but could not be saved. */
    fun giveBack(millis: Long) {
        committed.addAndGet(millis)
    }

    /** Hands over the AFK time that has been worked out since the last call, in milliseconds, to be saved. */
    fun takeAfk(): Long = afkCommitted.getAndSet(0)

    /** Hands back AFK time that [takeAfk] returned but could not be saved. */
    fun giveBackAfk(millis: Long) {
        afkCommitted.addAndGet(millis)
    }

    /**
     * What the player has earned that [take] has not handed over, as it stands at [now]: what passed the judge, the window
     * being judged and the stretch of activity since the last [sample]. A window that fails will not count in the end, so this is
     * the most the player will have, which is what "how far am I" wants between two saves.
     */
    @Synchronized
    fun pending(now: Long): Long {
        val to = min(now, activeUntil)
        val from = max(creditedTo, stretchStart)
        val running = if (to > from) to - from else 0
        return committed.get() + windowCredit + running
    }

    /** What an online player has across the network at [now]: what the database held at the last [synced] plus [pending]. */
    fun estimate(now: Long): Long = stored + pending(now)

    /** What an online player has on this server at [now]: what the database held for this server at the last [synced] plus [pending]. */
    fun serverEstimate(now: Long): Long = storedServer + pending(now)

    /** The AFK time that [takeAfk] has not handed over, as it stands at [now]: what was worked out and the time since the last activity. */
    @Synchronized
    fun pendingAfk(now: Long): Long = afkCommitted.get() + max(0, now - max(afkTo, activeUntil))

    /** The AFK time an online player has across the network at [now]: what the database held at the last [synced] plus [pendingAfk]. */
    fun afk(now: Long): Long = storedAfk + pendingAfk(now)

    /** The AFK time an online player has on this server at [now]: what the database held for this server at the last [synced] plus [pendingAfk]. */
    fun serverAfk(now: Long): Long = storedServerAfk + pendingAfk(now)

    /** What an online player has played across the network at [now]: active and AFK time together. */
    @Synchronized
    fun played(now: Long): Long = stored + pending(now) + storedAfk + pendingAfk(now)

    /** What an online player has played on this server at [now]: active and AFK time together. */
    @Synchronized
    fun serverPlayed(now: Long): Long = storedServer + pending(now) + storedServerAfk + pendingAfk(now)

    /** Connected milliseconds that [takeConnected] has not handed over yet. */
    @Synchronized
    fun unsavedConnected(now: Long): Long = max(0, now - connectedSaved)

    /** Whether the player has done nothing for longer than [Rules.afkThreshold] at [now]. */
    @Synchronized
    fun isAfk(now: Long): Boolean = now > activeUntil

    /** Hands over the connected time that has passed since the last call, in milliseconds, to be saved. */
    @Synchronized
    fun takeConnected(now: Long): Long {
        val passed = max(0, now - connectedSaved)
        connectedSaved = now
        return passed
    }

    /** Hands back connected time that [takeConnected] returned but could not be saved. */
    @Synchronized
    fun giveBackConnected(millis: Long) {
        connectedSaved -= millis
    }

    /** Connected milliseconds across the network at [now]: what the database held at the last [synced] and the time since. */
    @Synchronized
    fun connected(now: Long): Long = storedConnected + max(0, now - connectedSyncedAt)

    /** Connected milliseconds on this server at [now]: what the database held for this server at the last [synced] and the time since. */
    @Synchronized
    fun serverConnected(now: Long): Long = storedServerConnected + max(0, now - connectedSyncedAt)

    /**
     * What the database holds after the last save: network ([total], [afk], [connected]) and local server
     * ([serverTotal], [serverAfk], [serverConnected]) milliseconds; also picks up what other servers or an admin changed.
     * [serverConnected] is ignored unless [connected] is given with it.
     */
    @Synchronized
    fun synced(
        total: Long,
        afk: Long,
        connected: Long? = null,
        serverTotal: Long = total,
        serverAfk: Long = afk,
        serverConnected: Long? = connected,
    ) {
        stored = total
        storedAfk = afk
        storedServer = serverTotal
        storedServerAfk = serverAfk
        // Both connected baselines share one timestamp, so the server's is taken only together with the network's.
        if (connected != null) {
            storedConnected = connected
            if (serverConnected != null) storedServerConnected = serverConnected
            connectedSyncedAt = connectedSaved
        }
    }

    /**
     * Updates network baselines from the database after a local save while advancing local-server baselines by the
     * just-committed deltas (avoiding a full per-server `TimelineTable` `SUM` query on every periodic save).
     */
    @Synchronized
    fun syncedLocalDelta(
        total: Long,
        afk: Long,
        connected: Long,
        deltaActive: Long,
        deltaAfk: Long,
        deltaConnected: Long,
        proxyMode: Boolean,
    ) {
        stored = total
        storedAfk = afk
        storedConnected = connected
        if (proxyMode) {
            storedServer += deltaActive
            storedServerAfk += deltaAfk
            storedServerConnected += deltaConnected
        } else {
            storedServer = total
            storedServerAfk = afk
            storedServerConnected = connected
        }
        connectedSyncedAt = connectedSaved
    }

    /**
     * Drops everything earned or unjudged so far and restarts the clocks from [now], keeping whether the player is currently
     * AFK; for a reset or purge while they are online so no pre-reset time leaks into the next save.
     */
    @Synchronized
    fun discardPending(now: Long) {
        discardPendingUpTo(cutoff = now, now = now)
    }

    /**
     * Drops pending/unjudged time earned before [cutoff] while preserving time earned between [cutoff] and [now]
     * (for remote resets/purges whose Redis notification may arrive slightly after the database operation).
     */
    @Synchronized
    fun discardPendingUpTo(cutoff: Long, now: Long) {
        val boundary = min(cutoff, now)
        committed.set(0)
        afkCommitted.set(0)
        windowCredit = 0
        if (boundary >= now) {
            kinds = 0
            windowStart = now
            stretchStart = now
            creditedTo = now
            afkTo = now
            connectedSaved = now
            connectedSyncedAt = now
            resetArea(x, z)
        } else {
            windowStart = max(windowStart, boundary)
            stretchStart = max(stretchStart, boundary)
            creditedTo = boundary
            afkTo = boundary
            connectedSaved = boundary
            connectedSyncedAt = boundary
            credit(now)
        }
    }

    /** Active milliseconds in total: what the database held at the last [synced] and what is waiting to be saved. */
    fun total(): Long = stored + committed.get()

    private fun angle(a: Float, b: Float): Float {
        val difference = abs(a - b) % 360f
        return if (difference > 180f) 360f - difference else difference
    }

    companion object {
        /** Degrees the view has to turn to count as looking around. */
        private const val TURN = 1f
    }
}
