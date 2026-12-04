package mc.xalitoria.playtime.paper.redis

import com.xalitoria.playtime.redis.RedisPlaytimeEvent
import com.xalitoria.util.redis.Assigned
import com.xalitoria.util.redis.RedisConfig
import com.xalitoria.util.redis.RedisLink
import com.xalitoria.util.redis.RedisLog
import com.xalitoria.util.redis.VersionedHash
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * Optional Redis pub/sub + newest-save-wins locale sync built on `com.xalitoria:redis` ([RedisLink] & [VersionedHash]).
 *
 * - Publishes cross-server playtime mutation events (`<prefix>:events`) so other servers immediately invalidate
 *   their [com.xalitoria.util.cache.OfflineCache], resync live sessions for affected online players, and schedule
 *   a debounced leaderboard refresh.
 * - Shares language files across servers through [VersionedHash].
 */
class RedisSync(
    private val config: RedisConfig,
    private val log: RedisLog,
    private val onEvent: (RedisPlaytimeEvent) -> Unit,
    private val onLocale: (language: String, yaml: String) -> Unit,
    private val origin: String = UUID.randomUUID().toString(),
) : AutoCloseable {
    private val eventsChannel = "${config.prefix}:events"
    private val localeHash = VersionedHash("${config.prefix}:messages", "${config.prefix}:messages:changed")
    private val json = Json { ignoreUnknownKeys = true }

    private val link = RedisLink(
        config = config,
        channels = listOf(eventsChannel, localeHash.channel),
        log = log,
        threadName = "xaliplaytime-redis",
        whenDown = "play time continues using the database and local cache until Redis is back",
        listener = object : RedisLink.Listener {
            override fun connected() = pullAllLocales()

            override fun message(channel: String, message: String) {
                when (channel) {
                    eventsChannel -> handleEvent(message)
                    localeHash.channel -> pullLocale(message)
                }
            }
        },
    )

    val connected: Boolean get() = link.connected

    fun start() {
        if (!config.enable) return
        link.start()
    }

    /** Publishes a playtime mutation event to all other servers and proxies on the same Redis prefix. */
    fun publish(kind: String, playerUuid: UUID? = null, server: String = "") {
        val client = link.commands ?: return
        val event = RedisPlaytimeEvent(
            origin = origin,
            kind = kind,
            playerUuid = playerUuid?.toString().orEmpty(),
            server = server,
        )
        runCatching { client.publish(eventsChannel, json.encodeToString(RedisPlaytimeEvent.serializer(), event)) }
            .onFailure { log.warn("Failed to publish Redis playtime event ($kind)", it) }
    }

    /** Offers a locale file to Redis's newest-save-wins hash; if Redis holds a newer copy, delivers it via [onLocale]. */
    fun publishLocale(language: String, yaml: String, ageMillis: Long = 0L) {
        val client = link.commands ?: return
        runCatching {
            when (val result = localeHash.assign(client, language, age = ageMillis, value = yaml)) {
                is Assigned.Taken -> log.debug("Published locale '$language' to Redis (modified=${result.modified})")
                is Assigned.Newer -> result.held?.value?.let { onLocale(language, it) }
            }
        }.onFailure { log.warn("Failed to sync locale '$language' with Redis", it) }
    }

    internal fun handleEvent(payload: String) {
        val event = runCatching { json.decodeFromString(RedisPlaytimeEvent.serializer(), payload) }
            .onFailure { log.warn("Ignored malformed Redis playtime event", it) }
            .getOrNull() ?: return
        if (event.origin == origin) return
        onEvent(event)
    }

    private fun pullAllLocales() {
        val client = link.commands ?: return
        runCatching {
            for (entry in localeHash.readAll(client)) {
                val yaml = entry.value ?: continue
                onLocale(entry.key, yaml)
            }
        }.onFailure { log.warn("Failed to read shared locales from Redis", it) }
    }

    private fun pullLocale(language: String) {
        val client = link.commands ?: return
        runCatching {
            val yaml = localeHash.read(client, language)?.value ?: return
            onLocale(language, yaml)
        }.onFailure { log.warn("Failed to pull locale '$language' from Redis", it) }
    }

    override fun close() {
        link.close()
    }
}
