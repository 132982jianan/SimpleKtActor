package game.common.service.registry

import game.common.classScan.ClassScanUtil
import game.common.classScan.IRegistry
import game.common.service.IService

/*
 功能：发现指定包中的生命周期组件，复用 Kotlin 单例并按 order + 类名稳定排序。
 */
object ServiceRegistry : IRegistry {
    /*
     功能：扫描全部 IService 实现并稳定排序返回。
     */
    fun scan(vararg packageNames: String): List<IService> {
        require(packageNames.isNotEmpty() && packageNames.none { it.isBlank() }) {
            "服务扫描包不能为空"
        }
        return packageNames.flatMap { packageName ->
            ClassScanUtil.scanInstanceList(packageName, IService::class.java)
        }.distinctBy {
            it.javaClass
        }.sortedWith(
            compareBy<IService> {
                it.getOrder()
            }.thenBy {
                it.javaClass.name
            },
        )
    }
}
