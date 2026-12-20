import net.xalitoria.playtime.XaliPlaytimeApi
import java.io.File
import java.lang.reflect.GenericArrayType
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import java.lang.reflect.TypeVariable
import java.lang.reflect.WildcardType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Ensures the public XaliPlaytime API surface exposes only JDK/Bukkit/Adventure/API types with no Kotlin runtime leakage. */
class AddonSurface {
    private val root: File = File(XaliPlaytimeApi::class.java.protectionDomain.codeSource.location.toURI())

    private val classes: List<Class<*>> = File(root, "net/xalitoria/playtime").walkTopDown()
        .filter { it.extension == "class" }
        .map { Class.forName(it.relativeTo(root).invariantSeparatorsPath.removeSuffix(".class").replace('/', '.')) }
        .toList()

    private fun foreign(type: Type): Boolean = when (type) {
        is Class<*> -> {
            var element: Class<*> = type
            while (element.isArray) element = element.componentType
            element.name.startsWith("kotlin.") || element.name.startsWith("kotlinx.")
        }
        is ParameterizedType -> foreign(type.rawType) || type.actualTypeArguments.any(::foreign)
        is GenericArrayType -> foreign(type.genericComponentType)
        is WildcardType -> type.upperBounds.any(::foreign) || type.lowerBounds.any(::foreign)
        is TypeVariable<*> -> type.bounds.any(::foreign)
        else -> false
    }

    @Test
    fun `no Kotlin type in any signature`() {
        assertTrue(classes.isNotEmpty(), "the classes of the API are found")
        val found = buildList {
            for (type in classes) {
                for (method in type.declaredMethods) {
                    if (!Modifier.isPublic(method.modifiers) && !Modifier.isProtected(method.modifiers)) continue
                    if (method.isSynthetic && method.name.startsWith("access\$")) continue
                    if (foreign(method.genericReturnType) || method.genericParameterTypes.any(::foreign)) add("${type.name}.${method.name}")
                }
                for (constructor in type.declaredConstructors) {
                    if (!Modifier.isPublic(constructor.modifiers) && !Modifier.isProtected(constructor.modifiers)) continue
                    if (type.name.endsWith("\$Companion")) continue
                    if (constructor.genericParameterTypes.any(::foreign)) add("${type.name}.<init>")
                }
                for (field in type.declaredFields) {
                    if (!Modifier.isPublic(field.modifiers) && !Modifier.isProtected(field.modifiers)) continue
                    if (foreign(field.genericType)) add("${type.name}.${field.name}")
                }
                if (type.genericSuperclass?.let(::foreign) == true || type.genericInterfaces.any(::foreign)) add("${type.name} extends a Kotlin type")
            }
        }
        assertEquals(emptyList(), found)
    }

    @Test
    fun `no default implementations of interface methods`() {
        assertEquals(emptyList(), classes.filter { it.name.endsWith("\$DefaultImpls") }.map { it.name })
    }
}
