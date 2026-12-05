package game.common.modules.account.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.Tables
import game.proto.SectorInfo

object AccountConfigModule : IConfigModule {
    // 默认选服信息（1服）
    @Volatile
    lateinit var defaultSector: SectorInfo
        private set

    override fun loadConfig(tables: Tables) {
        val global = tables.tbGlobalConfig
        val defaultSectorTmp = SectorInfo.newBuilder()
            .setSectorId(global.defaultSectorId)
            .setSectorName(global.defaultSectorName)
            .setStatus(1)
            .build()
        defaultSector = defaultSectorTmp
    }
}
