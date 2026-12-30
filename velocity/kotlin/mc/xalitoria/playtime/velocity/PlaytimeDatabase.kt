package mc.xalitoria.playtime.velocity

import com.xalitoria.playtime.storage.PlaytimeStorage
import com.xalitoria.util.config.DatabaseConfig
import com.xalitoria.util.database.Databases
import com.zaxxer.hikari.HikariDataSource
import java.nio.file.Path

/**
 * The connection to the servers' play time database. Read-only in use, unless the console commands
 * are on ([ProxyConfig.Admin]): the proxy never creates or changes a table, so a user that may only
 * SELECT is enough for Plan's pages, and the tables are the servers' to create (a page opened
 * before a server has started shows 0).
 */
class PlaytimeDatabase private constructor(private val source: HikariDataSource) : AutoCloseable {
    override fun close() = source.close()

    companion object {
        private val RETRY =
            Databases.Retry(attempts = 3, minDelayMillis = 25L, maxDelayMillis = 250L)

        /**
         * Connects with [settings], for writing when [writable], and points [PlaytimeStorage] at
         * it. Throws when the settings are wrong or the database can't be reached.
         */
        fun connect(
            settings: DatabaseConfig,
            folder: Path,
            writable: Boolean = false,
        ): PlaytimeDatabase {
            val prefix = DatabaseConfig.checkPrefix(settings.tablePrefix)
            val source =
                Databases.openPool(
                    "XaliPlaytime-Network",
                    folder.toFile(),
                    settings,
                    readOnly = !writable,
                )
            runCatching { PlaytimeStorage.use(Databases.connect(source, RETRY), prefix) }
                .onFailure { source.close() }
                .getOrThrow()
            return PlaytimeDatabase(source)
        }
    }
}
