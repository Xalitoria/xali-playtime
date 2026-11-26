package mc.xalitoria.playtime.paper.external

import mc.xalitoria.playtime.paper.XaliPlaytime
import mc.xalitoria.playtime.paper.tracking.PlaytimeTracker
import mc.xalitoria.playtime.paper.tracking.Session
import me.clip.placeholderapi.expansion.PlaceholderExpansion
import com.xalitoria.util.time.Period
import org.bukkit.OfflinePlayer
import java.util.Locale

/**
 * `%xaliplaytime_...%`. Everything is answered from memory (the leaderboards as of their last refresh, what the server
 * has counted for a player who is online, and what the database held of one who is not as of the last time it was read in the
 * background), never from the database, since placeholders are asked for on a region thread. For a player who is not online the
 * time is empty until the first read is done, and 0 for one who has never played.
 *
 * - `active`, `active_formatted`: active seconds, and the same in words. `afk`, `afk_formatted`: the same for the time spent AFK.
 *   `total`, `total_formatted`: the same for active and AFK time together. `connected`, `connected_formatted`: the same for the time connected.
 * - `is_afk`: `true` or `false`, whether the player is AFK right now.
 * - `active_<period>`, `active_<period>_formatted`: the active seconds in that period, and the same in words. Read from the database like the time
 *   of a player who is not online, so up to a minute behind what an online player has earned.
 * - `position`, `position_<period>`: the place on the leaderboard of that period; empty when not on it.
 * - `top_<period>_<n>_name`, `_time` (seconds), `_time_formatted`, `_position`: place n (from 1) of that leaderboard. `top_<n>_...` is of all time.
 *
 * A `<period>` is on the server's clock (`leaderboard.time-zone`): `day`, `week`, `month` and `year` are the current calendar day, week (by the
 * `leaderboard.week-starts-on`), month and year; `rolling_day`, `rolling_week`, `rolling_month` and `rolling_year` are the last 24 hours and the
 * last 7, 30 and 365 days; `all` is all time. The calendar boards start over at midnight.
 */
class PlaytimeExpansion(private val plugin: XaliPlaytime) : PlaceholderExpansion() {
    override fun getIdentifier() = "xaliplaytime"
    override fun getAuthor() = "audizian"
    override fun getVersion() = plugin.pluginMeta.version
    override fun persist() = true

    override fun onRequest(player: OfflinePlayer?, params: String): String? {
        val service = plugin.service
        val key = params.lowercase(Locale.ROOT)
        if (key.startsWith("top_")) return top(key.removePrefix("top_"))

        val uuid = player?.uniqueId ?: return ""
        val session = service.tracker.session(uuid)
        val now = PlaytimeTracker.now()
        return when (key) {
            "active" -> active(uuid, session, now)?.let { (it / 1000).toString() }.orEmpty()
            "active_formatted" -> active(uuid, session, now)?.let { service.words(it / 1000) }.orEmpty()
            "afk" -> afk(uuid, session, now)?.let { (it / 1000).toString() }.orEmpty()
            "afk_formatted" -> afk(uuid, session, now)?.let { service.words(it / 1000) }.orEmpty()
            "total" -> total(uuid, session, now)?.let { (it / 1000).toString() }.orEmpty()
            "total_formatted" -> total(uuid, session, now)?.let { service.words(it / 1000) }.orEmpty()
            "connected" -> connected(uuid, session, now)?.let { (it / 1000).toString() }.orEmpty()
            "connected_formatted" -> connected(uuid, session, now)?.let { service.words(it / 1000) }.orEmpty()
            "is_afk" -> (session?.isAfk(now) ?: false).toString()
            "position" -> position(uuid, Period.ALL)
            else -> when {
                key.startsWith("position_") -> Period.parse(key.removePrefix("position_"))?.let { position(uuid, it) }
                key.startsWith("active_") -> inPeriod(uuid, session, now, key.removePrefix("active_"))
                else -> null
            }
        }
    }

    /** `active_<period>` and `active_<period>_formatted`: empty until the player's time has been read the first time. */
    private fun inPeriod(uuid: java.util.UUID, session: Session?, now: Long, rest: String): String? {
        val split = Period.split(rest) ?: return null
        val words = when (split.rest) {
            "" -> false
            "formatted" -> true
            else -> return null
        }
        val millis: Long = if (split.period == Period.ALL) {
            active(uuid, session, now) ?: return ""
        } else {
            val read = plugin.service.offline.get(uuid) ?: return ""
            (read.value?.of(split.period) ?: 0) + (session?.pending(now) ?: 0)
        }
        return if (words) plugin.service.words(millis / 1000) else (millis / 1000).toString()
    }

    /** What is counted for an online player, or what the database holds of one who is not; null until that is read. 0 for one never seen. */
    private fun active(uuid: java.util.UUID, session: Session?, now: Long): Long? =
        session?.estimate(now) ?: plugin.service.offline.get(uuid)?.let { it.value?.activeMillis ?: 0 }

    private fun afk(uuid: java.util.UUID, session: Session?, now: Long): Long? =
        session?.afk(now) ?: plugin.service.offline.get(uuid)?.let { it.value?.afkMillis ?: 0 }

    private fun total(uuid: java.util.UUID, session: Session?, now: Long): Long? =
        session?.played(now) ?: plugin.service.offline.get(uuid)?.let { it.value?.totalMillis ?: 0 }

    private fun connected(uuid: java.util.UUID, session: Session?, now: Long): Long? =
        session?.connected(now) ?: plugin.service.offline.get(uuid)?.let { it.value?.connectedMillis ?: 0 }

    private fun position(uuid: java.util.UUID, period: Period): String =
        plugin.service.positionOf(uuid, period).takeIf { it > 0 }?.toString().orEmpty()

    private fun top(rest: String): String? {
        // `top_<n>_...` is of all time; `top_<period>_<n>_...` names the period, whose key may have an underscore (`rolling_week`).
        val split = Period.split(rest)
        val after = split?.rest ?: rest
        val place = after.substringBefore('_').toIntOrNull() ?: return null
        val entry = plugin.service.leaderboard(split?.period ?: Period.ALL).getOrNull(place - 1)
        return when (after.substringAfter('_', "")) {
            "name" -> entry?.name.orEmpty()
            "time" -> entry?.let { (it.activeMillis / 1000).toString() }.orEmpty()
            "time_formatted" -> entry?.let { plugin.service.words(it.activeMillis / 1000) }.orEmpty()
            "position" -> entry?.position?.toString().orEmpty()
            else -> null
        }
    }
}
