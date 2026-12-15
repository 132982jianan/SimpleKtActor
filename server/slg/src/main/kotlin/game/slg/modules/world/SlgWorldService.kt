package game.slg.modules.world

import game.common.db.DbSlgTroop
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.SlgAdminMapControlAnswer
import game.rpc.proto.SlgAdminMapControlAsk
import game.rpc.proto.SlgBuildGuildFlagAnswer
import game.rpc.proto.SlgBuildGuildFlagAsk
import game.rpc.proto.SlgCheckPlayerBusyAnswer
import game.rpc.proto.SlgCheckPlayerBusyAsk
import game.rpc.proto.SlgCreateMarchAnswer
import game.rpc.proto.SlgCreateMarchAsk
import game.rpc.proto.SlgCreateScoutAnswer
import game.rpc.proto.SlgCreateScoutAsk
import game.rpc.proto.SlgGetObjDetailAnswer
import game.rpc.proto.SlgGetObjDetailAsk
import game.rpc.proto.SlgGetWonderInfoAnswer
import game.rpc.proto.SlgGetWonderInfoAsk
import game.rpc.proto.SlgRecallMarchAnswer
import game.rpc.proto.SlgRecallMarchAsk
import game.rpc.proto.SlgRedirectMarchAnswer
import game.rpc.proto.SlgRedirectMarchAsk
import game.rpc.proto.SlgRelocateCityAnswer
import game.rpc.proto.SlgRelocateCityAsk
import game.rpc.proto.SlgRemoveCityForMigrateAnswer
import game.rpc.proto.SlgRemoveCityForMigrateAsk
import game.rpc.proto.SlgSearchMapObjAnswer
import game.rpc.proto.SlgSearchMapObjAsk
import game.rpc.proto.SlgSpawnCityAnswer
import game.rpc.proto.SlgSpawnCityAsk
import game.rpc.proto.SlgSpeedupMarchAnswer
import game.rpc.proto.SlgSpeedupMarchAsk
import game.rpc.proto.SlgSubscribeViewportAnswer
import game.rpc.proto.SlgSubscribeViewportAsk
import game.rpc.proto.SlgSyncCityStateAnswer
import game.rpc.proto.SlgSyncCityStateAsk
import game.rpc.proto.SlgToggleCrossShadowAnswer
import game.rpc.proto.SlgToggleCrossShadowAsk
import game.rpc.proto.SlgUnsubscribeViewportAnswer
import game.rpc.proto.SlgUnsubscribeViewportAsk
import game.slg.modules.world.manager.SlgShutdownRecoveryManager
import game.slg.modules.world.manager.SlgWorldCoordManager
import game.slg.modules.world.model.SlgTerrainMap

/*
 功能：SLG 大地图世界域对外唯一门面服务，承接全图启动恢复、停服优雅刷盘与全部大地图业务路由。
 */
class SlgWorldService : IService {
    private val worldCoordManager: SlgWorldCoordManager
        get() = SingletonFactory.getInst(SlgWorldCoordManager::class.java)

    private val shutdownRecoveryManager: SlgShutdownRecoveryManager
        get() = SingletonFactory.getInst(SlgShutdownRecoveryManager::class.java)

    /*
     功能：获取本图只读地形位图。
     */
    fun getTerrainMap(): SlgTerrainMap {
        return worldCoordManager.getTerrainMap()
    }

    /*
     功能：获取本节点承载的大地图 ID。
     */
    fun getActiveMapId(): Int {
        return worldCoordManager.getActiveMapId()
    }

    /*
     功能：启动初始化整张大地图并执行停服在途部队补偿恢复。
     */
    suspend fun initWorld(mapId: Int) {
        worldCoordManager.initWorld(mapId)
    }

    /*
     功能：执行停服优雅保护与全量刷盘。
     */
    suspend fun shutdownWorld(reason: String) {
        worldCoordManager.shutdownWorld(reason)
    }

    /*
     功能：更新部队所在分块全局索引。
     */
    fun updateTroopRegionIndex(troopId: Long, ownerPlayerId: Long, regionX: Int, regionY: Int) {
        worldCoordManager.updateTroopRegionIndex(troopId, ownerPlayerId, regionX, regionY)
    }

    /*
     功能：注销归城部队全局索引。
     */
    fun removeTroopRegionIndex(troopId: Long, ownerPlayerId: Long) {
        worldCoordManager.removeTroopRegionIndex(troopId, ownerPlayerId)
    }

    /*
     功能：部队归城结算投递（在线 RPC + 离线 MongoDB 兜底）。
     */
    suspend fun deliverTroopReturnWithOfflineFallback(troop: DbSlgTroop) {
        shutdownRecoveryManager.deliverTroopReturnWithOfflineFallback(troop)
    }

    /*
     功能：幂等创建或恢复玩家主城。
     */
    suspend fun spawnCity(ask: SlgSpawnCityAsk): SlgSpawnCityAnswer {
        return worldCoordManager.spawnCity(ask)
    }

    /*
     功能：永久迁服原子摘城。
     */
    suspend fun removeCityForMigrate(ask: SlgRemoveCityForMigrateAsk): SlgRemoveCityForMigrateAnswer {
        return worldCoordManager.removeCityForMigrate(ask)
    }

    /*
     功能：切换原服主城跨服虚影保护态。
     */
    suspend fun toggleCrossShadow(ask: SlgToggleCrossShadowAsk): SlgToggleCrossShadowAnswer {
        return worldCoordManager.toggleCrossShadow(ask)
    }

    /*
     功能：随机或定点迁城。
     */
    suspend fun relocateCity(ask: SlgRelocateCityAsk): SlgRelocateCityAnswer {
        return worldCoordManager.relocateCity(ask)
    }

    /*
     功能：同步主城护盾与等级。
     */
    suspend fun syncCityState(ask: SlgSyncCityStateAsk): SlgSyncCityStateAnswer {
        return worldCoordManager.syncCityState(ask)
    }

    /*
     功能：校验玩家是否在本图有活跃部队或集结。
     */
    fun checkPlayerBusy(ask: SlgCheckPlayerBusyAsk): SlgCheckPlayerBusyAnswer {
        return worldCoordManager.checkPlayerBusy(ask)
    }

    /*
     功能：订阅大地图视口。
     */
    suspend fun subscribeViewport(ask: SlgSubscribeViewportAsk): SlgSubscribeViewportAnswer {
        return worldCoordManager.subscribeViewport(ask)
    }

    /*
     功能：注销大地图视口订阅。
     */
    fun unsubscribeViewport(ask: SlgUnsubscribeViewportAsk): SlgUnsubscribeViewportAnswer {
        return worldCoordManager.unsubscribeViewport(ask)
    }

    /*
     功能：查询实体详情。
     */
    suspend fun getObjDetail(ask: SlgGetObjDetailAsk): SlgGetObjDetailAnswer {
        return worldCoordManager.getObjDetail(ask)
    }

    /*
     功能：雷达搜索目标。
     */
    suspend fun searchMapObj(ask: SlgSearchMapObjAsk): SlgSearchMapObjAnswer {
        return worldCoordManager.searchMapObj(ask)
    }

    /*
     功能：创建出征行军。
     */
    suspend fun createMarch(ask: SlgCreateMarchAsk): SlgCreateMarchAnswer {
        return worldCoordManager.createMarch(ask)
    }

    /*
     功能：改道与战中拉扯。
     */
    suspend fun redirectMarch(ask: SlgRedirectMarchAsk): SlgRedirectMarchAnswer {
        return worldCoordManager.redirectMarch(ask)
    }

    /*
     功能：行军加速。
     */
    suspend fun speedupMarch(ask: SlgSpeedupMarchAsk): SlgSpeedupMarchAnswer {
        return worldCoordManager.speedupMarch(ask)
    }

    /*
     功能：撤军或脱战。
     */
    suspend fun recallMarch(ask: SlgRecallMarchAsk): SlgRecallMarchAnswer {
        return worldCoordManager.recallMarch(ask)
    }

    /*
     功能：高速斥候侦查。
     */
    suspend fun createScout(ask: SlgCreateScoutAsk): SlgCreateScoutAnswer {
        return worldCoordManager.createScout(ask)
    }

    /*
     功能：放置联盟旗帜/要塞。
     */
    suspend fun buildGuildFlag(ask: SlgBuildGuildFlagAsk): SlgBuildGuildFlagAnswer {
        return worldCoordManager.buildGuildFlag(ask)
    }

    /*
     功能：查询王座与关隘信息。
     */
    fun getWonderInfo(ask: SlgGetWonderInfoAsk): SlgGetWonderInfoAnswer {
        return worldCoordManager.getWonderInfo(ask)
    }

    /*
     功能：运维监控与 KvK 分批清场。
     */
    suspend fun adminMapControl(ask: SlgAdminMapControlAsk): SlgAdminMapControlAnswer {
        return worldCoordManager.adminMapControl(ask)
    }
}
