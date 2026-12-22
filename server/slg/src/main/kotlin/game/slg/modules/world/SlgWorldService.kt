package game.slg.modules.world

import game.common.db.DbSlgMapObj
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
import game.rpc.proto.SlgWorldCoordInitAsk
import game.rpc.proto.SlgWorldObjIndexSyncAsk
import game.rpc.proto.SlgWorldShutdownAsk
import game.rpc.proto.SlgWorldTroopIndexSyncAsk
import game.rpc.proto.SlgWorldWatcherSyncAsk
import game.slg.modules.world.actor.SlgWorldCoordActor
import game.slg.modules.world.manager.SlgShutdownRecoveryManager
import game.slg.modules.world.manager.SlgWorldCoordManager
import game.slg.modules.world.model.SlgTerrainMap

/*
 功能：SLG 大地图世界域对外唯一门面服务，承接全图启动恢复、停服优雅刷盘、WorldCoordActor 单写仲裁与高频无锁只读路由。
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
     功能：无锁按实体 ID 查询全局主城只读快照（跨分块安全）。
     */
    fun findCityByObjId(objId: Long): DbSlgMapObj? {
        return worldCoordManager.findCityByObjId(objId)
    }

    /*
     功能：无锁按玩家 ID 查询全局主城只读快照。
     */
    fun findCityByPlayerId(playerId: Long): DbSlgMapObj? {
        return worldCoordManager.findCityByPlayerId(playerId)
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
     功能：城墙耐久归零后异步触发强制随机飞城（避免在 RegionActor 邮箱内反向同步调用 WorldCoordActor）。
     */
    fun triggerCityBurnoutFlyAwayAsync(
        mapId: Int,
        defenderPlayerId: Long,
        attackerPlayerId: Long,
        maxWallHp: Int,
    ) {
        worldCoordManager.triggerCityBurnoutFlyAwayAsync(mapId, defenderPlayerId, attackerPlayerId, maxWallHp)
    }

    /*
     功能：异步单向通知 SlgWorldCoordActor 更新部队所在分块全局索引（严禁 Region 反向同步 call）。
     */
    fun updateTroopRegionIndex(troopId: Long, ownerPlayerId: Long, regionX: Int, regionY: Int) {
        worldCoordManager.updateTroopRegionIndex(troopId, ownerPlayerId, regionX, regionY)
    }

    /*
     功能：异步单向通知 SlgWorldCoordActor 注销归城部队全局索引。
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
     功能：在 SlgWorldCoordActor 邮箱内初始化权威索引并同步只读投影。
     */
    fun handleWorldCoordInit(
        slgWorldCoordActor: SlgWorldCoordActor,
        slgWorldCoordInitAsk: SlgWorldCoordInitAsk,
    ) {
        worldCoordManager.handleWorldCoordInit(slgWorldCoordActor, slgWorldCoordInitAsk)
    }

    /*
     功能：在 SlgWorldCoordActor 邮箱内标记停服状态，禁止新写入口。
     */
    fun handleWorldCoordShutdown(
        slgWorldCoordActor: SlgWorldCoordActor,
        slgWorldShutdownAsk: SlgWorldShutdownAsk,
    ) {
        worldCoordManager.handleWorldCoordShutdown(slgWorldCoordActor, slgWorldShutdownAsk)
    }

    /*
     功能：在 SlgWorldCoordActor 邮箱内串行幂等创建或恢复玩家主城。
     */
    suspend fun handleSpawnCity(
        slgWorldCoordActor: SlgWorldCoordActor,
        slgSpawnCityAsk: SlgSpawnCityAsk,
    ): SlgSpawnCityAnswer {
        return worldCoordManager.handleSpawnCity(slgWorldCoordActor, slgSpawnCityAsk)
    }

    /*
     功能：在 SlgWorldCoordActor 邮箱内串行原子校验并摘除主城。
     */
    suspend fun handleRemoveCityForMigrate(
        slgWorldCoordActor: SlgWorldCoordActor,
        slgRemoveCityForMigrateAsk: SlgRemoveCityForMigrateAsk,
    ): SlgRemoveCityForMigrateAnswer {
        return worldCoordManager.handleRemoveCityForMigrate(slgWorldCoordActor, slgRemoveCityForMigrateAsk)
    }

    /*
     功能：在 SlgWorldCoordActor 邮箱内串行切换原服主城跨服虚影保护态。
     */
    suspend fun handleToggleCrossShadow(
        slgWorldCoordActor: SlgWorldCoordActor,
        slgToggleCrossShadowAsk: SlgToggleCrossShadowAsk,
    ): SlgToggleCrossShadowAnswer {
        return worldCoordManager.handleToggleCrossShadow(slgWorldCoordActor, slgToggleCrossShadowAsk)
    }

    /*
     功能：在 SlgWorldCoordActor 邮箱内串行执行同分块或跨分块迁城。
     */
    suspend fun handleRelocateCity(
        slgWorldCoordActor: SlgWorldCoordActor,
        slgRelocateCityAsk: SlgRelocateCityAsk,
    ): SlgRelocateCityAnswer {
        return worldCoordManager.handleRelocateCity(slgWorldCoordActor, slgRelocateCityAsk)
    }

    /*
     功能：在 SlgWorldCoordActor 邮箱内串行同步主城护盾、等级与联盟归属。
     */
    suspend fun handleSyncCityState(
        slgWorldCoordActor: SlgWorldCoordActor,
        slgSyncCityStateAsk: SlgSyncCityStateAsk,
    ): SlgSyncCityStateAnswer {
        return worldCoordManager.handleSyncCityState(slgWorldCoordActor, slgSyncCityStateAsk)
    }

    /*
     功能：在 SlgWorldCoordActor 邮箱内串行放置联盟旗帜/要塞并登记疆域中心。
     */
    suspend fun handleBuildGuildFlag(
        slgWorldCoordActor: SlgWorldCoordActor,
        slgBuildGuildFlagAsk: SlgBuildGuildFlagAsk,
    ): SlgBuildGuildFlagAnswer {
        return worldCoordManager.handleBuildGuildFlag(slgWorldCoordActor, slgBuildGuildFlagAsk)
    }

    /*
     功能：在 SlgWorldCoordActor 邮箱内串行执行运维统计与 KvK 分批清场。
     */
    suspend fun handleAdminMapControl(
        slgWorldCoordActor: SlgWorldCoordActor,
        slgAdminMapControlAsk: SlgAdminMapControlAsk,
    ): SlgAdminMapControlAnswer {
        return worldCoordManager.handleAdminMapControl(slgWorldCoordActor, slgAdminMapControlAsk)
    }

    /*
     功能：在 SlgWorldCoordActor 邮箱内串行更新或注销部队路由索引并刷新不可变只读投影。
     */
    fun handleTroopIndexSync(
        slgWorldCoordActor: SlgWorldCoordActor,
        slgWorldTroopIndexSyncAsk: SlgWorldTroopIndexSyncAsk,
    ) {
        worldCoordManager.handleTroopIndexSync(slgWorldCoordActor, slgWorldTroopIndexSyncAsk)
    }

    /*
     功能：在 SlgWorldCoordActor 邮箱内串行登记或移除静态实体分块索引。
     */
    fun handleObjIndexSync(
        slgWorldCoordActor: SlgWorldCoordActor,
        slgWorldObjIndexSyncAsk: SlgWorldObjIndexSyncAsk,
    ) {
        worldCoordManager.handleObjIndexSync(slgWorldCoordActor, slgWorldObjIndexSyncAsk)
    }

    /*
     功能：在 SlgWorldCoordActor 邮箱内串行维护在线观察者集合。
     */
    fun handleWatcherSync(
        slgWorldCoordActor: SlgWorldCoordActor,
        slgWorldWatcherSyncAsk: SlgWorldWatcherSyncAsk,
    ) {
        worldCoordManager.handleWatcherSync(slgWorldCoordActor, slgWorldWatcherSyncAsk)
    }

    /*
     功能：幂等创建或恢复玩家主城（路由至 SlgWorldCoordActor 单写仲裁）。
     */
    suspend fun spawnCity(slgSpawnCityAsk: SlgSpawnCityAsk): SlgSpawnCityAnswer {
        return worldCoordManager.spawnCity(slgSpawnCityAsk)
    }

    /*
     功能：永久迁服原子摘城（路由至 SlgWorldCoordActor 单写仲裁）。
     */
    suspend fun removeCityForMigrate(slgRemoveCityForMigrateAsk: SlgRemoveCityForMigrateAsk): SlgRemoveCityForMigrateAnswer {
        return worldCoordManager.removeCityForMigrate(slgRemoveCityForMigrateAsk)
    }

    /*
     功能：切换原服主城跨服虚影保护态（路由至 SlgWorldCoordActor 单写仲裁）。
     */
    suspend fun toggleCrossShadow(slgToggleCrossShadowAsk: SlgToggleCrossShadowAsk): SlgToggleCrossShadowAnswer {
        return worldCoordManager.toggleCrossShadow(slgToggleCrossShadowAsk)
    }

    /*
     功能：随机或定点迁城（路由至 SlgWorldCoordActor 单写仲裁）。
     */
    suspend fun relocateCity(slgRelocateCityAsk: SlgRelocateCityAsk): SlgRelocateCityAnswer {
        return worldCoordManager.relocateCity(slgRelocateCityAsk)
    }

    /*
     功能：同步主城护盾与等级（路由至 SlgWorldCoordActor 单写仲裁）。
     */
    suspend fun syncCityState(slgSyncCityStateAsk: SlgSyncCityStateAsk): SlgSyncCityStateAnswer {
        return worldCoordManager.syncCityState(slgSyncCityStateAsk)
    }

    /*
     功能：无锁只读校验玩家是否在本图有活跃部队或集结。
     */
    fun checkPlayerBusy(slgCheckPlayerBusyAsk: SlgCheckPlayerBusyAsk): SlgCheckPlayerBusyAnswer {
        return worldCoordManager.checkPlayerBusy(slgCheckPlayerBusyAsk)
    }

    /*
     功能：订阅大地图视口。
     */
    suspend fun subscribeViewport(slgSubscribeViewportAsk: SlgSubscribeViewportAsk): SlgSubscribeViewportAnswer {
        return worldCoordManager.subscribeViewport(slgSubscribeViewportAsk)
    }

    /*
     功能：注销大地图视口订阅。
     */
    fun unsubscribeViewport(slgUnsubscribeViewportAsk: SlgUnsubscribeViewportAsk): SlgUnsubscribeViewportAnswer {
        return worldCoordManager.unsubscribeViewport(slgUnsubscribeViewportAsk)
    }

    /*
     功能：查询实体详情（优先无锁直读路由投影）。
     */
    suspend fun getObjDetail(slgGetObjDetailAsk: SlgGetObjDetailAsk): SlgGetObjDetailAnswer {
        return worldCoordManager.getObjDetail(slgGetObjDetailAsk)
    }

    /*
     功能：雷达搜索目标。
     */
    suspend fun searchMapObj(slgSearchMapObjAsk: SlgSearchMapObjAsk): SlgSearchMapObjAnswer {
        return worldCoordManager.searchMapObj(slgSearchMapObjAsk)
    }

    /*
     功能：创建出征行军。
     */
    suspend fun createMarch(slgCreateMarchAsk: SlgCreateMarchAsk): SlgCreateMarchAnswer {
        return worldCoordManager.createMarch(slgCreateMarchAsk)
    }

    /*
     功能：改道与战中拉扯（无锁直读部队路由投影，交接瞬间自动邻区回退）。
     */
    suspend fun redirectMarch(slgRedirectMarchAsk: SlgRedirectMarchAsk): SlgRedirectMarchAnswer {
        return worldCoordManager.redirectMarch(slgRedirectMarchAsk)
    }

    /*
     功能：行军加速（无锁直读部队路由投影，交接瞬间自动邻区回退）。
     */
    suspend fun speedupMarch(slgSpeedupMarchAsk: SlgSpeedupMarchAsk): SlgSpeedupMarchAnswer {
        return worldCoordManager.speedupMarch(slgSpeedupMarchAsk)
    }

    /*
     功能：撤军或脱战（无锁直读部队路由投影，交接瞬间自动邻区回退）。
     */
    suspend fun recallMarch(slgRecallMarchAsk: SlgRecallMarchAsk): SlgRecallMarchAnswer {
        return worldCoordManager.recallMarch(slgRecallMarchAsk)
    }

    /*
     功能：高速斥候侦查。
     */
    suspend fun createScout(slgCreateScoutAsk: SlgCreateScoutAsk): SlgCreateScoutAnswer {
        return worldCoordManager.createScout(slgCreateScoutAsk)
    }

    /*
     功能：放置联盟旗帜/要塞（路由至 SlgWorldCoordActor 单写仲裁）。
     */
    suspend fun buildGuildFlag(slgBuildGuildFlagAsk: SlgBuildGuildFlagAsk): SlgBuildGuildFlagAnswer {
        return worldCoordManager.buildGuildFlag(slgBuildGuildFlagAsk)
    }

    /*
     功能：无锁只读查询王座与关隘信息。
     */
    fun getWonderInfo(slgGetWonderInfoAsk: SlgGetWonderInfoAsk): SlgGetWonderInfoAnswer {
        return worldCoordManager.getWonderInfo(slgGetWonderInfoAsk)
    }

    /*
     功能：运维监控与 KvK 分批清场（监控只读，清场走 SlgWorldCoordActor 单写仲裁）。
     */
    suspend fun adminMapControl(slgAdminMapControlAsk: SlgAdminMapControlAsk): SlgAdminMapControlAnswer {
        return worldCoordManager.adminMapControl(slgAdminMapControlAsk)
    }
}
