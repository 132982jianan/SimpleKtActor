package game.common.classScan

import org.reflections.Reflections
import org.reflections.scanners.Scanners
import org.reflections.util.ConfigurationBuilder
import org.reflections.util.FilterBuilder
import java.lang.reflect.Modifier

/*
 功能：跨模块共用的类发现机制，不维护具体业务实现清单。
 */
object ClassScanUtil {
    /*
     功能：扫描具体子类型并返回 Class 列表，不创建实例，按完整类名排序。
     */
    fun <T : Any> scanClassList(packageName: String, baseType: Class<T>): List<Class<out T>> {
        val configuration = ConfigurationBuilder()
            .forPackage(packageName, baseType.classLoader)
            .filterInputsBy(FilterBuilder().includePackage(packageName))
            .setScanners(Scanners.SubTypes)
        return Reflections(configuration).getSubTypesOf(baseType)
            .filterNot { Modifier.isAbstract(it.modifiers) }
            .sortedBy { it.name }
    }

    /*
     功能：扫描并返回实例列表，优先复用 Kotlin object，否则调用无参构造器。
     */
    fun <T : Any> scanInstanceList(packageName: String, baseType: Class<T>): List<T> {
        return scanClassList(packageName, baseType).map { implementation ->
            implementation.kotlin.objectInstance ?: implementation.getDeclaredConstructor().newInstance()
        }
    }
}
