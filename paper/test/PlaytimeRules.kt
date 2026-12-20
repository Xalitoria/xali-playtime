import mc.xalitoria.playtime.paper.tracking.Activity
import mc.xalitoria.playtime.paper.tracking.Rules
import mc.xalitoria.playtime.paper.tracking.Session
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** How active time is counted, driven by hand with a clock that only moves when the test says so. */
class PlaytimeRules {
    private val second = 1000L
    private val rules = Rules(afkThreshold = 30 * second, checkInterval = 5 * second, machines = true, window = 120 * second, radius = 6.0, minVariety = 2)
    private val noMachines = rules.copy(machines = false)

    private fun session(rules: Rules, stored: Long = 0) = Session(UUID.randomUUID(), stored, 0, rules, start = 0)

    /**
     * Plays [seconds] seconds, a check every 5. [act] says what the player does at second t (the clock has reached it),
     * [at] where they are: x, z, yaw, pitch.
     */
    private fun Session.play(
        seconds: Int,
        from: Int = 0,
        riding: Boolean = false,
        at: (Int) -> List<Double> = { [0.0, 0.0, 0.0, 0.0] },
        act: Session.(Int) -> Unit = {},
    ) {
        for (t in from + 5..from + seconds step 5) {
            act(t)
            val [x, z, yaw, pitch] = at(t)
            sample(t * second, x, z, yaw.toFloat(), pitch.toFloat(), riding)
        }
    }

    private fun Session.did(t: Int, vararg kinds: Activity) = kinds.forEach { mark(it, t * second) }

    /** Walking about and looking around: keys every 10 seconds, the view turning, a new place each time. */
    private fun Session.walk(seconds: Int, from: Int = 0) = play(
        seconds, from,
        at = { t -> [t * 0.5, 0.0, t * 7.0 % 360 - 180, 0.0] },
        act = { t -> if (t % 10 == 0) did(t, INPUT) },
    )

    @Test
    fun `a player who plays earns all of the time`() {
        val s = session(rules)
        s.walk(120)
        assertEquals(120 * second, s.take())
        assertEquals(0, s.take(), "what was taken is gone")
    }

    @Test
    fun `time is held back until the window is judged`() {
        val s = session(rules)
        s.walk(60)
        assertEquals(0, s.take())
        assertEquals(0, s.total())
        s.walk(60, from = 60)
        assertEquals(120 * second, s.total())
    }

    @Test
    fun `a player who stops doing anything stops earning after the threshold`() {
        val s = session(noMachines)
        s.play(120)
        // The arrival was the last activity: 30 seconds of the 120 count.
        assertEquals(30 * second, s.take())
    }

    @Test
    fun `being AFK for less than the threshold costs nothing`() {
        val s = session(noMachines)
        // Active at 0 and 25, 25 and 50: never 30 seconds without a sign.
        s.play(60, act = { t -> if (t % 25 == 0) did(t, INPUT) })
        assertEquals(60 * second, s.take())
    }

    @Test
    fun `a break is not counted and play after it is`() {
        val s = session(noMachines)
        s.play(60, act = { t -> if (t == 10) did(t, CHAT) })
        // Active until second 10, then 30 seconds of grace: 40 of the first 60.
        assertEquals(40 * second, s.take())
        s.play(60, from = 60, act = { t -> if (t == 100) did(t, CHAT) })
        // Nothing until 100, and the 20 seconds from 100 to the end. Nothing is counted back from the action itself.
        assertEquals(20 * second, s.take())
    }

    @Test
    fun `an action at the end of a silent stretch does not make the stretch active`() {
        val s = session(noMachines)
        s.play(100)
        assertEquals(30 * second, s.take())
        s.mark(CHAT, 100 * second)
        s.sample(100 * second, 0.0, 0.0, 0f, 0f, false)
        assertEquals(0, s.take())
        s.sample(110 * second, 0.0, 0.0, 0f, 0f, false)
        assertEquals(10 * second, s.take())
    }

    @Test
    fun `a water stream earns nothing`() {
        val s = session(rules)
        // Pushed along a block a second with the view fixed and no key touched.
        s.play(600, at = { t -> [t * 1.0, 0.0, 90.0, 0.0] })
        assertEquals(0, s.take())
    }

    @Test
    fun `a bot that toggles one key in a pen earns nothing`() {
        val s = session(rules)
        s.play(600, act = { t -> if (t % 10 == 0) did(t, INPUT) })
        assertEquals(0, s.take())
    }

    @Test
    fun `an auto-clicker earns nothing`() {
        val s = session(rules)
        s.play(600, act = { t -> did(t, INTERACT) })
        assertEquals(0, s.take())
    }

    @Test
    fun `pressing keys and turning in a pen earns nothing`() {
        val s = session(rules)
        s.play(
            600,
            at = { t -> [1.0, 1.0, t * 3.0 % 360, 0.0] },
            act = { t -> if (t % 10 == 0) did(t, INPUT) },
        )
        assertEquals(0, s.take(), "keys and a turning view are what a machine in a pen does too")
    }

    @Test
    fun `standing still and chatting while looking around earns`() {
        val s = session(rules)
        s.play(
            120,
            at = { t -> [1.0, 1.0, t * 3.0 % 360, 0.0] },
            act = { t -> if (t % 20 == 0) did(t, CHAT) },
        )
        assertEquals(120 * second, s.take())
    }

    @Test
    fun `building in one spot earns`() {
        val s = session(rules)
        s.play(120, at = { t -> [0.0, 0.0, t * 3.0 % 360, 0.0] }, act = { t -> if (t % 5 == 0) did(t, BLOCK, INVENTORY) })
        assertEquals(120 * second, s.take())
    }

    @Test
    fun `a boat that turns by itself is not the player looking around`() {
        val s = session(rules)
        s.play(120, riding = true, at = { t -> [t * 2.0, 0.0, t * 20.0 % 360, 0.0] })
        assertEquals(0, s.take())
    }

    @Test
    fun `the view turning the short way round counts as a small turn`() {
        val s = session(noMachines)
        // 359.9 to 0.1 is a fifth of a degree, not a whole circle: no look, so the AFK threshold ends the time.
        s.play(60, at = { t -> [0.0, 0.0, if (t % 10 == 0) 359.9 else 0.1, 0.0] })
        assertEquals(30 * second, s.take())
    }

    @Test
    fun `a long silence is counted only as far as the threshold`() {
        val s = session(noMachines)
        s.sample(5 * second, 0.0, 0.0, 0f, 0f, false)
        s.mark(CHAT, 590 * second)
        s.sample(600 * second, 0.0, 0.0, 0f, 0f, false)
        // The 30 seconds after the arrival, and the 10 after the chat.
        assertEquals(30 * second + 10 * second, s.take())
    }

    @Test
    fun `leaving judges the part of a window that is left`() {
        val s = session(rules)
        s.walk(60)
        s.finish(60 * second)
        assertEquals(60 * second, s.take())
        val bot = session(rules)
        bot.play(60, act = { t -> did(t, INTERACT) })
        bot.finish(60 * second)
        assertEquals(0, bot.take())
    }

    @Test
    fun `time that could not be saved comes back`() {
        val s = session(rules, stored = 10 * second)
        s.walk(120)
        assertEquals(130 * second, s.total())
        val taken = s.take()
        s.giveBack(taken)
        assertEquals(130 * second, s.total())
        s.take()
        s.synced(500 * second, 0)
        assertEquals(500 * second, s.total(), "the database knows what other servers added")
    }

    @Test
    fun `a window judges on its own, not on the one before`() {
        val s = session(rules)
        s.play(120, act = { t -> did(t, INTERACT) })
        assertEquals(0, s.take())
        s.walk(120, from = 120)
        assertEquals(120 * second, s.take())
    }

    @Test
    fun `rules with machines off accept anything`() {
        assertTrue(noMachines.isHuman(0, confined = true))
        assertFalse(rules.isHuman(0, confined = false))
        assertFalse(rules.isHuman(Activity.INPUT.bit, confined = false), "one kind is a repeated thing")
        assertTrue(rules.isHuman(Activity.INPUT.bit or Activity.LOOK.bit, confined = false))
        assertFalse(rules.isHuman(Activity.INPUT.bit or Activity.LOOK.bit, confined = true))
        assertFalse(rules.isHuman(Activity.LOOK.bit or Activity.INTERACT.bit, confined = true))
        assertTrue(rules.isHuman(Activity.LOOK.bit or Activity.CHAT.bit, confined = true))
        assertTrue(rules.isHuman(Activity.INPUT.bit or Activity.LOOK.bit or Activity.INTERACT.bit, confined = true))
    }

    @Test
    fun `riding in a vehicle loop does not expand movement bounds to pass as unconfined`() {
        val s = session(rules)
        s.play(
            120,
            riding = true,
            at = { t -> [t * 5.0, t * 5.0, t * 20.0 % 360, 0.0] },
            act = { t -> if (t % 10 == 0) did(t, INPUT, INTERACT) },
        )
        assertEquals(0, s.take())
    }

    @Test
    fun `pending is what a player has earned right now, before any window is judged`() {
        val s = session(rules)
        s.walk(60)
        assertEquals(0, s.take(), "the window is 2 minutes, so nothing has passed the judge")
        s.walk(60, from = 60)
        assertEquals(120 * second, s.take())

        val running = session(rules)
        running.walk(60)
        assertEquals(60 * second, running.pending(60 * second))
        assertEquals(60 * second + 5 * second, running.pending(65 * second), "the stretch since the last look counts too")
        // The last activity was at second 60 and keeps the player active until 90.
        assertEquals(90 * second, running.pending(200 * second))
        assertEquals(90 * second, running.estimate(200 * second))
    }

    @Test
    fun `pending carries what was committed and not yet handed over`() {
        val s = session(rules, stored = 10 * second)
        s.walk(120)
        assertEquals(120 * second, s.pending(120 * second))
        assertEquals(130 * second, s.estimate(120 * second))
        s.take()
        assertEquals(0, s.pending(120 * second))
    }

    @Test
    fun `a player is AFK after the threshold and active again with the next sign of play`() {
        val s = session(rules)
        assertFalse(s.isAfk(10 * second), "arriving is the first activity")
        assertFalse(s.isAfk(29 * second))
        assertTrue(s.isAfk(31 * second))
        s.did(100, CHAT)
        assertFalse(s.isAfk(120 * second))
        assertTrue(s.isAfk(131 * second))
    }

    @Test
    fun `time with no sign of play is AFK time, and active plus AFK is the time connected`() {
        val s = session(noMachines)
        s.play(120)
        // The arrival kept the player active for 30 seconds; the other 90 were AFK.
        assertEquals(30 * second, s.take())
        assertEquals(90 * second, s.takeAfk())
        assertEquals(0, s.takeAfk(), "what was taken is gone")
    }

    @Test
    fun `AFK time is counted between stretches of activity and not twice`() {
        val s = session(noMachines)
        s.play(60)
        s.did(100, CHAT)
        s.play(60, from = 100)
        s.finish(160 * second)
        // Active 0-30 (the arrival) and 100-130 (the chat); AFK in between, 30-100, and after the chat, 130-160.
        assertEquals(60 * second, s.take())
        assertEquals(100 * second, s.takeAfk())
    }

    @Test
    fun `a window that fails is AFK time, so nothing is lost between the two`() {
        val bot = session(rules)
        bot.play(120, act = { t -> did(t, INTERACT) })
        bot.finish(120 * second)
        assertEquals(0, bot.take())
        assertEquals(120 * second, bot.takeAfk(), "what the machine earned was not played")
        assertEquals(120 * second, bot.connected(120 * second))
    }

    @Test
    fun `AFK time that is pending shows what has passed since the last sign of play`() {
        val s = session(noMachines, stored = 0)
        s.play(10)
        assertEquals(0, s.pendingAfk(10 * second))
        // The arrival keeps the player active until second 30.
        assertEquals(20 * second, s.pendingAfk(50 * second))
        assertEquals(30 * second, s.estimate(50 * second))
        assertEquals(50 * second, s.played(50 * second))
        val taken = s.takeAfk()
        assertEquals(0, taken)
        s.giveBackAfk(7 * second)
        assertEquals(27 * second, s.pendingAfk(50 * second), "what could not be saved comes back")
    }

    @Test
    fun `the AFK time the database holds is what an online player has to begin with`() {
        val s = Session(UUID.randomUUID(), 0, 0, noMachines, start = 0, storedAfk = 40 * second)
        assertEquals(40 * second, s.afk(0))
        assertEquals(70 * second, s.afk(60 * second), "30 seconds of arrival, then 30 AFK")
        s.takeAfk()
        s.synced(100 * second, 500 * second)
        assertEquals(500 * second, s.afk(0))
    }

    @Test
    fun `connected time passes whether the player plays or not and is handed over once`() {
        val s = Session(UUID.randomUUID(), 0, storedConnected = 5 * second, rules, start = 0)
        assertEquals(15 * second, s.connected(10 * second))
        assertEquals(10 * second, s.takeConnected(10 * second))
        assertEquals(0, s.takeConnected(10 * second))
        assertEquals(4 * second, s.unsavedConnected(14 * second))
        val taken = s.takeConnected(20 * second)
        s.giveBackConnected(taken)
        assertEquals(10 * second, s.takeConnected(20 * second), "what could not be saved is handed over again")
        assertEquals(25 * second, s.connected(20 * second))
        s.synced(0, 0, connected = 100 * second)
        assertEquals(100 * second, s.connected(20 * second), "synced brings connected in line with the database")
    }

    @Test
    fun `discarding pending time drops unjudged work and restarts clocks without flipping AFK state`() {
        val active = session(rules, stored = 10 * second)
        active.walk(60)
        assertEquals(60 * second, active.pending(60 * second))
        active.discardPending(60 * second)
        active.synced(0, 0, 0)
        assertEquals(0, active.pending(60 * second))
        assertEquals(0, active.pendingAfk(60 * second))
        assertEquals(0, active.connected(60 * second))
        assertFalse(active.isAfk(60 * second))
        active.finish(60 * second)
        assertEquals(0, active.take(), "pre-reset window does not leak into the next save")
        assertEquals(0, active.takeAfk())

        val idle = session(noMachines)
        idle.play(60)
        assertTrue(idle.isAfk(60 * second))
        idle.discardPending(60 * second)
        idle.synced(0, 0, 0)
        assertTrue(idle.isAfk(60 * second))
        assertEquals(0, idle.pendingAfk(60 * second))
        assertEquals(10 * second, idle.pendingAfk(70 * second))
        assertEquals(0, idle.pending(70 * second))
    }

    @Test
    fun `a session in proxy mode tracks local server active and AFK time separately from network totals`() {
        val s = Session(
            player = UUID.randomUUID(),
            stored = 100 * second,
            storedConnected = 150 * second,
            rules = noMachines,
            start = 0,
            storedAfk = 50 * second,
            storedServer = 20 * second,
            storedServerConnected = 30 * second,
            storedServerAfk = 10 * second,
        )
        // Plays 60s with no activity after arrival: 30s active + 30s AFK earned on this server.
        s.play(60)
        assertEquals(130 * second, s.estimate(60 * second), "network active adds pending")
        assertEquals(80 * second, s.afk(60 * second), "network AFK adds pending AFK")
        assertEquals(210 * second, s.played(60 * second), "network total is active + AFK")
        assertEquals(210 * second, s.connected(60 * second), "network connected adds elapsed")

        assertEquals(50 * second, s.serverEstimate(60 * second), "local server active starts from local base")
        assertEquals(40 * second, s.serverAfk(60 * second), "local server AFK starts from local base")
        assertEquals(90 * second, s.serverPlayed(60 * second), "local server total is local active + local AFK")
        assertEquals(90 * second, s.serverConnected(60 * second), "local server connected starts from local base")

        // After save and sync (including time another server might have added to the network total):
        assertEquals(30 * second, s.take())
        assertEquals(30 * second, s.takeAfk())
        assertEquals(60 * second, s.takeConnected(60 * second))
        s.synced(
            total = 200 * second,
            afk = 90 * second,
            connected = 290 * second,
            serverTotal = 50 * second,
            serverAfk = 40 * second,
            serverConnected = 90 * second,
        )
        assertEquals(200 * second, s.estimate(60 * second))
        assertEquals(90 * second, s.afk(60 * second))
        assertEquals(290 * second, s.connected(60 * second))
        assertEquals(50 * second, s.serverEstimate(60 * second))
        assertEquals(40 * second, s.serverAfk(60 * second))
        assertEquals(90 * second, s.serverConnected(60 * second))
    }

    @Test
    fun `sample and mark report AFK transitions only when state actually flips`() {
        val s = session(noMachines)
        // Still active within 30s grace window.
        assertEquals(null, s.sample(10 * second, 0.0, 0.0, 0f, 0f, false))
        // Crosses threshold -> flips to AFK (true) once.
        assertEquals(true, s.sample(35 * second, 0.0, 0.0, 0f, 0f, false))
        // Subsequent AFK samples do not re-emit.
        assertEquals(null, s.sample(45 * second, 0.0, 0.0, 0f, 0f, false))
        // Activity flips back to active (false) once.
        assertEquals(false, s.mark(CHAT, 50 * second))
        assertEquals(null, s.mark(CHAT, 55 * second))
    }

    @Test
    fun `discardPendingUpTo drops pre-cutoff work while preserving time earned after a delayed remote reset`() {
        val s = session(noMachines, stored = 100 * second)
        // Active from 0..100s via chat every 20s.
        s.play(100, act = { t -> if (t % 20 == 0) did(t, CHAT) })
        assertEquals(100 * second, s.pending(100 * second))
        // Remote reset occurred at t=80s, Redis delivered at t=100s -> keep only the 20s earned in [80s, 100s].
        s.discardPendingUpTo(cutoff = 80 * second, now = 100 * second)
        s.synced(0, 0, 0)
        assertEquals(20 * second, s.pending(100 * second))
        assertEquals(20 * second, s.take())
        assertEquals(20 * second, s.takeConnected(100 * second))
    }
}
