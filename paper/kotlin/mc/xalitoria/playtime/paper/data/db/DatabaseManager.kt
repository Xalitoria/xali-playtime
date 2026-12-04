package mc.xalitoria.playtime.paper.data.db

import com.xalitoria.util.database.Databases
import com.xalitoria.util.database.inTransaction
import com.xalitoria.playtime.storage.ExemptTable
import com.xalitoria.playtime.storage.PlayerTable
import com.xalitoria.playtime.storage.PlaytimeStorage
import com.xalitoria.playtime.storage.PlaytimeTable
import com.xalitoria.playtime.storage.ServerTable
import com.xalitoria.playtime.storage.TimelineTable
import com.xalitoria.util.config.DatabaseConfig
import com.zaxxer.hikari.HikariDataSource
import mc.xalitoria.playtime.paper.XaliPlaytime
import mc.xalitoria.playtime.paper.XaliPlaytime.Companion.debug
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction

/** HikariCP pool and Exposed [Database] for the plugin's tables (see [com.xalitoria.playtime.storage]). */
object DatabaseManager {
    lateinit var dataSource: HikariDataSource
        private set
    lateinit var database: Database
        private set

    val tablePrefix get() = PlaytimeStorage.prefix

    fun connect(plugin: XaliPlaytime, config: DatabaseConfig, server: String) {
        attach(open(plugin, config), config, server)
    }

    /**
     * Opens the database from [config] again, after the one in use: the new connection is made and its schema checked first, and
     * only then does it replace the old, which is closed. If it can't be made this throws and the old one stays in use. Table
     * names are fixed when the plugin starts, so a new `table-prefix` is ignored until a restart (the old one is kept).
     */
    fun reconnect(plugin: XaliPlaytime, config: DatabaseConfig, server: String) {
        val oldSource = dataSource
        val oldDatabase = database
        val oldServer = PlaytimeStorage.server
        if (config.tablePrefix != tablePrefix) {
            plugin.logger.warning("database.table-prefix changed, which needs a restart; keeping '$tablePrefix' until then")
        }
        val source = open(plugin, config)
        try {
            attach(source, config.copy(tablePrefix = tablePrefix), server)
        } catch (e: Exception) {
            PlaytimeStorage.use(oldDatabase, tablePrefix, oldServer)
            dataSource = oldSource
            database = oldDatabase
            source.close()
            throw e
        }
        oldSource.close()
    }

    private fun open(plugin: XaliPlaytime, config: DatabaseConfig): HikariDataSource =
        Databases.openPool("XaliPlaytime-DB", plugin.dataFolder, config)

    /** Sets up the schema on [source]. The prefix is set first, as table objects read it once. */
    internal fun attach(source: HikariDataSource, config: DatabaseConfig, server: String = "server") {
        dataSource = source
        database = Databases.connect(source, RETRY)
        PlaytimeStorage.use(database, DatabaseConfig.checkPrefix(config.tablePrefix), server)
        debug("Attaching database: prefix='{0}'", tablePrefix)

        // The tables are created as they are now: nothing of an older layout is carried over.
        Databases.migrate(database, PlayerTable, PlaytimeTable, TimelineTable, ServerTable, ExemptTable) { debug("Schema statement: {0}", it) }
    }

    fun close() {
        if (::dataSource.isInitialized) dataSource.close()
    }

    /** Runs [statement] in a suspending transaction on [Dispatchers.IO]; nested calls join the outer one. */
    suspend fun <T> dbTransaction(statement: suspend JdbcTransaction.() -> T): T =
        database.inTransaction(statement)

    private val RETRY = Databases.Retry(attempts = 3, minDelayMillis = 25L, maxDelayMillis = 250L)
}
