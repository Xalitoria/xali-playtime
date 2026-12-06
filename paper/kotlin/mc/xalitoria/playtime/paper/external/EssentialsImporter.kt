package mc.xalitoria.playtime.paper.external

import com.xalitoria.util.serial.toUuidOrNull
import mc.xalitoria.playtime.paper.data.db.repository.PlaytimeRepository.OfflineImportCandidate
import org.bukkit.Server
import org.bukkit.Statistic
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.nameWithoutExtension

/**
 * Scans offline EssentialsX / Minecraft players on this server for `/xaliplaytime admin import-essentials`.
 *
 * Reads UUIDs, fallback account names, and login/logout timestamps from `plugins/Essentials/userdata/<uuid>.yml`
 * when present, merges with `server.offlinePlayers`, skips players who are currently online (their history is
 * already handled on join), and reads `Statistic.PLAY_ONE_MINUTE` (50 ms per tick) from each offline player.
 */
object EssentialsImporter {
    private const val MILLIS_PER_TICK = 50L
    private val NAME_REGEX = Regex("""^\s*(?:last-account-name|lastAccountName)\s*:\s*['"]?([^'"\r\n#]+)['"]?""")
    private val TIMESTAMP_REGEX = Regex("""^\s*(login|logout)\s*:\s*(\d+)""")

    /** Metadata extracted from an EssentialsX userdata YAML file for an offline player. */
    data class UserdataMeta(
        val uuid: UUID,
        val name: String? = null,
        val loginMillis: Long = 0L,
        val logoutMillis: Long = 0L,
    )

    /**
     * Collects offline import candidates by combining EssentialsX userdata files (if `plugins/Essentials/userdata`
     * exists) with Bukkit's known offline players, reading each offline player's `PLAY_ONE_MINUTE` statistic.
     */
    fun scan(server: Server, pluginsDir: Path? = runCatching { server.pluginsFolder.toPath() }.getOrNull()): List<OfflineImportCandidate> {
        val online = server.onlinePlayers.mapTo(HashSet()) { it.uniqueId }
        val userdataDir = pluginsDir?.resolve("Essentials")?.resolve("userdata")
        val essentialsMeta = if (userdataDir != null && userdataDir.exists() && userdataDir.isDirectory()) {
            scanUserdataFolder(userdataDir)
        } else emptyMap()

        val candidates = LinkedHashMap<UUID, OfflineImportCandidate>()

        // Start with every UUID found in EssentialsX userdata.
        for ([uuid, meta] in essentialsMeta) {
            if (uuid in online) continue
            val offline = runCatching { server.getOfflinePlayer(uuid) }.getOrNull() ?: continue
            val ticks = runCatching { offline.getStatistic(Statistic.PLAY_ONE_MINUTE) }.getOrDefault(0)
            if (ticks <= 0) continue
            val name = offline.name?.takeIf { it.isNotBlank() } ?: meta.name?.takeIf { it.isNotBlank() } ?: uuid.toString().take(16)
            val firstPlayed = offline.firstPlayed.takeIf { it > 0L } ?: meta.loginMillis.coerceAtLeast(0L)
            val lastSeen = maxOf(offline.lastSeen, meta.logoutMillis, meta.loginMillis, firstPlayed)
            candidates[uuid] = OfflineImportCandidate(
                uuid = uuid,
                name = name,
                activeMillis = ticks.toLong() * MILLIS_PER_TICK,
                firstPlayed = firstPlayed,
                lastSeen = lastSeen,
            )
        }

        // Also include any offline players known to Bukkit that were not in Essentials userdata.
        for (offline in server.offlinePlayers) {
            val uuid = offline.uniqueId
            if (uuid in online || uuid in candidates) continue
            val ticks = runCatching { offline.getStatistic(Statistic.PLAY_ONE_MINUTE) }.getOrDefault(0)
            if (ticks <= 0) continue
            val name = offline.name?.takeIf { it.isNotBlank() } ?: uuid.toString().take(16)
            val firstPlayed = offline.firstPlayed.coerceAtLeast(0L)
            val lastSeen = maxOf(offline.lastSeen, firstPlayed)
            candidates[uuid] = OfflineImportCandidate(
                uuid = uuid,
                name = name,
                activeMillis = ticks.toLong() * MILLIS_PER_TICK,
                firstPlayed = firstPlayed,
                lastSeen = lastSeen,
            )
        }

        return candidates.values.toList()
    }

    /** Parses every `<uuid>.yml` file in an EssentialsX `userdata` folder without needing EssentialsX on the classpath. */
    internal fun scanUserdataFolder(folder: Path): Map<UUID, UserdataMeta> {
        val result = LinkedHashMap<UUID, UserdataMeta>()
        Files.newDirectoryStream(folder, "*.yml").use { stream ->
            for (path in stream) {
                val uuid = path.nameWithoutExtension.toUuidOrNull() ?: continue
                val text = runCatching { Files.readString(path) }.getOrNull() ?: continue
                result[uuid] = parseUserdata(uuid, text)
            }
        }
        return result
    }

    /** Extracts account name and login/logout timestamps from an EssentialsX userdata YAML string. */
    internal fun parseUserdata(uuid: UUID, yaml: String): UserdataMeta {
        var name: String? = null
        var login = 0L
        var logout = 0L
        var inTimestamps = false
        for (raw in yaml.lineSequence()) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith('#')) continue
            if (!raw.startsWith(' ') && !raw.startsWith('\t')) {
                inTimestamps = trimmed == "timestamps:"
            }
            if (name == null) {
                NAME_REGEX.find(raw)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }?.let { name = it }
            }
            if (inTimestamps) {
                TIMESTAMP_REGEX.find(raw)?.let { match ->
                    val ts = match.groupValues[2].toLongOrNull() ?: 0L
                    when (match.groupValues[1]) {
                        "login" -> login = ts
                        "logout" -> logout = ts
                    }
                }
            }
        }
        return UserdataMeta(uuid = uuid, name = name, loginMillis = login, logoutMillis = logout)
    }
}
