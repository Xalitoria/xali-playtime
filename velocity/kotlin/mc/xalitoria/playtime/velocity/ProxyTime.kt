package mc.xalitoria.playtime.velocity

import com.xalitoria.util.time.PeriodClock

/** The clock the day and the week of the proxy's pages and values follow, set when the configuration is read (see [ProxyConfig.clock]). */
object ProxyTime {
    @Volatile
    var clock: PeriodClock = PeriodClock()
}
