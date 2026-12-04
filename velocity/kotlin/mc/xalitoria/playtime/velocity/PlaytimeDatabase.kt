package mc.xalitoria.playtime.velocity

import com.xalitoria.playtime.storage.PlaytimeStorage
import com.xalitoria.util.config.DatabaseConfig
import com.xalitoria.util.config.databaseType
import com.xalitoria.util.database.Databases
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import java.nio.file.Path

/**
 * The connection to the servers' play time database. Read-only in use, unless the console commands are on ([ProxyConfig.Admin]):
 * the proxy never creates or changes a table, so a user that may only SELECT is enough for Plan's pages, and the tables are the
 * servers' to create (a page opened before a server has started shows 0).
 */
class PlaytimeDatabase private constructor(private val source: HikariDataSource) : AutoCloseable {
    override fun close() = source.close()

    companion object {
        private val RETRY = Databases.Retry(attempts = 3, minDelayMillis = 25L, maxDelayMillis = 250L)

        /** Connects with [settings], for writing when [writable], and points [PlaytimeStorage] at it. Throws when the settings are wrong or the database can't be reached. */
        fun connect(settings: DatabaseConfig, folder: Path, writable: Boolean = false): PlaytimeDatabase {
            val prefix = DatabaseConfig.checkPrefix(settings.tablePrefix)
            val type = settings.databaseType
            val config = HikariConfig().apply {
                poolName = "XaliPlaytime-Network"
                if (type.isRemote) {
                    val mysql = settings.mysql
                    jdbcUrl = mysql.jdbcUrl(type)
                    driverClassName = mysql.driverClass(type)
                    username = mysql.username
                    password = mysql.password
                    maximumPoolSize = mysql.poolSize.coerceAtLeast(1)
                    isReadOnly = !writable
                } else {
                    val file = folder.resolve(settings.sqlite.filename).toAbsolutePath()
                    file.parent?.toFile()?.mkdirs()
                    jdbcUrl = "jdbc:sqlite:$file"
                    driverClassName = "org.sqlite.JDBC"
                    maximumPoolSize = 1
                    connectionInitSql = "PRAGMA foreign_keys = ON"
                }
            }
            val source = HikariDataSource(config)
            try {
                PlaytimeStorage.use(Databases.connect(source, RETRY), prefix)
            } catch (e: Throwable) {
                source.close()
                throw e
            }
            return PlaytimeDatabase(source)
        }
    }
}
