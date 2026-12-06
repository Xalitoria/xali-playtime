import mc.xalitoria.playtime.paper.external.MenuHook
import mc.xalitoria.playtime.paper.external.ShippedMenus
import java.nio.file.Files
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShippedMenusTest {
    @Test
    fun `all bundled shipped menu files exist and reference XaliPlaytime catalogs and actions`() {
        val menus = MenuHook.shippedMenus()
        assertEquals(setOf("playtime", "top", "servers"), menus.keys)
        assertTrue("xaliplaytime:online" in menus.getValue("playtime"))
        assertTrue("include-all" in menus.getValue("playtime"))
        assertFalse("include_all" in menus.getValue("playtime"))
        assertTrue("xaliplaytime:open" in menus.getValue("playtime"))
        assertTrue("xaliplaytime:top" in menus.getValue("top"))
        assertTrue("xaliplaytime:servers" in menus.getValue("servers"))
    }

    @Test
    fun `write creates missing menus, preserves admin edits, and creates backups on replace`() {
        val dir = Files.createTempDirectory("xaliplaytime-menus")
        try {
            val menus = MenuHook.shippedMenus()
            assertEquals(ShippedMenus.NAMES, ShippedMenus.write(dir, menus))
            // Second write leaves existing files untouched.
            assertEquals(emptyList(), ShippedMenus.write(dir, menus))

            // Simulate admin customization.
            val custom = "# custom admin menu\ntitle = \"My Playtime\"\n"
            dir.resolve("playtime.conf").writeText(custom)
            assertEquals(emptyList(), ShippedMenus.write(dir, menus, replace = false))
            assertEquals(custom, dir.resolve("playtime.conf").readText())
            assertFalse(dir.resolve("playtime.conf.bak").exists())

            // Reset replaces only the differing menu and preserves the admin's file as .conf.bak.
            assertEquals(listOf("playtime"), ShippedMenus.write(dir, menus, replace = true))
            assertEquals(menus.getValue("playtime"), dir.resolve("playtime.conf").readText())
            assertEquals(custom, dir.resolve("playtime.conf.bak").readText())
            assertFalse(dir.resolve("top.conf.bak").exists())
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `id and current normalize namespace prefixes`() {
        assertEquals("xaliplaytime:playtime", ShippedMenus.id("playtime"))
        assertEquals("playtime", ShippedMenus.current("xaliplaytime:playtime"))
        assertEquals("top", ShippedMenus.current("top"))
    }
}
