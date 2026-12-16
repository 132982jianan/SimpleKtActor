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
    fun handleWorldCoordInit(actor: SlgWorldCoordActor, ask: SlgWorldCoordInitAsk) {
        worldCoordManager.handleWorldCoordInit(actor, ask)
    }

    /*
     功能：在 SlgWorldCoordActor 邮箱内标记停服状态，禁止新写入口。
     */
    fun handleWorldCoordShutdown(actor: SlgWorldCoordActor, ask: SlgWorldShutdownAsk) {
        worldCoordManager.handleWorldCoordShutdown(actor, ask)
    }

    /*
     功能：在 SlgWorldCoordActor 邮箱内串行幂等创建或恢复玩家主城。
     */
    suspend fun handleSpawnCity(actor: SlgWorldCoordActor, ask: SlgSpawnCityAsk): SlgSpawnCityAnswer {
        return worldCoordManager.handleSpawnCity(actor, ask)
    }

    /*
     功能：在 SlgWorldCoordActor 邮箱内串行原子校验并摘除主城。
     */
    suspend fun handleRemoveCityForMigrate(
        actor: SlgWorldCoordActor,
        ask: SlgRemoveCityForMigrateAsk,
    ): SlgRemoveCityForMigrateAnswer {
        return worldCoordManager.handleRemoveCityForMigrate(actor, ask)
    }

    /*
     功能：在 SlgWorldCoordActor 邮箱内串行切换原服主城跨服虚影保护态。
     */
    suspend fun handleToggleCrossShadow(
        actor: SlgWorldCoordActor,
        ask: SlgToggleCrossShadowAsk,
    ): SlgToggleCrossShadowAnswer {
        return worldCoordManager.handleToggleCrossShadow(actor, ask)
    }

    /*
     功能：在 SlgWorldCoordActor 邮箱内串行执行同分块或跨分块迁城。
     */
    suspend fun handleRelocateCity(actor: SlgWorldCoordActor, ask: SlgRelocateCityAsk): SlgRelocateCityAnswer {
        return worldCoordManager.handleRelocateCity(actor, ask)
    }

    /*
     功能：在 SlgWorldCoordActor 邮箱内串行同步主城护盾、等级与联盟归属。
     */
    suspend fun handleSyncCityState(actor: SlgWorldCoordActor, ask: SlgSyncCityStateAsk): SlgSyncCityStateAnswer {
        return worldCoordManager.handleSyncCityState(actor, ask)
    }

    /*
     功能：在 SlgWorldCoordActor 邮箱内串行放置联盟旗帜/要塞并登记疆域中心。
     */
    suspend fun handleBuildGuildFlag(actor: SlgWorldCoordActor, ask: SlgBuildGuildFlagAsk): SlgBuildGuildFlagAnswer {
        return worldCoordManager.handleBuildGuildFlag(actor, ask)
    }

    /*
     功能：在 SlgWorldCoordActor 邮箱内串行执行运维统计与 KvK 分批清场。
     */
    suspend fun handleAdminMapControl(
        actor: SlgWorldCoordActor,
        ask: SlgAdminMapControlAsk,
    ): SlgAdminMapControlAnswer {
        return worldCoordManager.handleAdminMapControl(actor, ask)
    }

    /*
     功能：在 SlgWorldCoordActor 邮箱内串行更新或注销部队路由索引并刷新不可变只读投影。
     */
    fun handleTroopIndexSync(actor: SlgWorldCoordActor, ask: SlgWorldTroopIndexSyncAsk) {
        worldCoordManager.handleTroopIndexSync(actor, ask)
    }

    /*
     功能：在 SlgWorldCoordActor 邮箱内串行登记或移除静态实体分块索引。
     */
    fun handleObjIndexSync(actor: SlgWorldCoordActor, ask: SlgWorldObjIndexSyncAsk) {
        worldCoordManager.handleObjIndexSync(actor, ask)
    }

    /*
     功能：在 SlgWorldCoordActor 邮箱内串行维护在线观察者集合。
     */
    fun handleWatcherSync(actor: SlgWorldCoordActor, ask: SlgWorldWatcherSyncAsk) {
        worldCoordManager.handleWatcherSync(actor, ask)
    }

    /*
     功能：幂等创建或恢复玩家主城（路由至 SlgWorldCoordActor 单写仲裁）。
     */
    suspend fun spawnCity(ask: SlgSpawnCityAsk): SlgSpawnCityAnswer {
        return worldCoordManager.spawnCity(ask)
    }

    /*
     功能：永久迁服原子摘城（路由至 SlgWorldCoordActor 单写仲裁）。
     */
    suspend fun removeCityForMigrate(ask: SlgRemoveCityForMigrateAsk): SlgRemoveCityForMigrateAnswer {
        return worldCoordManager.removeCityForMigrate(ask)
    }

    /*
     功能：切换原服主城跨服虚影保护态（路由至 SlgWorldCoordActor 单写仲裁）。
     */
    suspend fun toggleCrossShadow(ask: SlgToggleCrossShadowAsk): SlgToggleCrossShadowAnswer {
        return worldCoordManager.toggleCrossShadow(ask)
    }

    /*
     功能：随机或定点迁城（路由至 SlgWorldCoordActor 单写仲裁）。
     */
    suspend fun relocateCity(ask: SlgRelocateCityAsk): SlgRelocateCityAnswer {
        return worldCoordManager.relocateCity(ask)
    }

    /*
     功能：同步主城护盾与等级（路由至 SlgWorldCoordActor 单写仲裁）。
     */
    suspend fun syncCityState(ask: SlgSyncCityStateAsk): SlgSyncCityStateAnswer {
        return worldCoordManager.syncCityState(ask)
    }

    /*
     功能：无锁只读校验玩家是否在本图有活跃部队或集结。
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
     功能：查询实体详情（优先无锁直读路由投影）。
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
     功能：改道与战中拉扯（无锁直读部队路由投影，交接瞬间自动邻区回退）。
     */
    suspend fun redirectMarch(ask: SlgRedirectMarchAsk): SlgRedirectMarchAnswer {
        return worldCoordManager.redirectMarch(ask)
    }

    /*
     功能：行军加速（无锁直读部队路由投影，交接瞬间自动邻区回退）。
     */
    suspend fun speedupMarch(ask: SlgSpeedupMarchAsk): SlgSpeedupMarchAnswer {
        return worldCoordManager.speedupMarch(ask)
    }

    /*
     功能：撤军或脱战（无锁直读部队路由投影，交接瞬间自动邻区回退）。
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
     功能：放置联盟旗帜/要塞（路由至 SlgWorldCoordActor 单写仲裁）。
     */
    suspend fun buildGuildFlag(ask: SlgBuildGuildFlagAsk): SlgBuildGuildFlagAnswer {
        return worldCoordManager.buildGuildFlag(ask)
    }

    /*
     功能：无锁只读查询王座与关隘信息。
     */
    fun getWonderInfo(ask: SlgGetWonderInfoAsk): SlgGetWonderInfoAnswer {
        return worldCoordManager.getWonderInfo(ask)
    }

    /*
     功能：运维监控与 KvK 分批清场（监控只读，清场走 SlgWorldCoordActor 单写仲裁）。
     */
    suspend fun adminMapControl(ask: SlgAdminMapControlAsk): SlgAdminMapControlAnswer {
        return worldCoordManager.adminMapControl(ask)
    }
}
