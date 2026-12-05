package game.common.modules.config

import game.common.modules.config.manager.ConfigManager
import game.common.service.EServiceOrder
import game.common.service.IService
import game.common.service.SingletonFactory

/** 策划配置加载和热重载入口。各领域从自己的 XxxConfigModule 读取配置。 */
object ConfigService : IService {
    private val configManager: ConfigManager
        get() = SingletonFactory.getInst(ConfigManager::class.java)

    /*
     功能：返回配置服务的生命周期执行顺序。
     */
    override fun getOrder(): Int {
        return EServiceOrder.CONFIG_SERVICE.ordinal
    }

    /*
     功能：读取 Luban 配置表并交给发现的各领域配置模块。
     */
    suspend fun load() {
        configManager.load()
    }

    /*
     功能：重新解析配置表并刷新各领域配置，失败时恢复已更新模块。
     */
    suspend fun reload() {
        configManager.reload()
    }
}
