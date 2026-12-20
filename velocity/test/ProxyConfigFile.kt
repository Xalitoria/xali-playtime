import mc.xalitoria.playtime.velocity.ProxyConfig
import java.nio.file.Files
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProxyConfigFile {
    @Test
    fun `a first start writes the defaults and a file that is there is never written`() {
        val folder = Files.createTempDirectory("proxy-config")
        try {
            val file = folder.resolve("config.yml")
            ProxyConfig.load(file)
            assertTrue(file.readText().isNotBlank())
            val mine = "# a note of the admin's\n{}\n"
            file.writeText(mine)
            ProxyConfig.load(file)
            assertEquals(mine, file.readText())
        } finally {
            folder.toFile().deleteRecursively()
        }
    }
}
