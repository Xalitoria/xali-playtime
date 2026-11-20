import com.xalitoria.playtime.storage.DailyTable
import com.xalitoria.playtime.storage.PlaytimeTable
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.runBlocking
import mc.xalitoria.playtime.paper.data.config.MainConfig
import mc.xalitoria.playtime.paper.data.db.DatabaseManager
import mc.xalitoria.playtime.paper.data.db.repository.PlaytimeRepository
import java.nio.file.Files
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals

/** A database from before the AFK time was kept: the column is added once, and what was connected beyond what was played becomes it. */
class AfkMigration {
    private val minute = 60_000L

    private fun open(file: String) = HikariDataSource(HikariConfig().apply {
        jdbcUrl = "jdbc:sqlite:$file"
        driverClassName = "org.sqlite.JDBC"
        maximumPoolSize = 1
        connectionInitSql = "PRAGMA foreign_keys = ON"
    })

    @Test
    fun `the AFK time of an older database is the time connected that was not played, worked out once`() = runBlocking<Unit> {
        val file = Files.createTempFile("xaliplaytime-afk", ".db").also { it.toFile().deleteOnExit() }.toString()
        val alice = UUID.randomUUID()
        DatabaseManager.attach(open(file), MainConfig().database)
        PlaytimeRepository.joined(alice, "Alice")
        PlaytimeRepository.add(alice, 10 * minute, 25 * minute, 100)
        DatabaseManager.close()

        // What an older version left: the same tables without the column.
        val old = open(file)
        old.connection.use { connection ->
            for (table in listOf(PlaytimeTable.tableName, DailyTable.tableName)) connection.createStatement().use { it.execute("ALTER TABLE $table DROP COLUMN afk") }
        }
        old.close()

        DatabaseManager.attach(open(file), MainConfig().database)
        assertEquals(15 * minute, PlaytimeRepository.stats(alice)?.afkMillis)
        assertEquals(15 * minute, PlaytimeRepository.days(alice, 30, 101 * PlaytimeRepository.MILLIS_PER_DAY).single().afkMillis)

        // Starting again changes nothing, though the totals now differ from the old rule: a minute not judged yet is not AFK time.
        PlaytimeRepository.add(alice, 0, 3 * minute, 100)
        DatabaseManager.close()
        DatabaseManager.attach(open(file), MainConfig().database)
        assertEquals(15 * minute, PlaytimeRepository.stats(alice)?.afkMillis)
    }
}
