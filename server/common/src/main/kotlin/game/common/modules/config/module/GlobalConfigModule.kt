package game.common.modules.config.module

import game.common.modules.config.annotation.ConfigModule
import game.common.modules.config.model.IConfigModule
import game.common.xls.GlobalConfig
import game.common.xls.Tables

/** 全局竖表直接使用 Luban 生成的类型，新增字段无需同步维护 Kotlin 模型。 */
@ConfigModule(order = 0)
object GlobalConfigModule : IConfigModule {
    @Volatile
    lateinit var global: GlobalConfig
        private set

    override fun loadConfig(tables: Tables) {
        val globalTmp = tables.tbGlobalConfig.data()
        global = globalTmp
    }
}
