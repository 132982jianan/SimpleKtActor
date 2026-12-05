package game.common.modules.config.registry

import game.common.classScan.ClassScanUtil
import game.common.classScan.IRegistry
import game.common.constant.PackageConstant
import game.common.modules.config.annotation.ConfigModule
import game.common.modules.config.model.IConfigModule

object ModuleConfigRegistry : IRegistry {
    fun scan(): List<IConfigModule> {
        return ClassScanUtil.scanInstanceList(PackageConstant.COMMON_SERVICES, IConfigModule::class.java).sortedWith(
            compareBy<IConfigModule> {
                it.javaClass.getAnnotation(ConfigModule::class.java)?.order ?: Int.MAX_VALUE
            }.thenBy { it.javaClass.name },
        )
    }
}
