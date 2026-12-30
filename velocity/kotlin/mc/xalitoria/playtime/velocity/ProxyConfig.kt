package mc.xalitoria.playtime.velocity

import com.charleskorn.kaml.MultiLineStringStyle
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlComment
import com.charleskorn.kaml.YamlConfiguration
import com.xalitoria.util.config.DatabaseConfig
import com.xalitoria.util.config.YamlFile
import com.xalitoria.util.redis.RedisConfig
import com.xalitoria.util.time.PeriodClock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.nio.file.Path

/** `plugins/xaliplaytime/config.yml` on the proxy. */
@Serializable
data class ProxyConfig(
    @YamlComment("Log what the plugin does in more detail.")
    val debug: Boolean = false,
    @SerialName("time-zone")
    @YamlComment(
        "The clock that today and this week follow on Plan's pages and in XaliStaff's values: a time zone such as Europe/Paris.",
        "Empty is the proxy's own. Set it to what the servers' leaderboard.time-zone is, so that the numbers agree.",
    )
    val timeZone: String = "",
    @SerialName("week-starts-on")
    @YamlComment("The first day of a week: monday (ISO 8601) or sunday, saturday...")
    val weekStartsOn: String = "monday",
    @SerialName("server-display-names")
    @YamlComment(
        "Optional overrides mapping raw server-name -> display name (case-insensitive) for Plan pages and /xaliplaytimev servers.",
        "Servers that set server-display-name in their own config.yml share it via the database automatically.",
    )
    val serverDisplayNames: Map<String, String> = emptyMap(),
    @YamlComment("The network's play time on Plan's pages, when Plan's web server runs on this proxy.")
    val plan: Plan = Plan(),
    @YamlComment("Supplies network playtime {playtime-*} placeholders to XaliStaff's modules.yml when XaliStaff is on this proxy.")
    val staff: Staff = Staff(),
    @YamlComment(
        "The console commands (/xaliplaytimev servers|reset|purge|merge|move). Off by default, because reset/purge/merge write",
        "to the database, which needs a database user that may INSERT, UPDATE and DELETE. Needs a restart.",
    )
    val admin: Admin = Admin(),
    @YamlComment(
        "The database the servers write their play time to, which the proxy adds up. The same settings as the servers' config.yml.",
        "It is only read from unless admin.enable is true, so a user that may only SELECT will do. Needs a restart.",
    )
    val database: DatabaseConfig = DatabaseConfig(
        type = "mariadb",
        tablePrefix = "xaliplaytime_",
        sqlite = DatabaseConfig.Sqlite("xaliplaytime.db"),
        remote = DatabaseConfig.Remote(database = "xaliplaytime", poolSize = 3),
    ),
    @YamlComment(
        "Optional Redis pub/sub shared with Paper servers: broadcasts /xaliplaytimev reset|purge|merge so online sessions resync",
        "immediately, and invalidates XaliStaff playtime caches on remote updates.",
    )
    val redis: RedisConfig = RedisConfig(prefix = "xaliplaytime"),
) {
    /** Plan web-dashboard integration settings on Velocity. */
    @Serializable
    data class Plan(
        val enable: Boolean = true,
        @YamlComment("Days shown in the tables of a player's page (1 to 90) and for the servers' recent time.")
        val days: Int = 7,
        @YamlComment("Places in the table of the most active players of the network.")
        val top: Int = 10,
    )

    /** XaliStaff value-provider integration toggle. */
    @Serializable
    data class Staff(val enable: Boolean = true)

    /** Console-only `/xaliplaytimev` administration command toggle. */
    @Serializable
    data class Admin(val enable: Boolean = false)

    /** The clock of [timeZone] and [weekStartsOn]; fails with the key named when one is wrong. */
    fun clock(): PeriodClock = PeriodClock.of(timeZone, weekStartsOn, "config")

    fun validate() {
        clock()
        require(plan.days in 1..90) { "plan.days must be from 1 to 90" }
        require(plan.top in 1..100) { "plan.top must be from 1 to 100" }
        require(redis.port in 1..65535) { "redis.port must be between 1 and 65535" }
        require(redis.prefix.isNotBlank()) { "redis.prefix must not be blank" }
        for ((key, value) in serverDisplayNames) {
            require(key.isNotBlank() && key.length <= 64) { "server-display-names key '$key' must be 1 to 64 characters" }
            require(value.length <= 128) { "server-display-names['$key'] must be at most 128 characters" }
        }
    }

    companion object {
        val YAML: Yaml = Yaml(
            configuration = YamlConfiguration(
                strictMode = false,
                encodeDefaults = true,
                breakScalarsAt = Int.MAX_VALUE,
                multiLineStringStyle = MultiLineStringStyle.Literal,
            ),
        )

        /**
         * Reads [file] via [YamlFile]; a missing file is written with the defaults, and an existing file is never overwritten.
         * Throws if the file does not parse or fails validation.
         */
        fun load(file: Path): ProxyConfig {
            val yamlFile = YamlFile(file, serializer(), ::ProxyConfig, YAML)
            try {
                yamlFile.load()
            } catch (e: Exception) {
                throw IllegalStateException("config.yml doesn't parse", e)
            }
            yamlFile.data.validate()
            return yamlFile.data
        }
    }
}
