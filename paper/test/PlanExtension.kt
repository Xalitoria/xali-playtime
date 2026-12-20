import com.djrapitops.plan.extension.extractor.ExtensionExtractor
import mc.xalitoria.playtime.paper.XaliPlaytime
import mc.xalitoria.playtime.paper.external.plan.PlanExtension
import sun.misc.Unsafe
import kotlin.test.Test
import kotlin.test.assertEquals

/** Plan's own check of an extension: annotations, parameters, return types and conditions. */
class PlanExtension {
    @Test
    fun `Plan accepts the extension`() {
        // The check only reads the class, so a plugin that is never used will do.
        val unsafe = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) as Unsafe
        val instance = PlanExtension(unsafe.allocateInstance(XaliPlaytime::class.java) as XaliPlaytime)
        ExtensionExtractor(instance).validateAnnotations()
        assertEquals("XaliPlaytime", instance.pluginName)
    }
}
