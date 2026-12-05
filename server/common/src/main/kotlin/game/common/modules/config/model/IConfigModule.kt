package game.common.modules.config.model

import game.common.xls.Tables

/** 从同一套 Luban 表整理本领域配置。先构造并校验临时数据，最后才替换模块属性。 */
interface IConfigModule {
    fun loadConfig(tables: Tables)
}
