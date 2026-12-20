package mc.xalitoria.playtime.paper.external

import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.moveTo
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** The menus this plugin keeps in its own folder for XaliMenu to read, as the namespace `xaliplaytime`, apart from the server. */
object ShippedMenus {
    const val NAMESPACE = "xaliplaytime"

    /** The names of the menus, each `xaliplaytime:<name>`: the namespace says whose they are, so no name repeats it. */
    val NAMES = ["playtime", "top", "servers"]

    /** The id of the shipped menu [name]. */
    fun id(name: String): String = "$NAMESPACE:$name"

    /** Strips the `xaliplaytime:` namespace prefix when resolving a configured menu name. */
    fun current(name: String): String = name.removePrefix("$NAMESPACE:")

    /** Renames `<name>.conf` in [folder] to `<name>.conf.bak`, replacing an earlier backup; false if there is no such file. */
    @Synchronized
    fun backUp(folder: Path, name: String): Boolean {
        val file = folder.resolve("$name.conf")
        if (!file.exists()) return false
        file.moveTo(folder.resolve("$name.conf.bak"), overwrite = true)
        return true
    }

    /**
     * Writes each of [menus] (a menu's name and its text) as `<name>.conf` into [folder] where there is no such file.
     * Existing files are left untouched unless [replace] is true (admin ran `/playtime admin menus reset`), in which case
     * differing files are backed up as `<name>.conf.bak` and atomically replaced. Returns the names written.
     */
    @Synchronized
    fun write(folder: Path, menus: Map<String, String>, replace: Boolean = false): List<String> {
        folder.createDirectories()
        val written = ArrayList<String>()
        for ((key, value) in menus) {
            val file = folder.resolve("$key.conf")
            if (file.exists() && (!replace || file.readText(Charsets.UTF_8) == value)) continue
            val staged = folder.resolve("$key.conf.tmp")
            try {
                staged.writeText(value, Charsets.UTF_8)
                backUp(folder, key)
                staged.moveTo(file, overwrite = true)
            } finally {
                staged.deleteIfExists()
            }
            written.add(key)
        }
        return written
    }
}
