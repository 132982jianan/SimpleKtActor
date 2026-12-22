package game.slg.modules.region

import game.common.actor.ActorManagerService
import game.common.db.DbSlgMapObj
import game.common.db.DbSlgTroop
import game.common.modules.slg.config.SlgConfigModule
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.SlgBuildGuildFlagAnswer
import game.rpc.proto.SlgBuildGuildFlagAsk
import game.rpc.proto.SlgCreateMarchAnswer
import game.rpc.proto.SlgCreateMarchAsk
import game.rpc.proto.SlgCreateScoutAnswer
import game.rpc.proto.SlgCreateScoutAsk
import game.rpc.proto.SlgGetObjDetailAnswer
import game.rpc.proto.SlgGetObjDetailAsk
import game.rpc.proto.SlgLineSegmentSyncAsk
import game.rpc.proto.SlgRecallMarchAnswer
import game.rpc.proto.SlgRecallMarchAsk
import game.rpc.proto.SlgRedirectMarchAnswer
import game.rpc.proto.SlgRedirectMarchAsk
import game.rpc.proto.SlgRegionBattleUpdateAsk
import game.rpc.proto.SlgRegionShutdownAnswer
import game.rpc.proto.SlgRegionShutdownAsk
import game.rpc.proto.SlgRegionTickAsk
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
import game.rpc.proto.SlgTroopHandoverAsk
import game.rpc.proto.SlgUnsubscribeViewportAnswer
import game.rpc.proto.SlgUnsubscribeViewportAsk
import game.slg.modules.region.actor.SlgRegionActor
import game.slg.modules.region.actor.SlgRegionActorId
import game.slg.modules.region.actor.SlgRegionActorState
import game.slg.modules.region.manager.SlgRegionManager
import game.slg.modules.world.model.SlgTerrainMap

/*
 功能：SLG 100×100 大地图分块域对外唯一门面服务，承接全部分块 Actor 初始化、停服刷盘与跨领域调用。
 */
class SlgRegionService : IService {
    private val regionManager: SlgRegionManager
        get() = SingletonFactory.getInst(SlgRegionManager::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    /*
     功能：初始化单个 100×100 分块 RegionActor。
     */
    suspend fun initRegion(
        mapId: Int,
        regionX: Int,
        regionY: Int,
        loadedObjs: List<DbSlgMapObj>,
        loadedTroops: List<DbSlgTroop>,
        terrain: SlgTerrainMap,
    ) {
        regionManager.initRegion(mapId, regionX, regionY, loadedObjs, loadedTroops, terrain)
    }

    /*
     功能：将联盟集结成员的汇合部队派发到对应出发分块。
     */
    suspend fun dispatchRallyJoinMarch(slgCreateMarchAsk: SlgCreateMarchAsk): SlgCreateMarchAnswer? {
        val (regionX, regionY) = resolveRegionCoord(slgCreateMarchAsk.fromX, slgCreateMarchAsk.fromY)
        return actorManagerService.callProto<SlgRegionActorId, SlgCreateMarchAsk, SlgCreateMarchAnswer>(
            SlgRegionActorId(slgCreateMarchAsk.mapId, regionX, regionY),
            slgCreateMarchAsk,
        )
    }

    /*
     功能：将联盟集结合军后的主大军派发到出发分块。
     */
    suspend fun dispatchRallyMainArmy(slgCreateMarchAsk: SlgCreateMarchAsk): SlgCreateMarchAnswer? {
        val (regionX, regionY) = resolveRegionCoord(slgCreateMarchAsk.fromX, slgCreateMarchAsk.fromY)
        return actorManagerService.callProto<SlgRegionActorId, SlgCreateMarchAsk, SlgCreateMarchAnswer>(
            SlgRegionActorId(slgCreateMarchAsk.mapId, regionX, regionY),
            slgCreateMarchAsk,
        )
    }

    /*
     功能：强制召回指定部队（例如集结迟到自动返城或 KvK 清场）。
     */
    suspend fun forceRecallTroop(mapId: Int, playerId: Long, troopId: Long) {
        val regionGridCount = SlgConfigModule.regionGridCount
        val slgRecallMarchAsk = SlgRecallMarchAsk.newBuilder()
            .setMapId(mapId)
            .setPlayerId(playerId)
            .setTroopId(troopId)
            .build()
        for (regionY in 0 until regionGridCount) {
            for (regionX in 0 until regionGridCount) {
                actorManagerService.postProto(SlgRegionActorId(mapId, regionX, regionY), slgRecallMarchAsk)
            }
        }
    }

    /*
     功能：停服时同步通知本图全部 36 个 RegionActor 停止节拍并执行全量强制刷盘。
     */
    suspend fun callAllRegionsShutdown(mapId: Int, reason: String) {
        // 1. 获取分块网格维度并构造停服刷盘请求
        val regionGridCount = SlgConfigModule.regionGridCount
        val slgRegionShutdownAsk = SlgRegionShutdownAsk.newBuilder().setReason(reason).build()
        // 2. 遍历全部 RegionActor 依次同步调用停服刷盘
        for (regionY in 0 until regionGridCount) {
            for (regionX in 0 until regionGridCount) {
                runCatching {
                    actorManagerService.callProto<SlgRegionActorId, SlgRegionShutdownAsk, SlgRegionShutdownAnswer>(
                        SlgRegionActorId(mapId, regionX, regionY),
                        slgRegionShutdownAsk,
                    )
                }
            }
        }
    }

    /*
     功能：处理 SlgRegionActor 2Hz 节拍。
     */
    suspend fun handleRegionTick(slgRegionActor: SlgRegionActor, slgRegionTickAsk: SlgRegionTickAsk) {
        regionManager.handleRegionTick(slgRegionActor, slgRegionTickAsk)
    }

    /*
     功能：处理 SlgRegionActor 停服刷盘。
     */
    suspend fun handleRegionShutdown(slgRegionActor: SlgRegionActor, slgRegionShutdownAsk: SlgRegionShutdownAsk) {
        regionManager.handleRegionShutdown(slgRegionActor, slgRegionShutdownAsk)
    }

    /*
     功能：处理跨区部队无锁交接。
     */
    fun handleTroopHandover(slgRegionActor: SlgRegionActor, slgTroopHandoverAsk: SlgTroopHandoverAsk) {
        regionManager.handleTroopHandover(slgRegionActor, slgTroopHandoverAsk)
    }

    /*
     功能：处理穿格行军线同步。
     */
    fun handleLineSegmentSync(slgRegionActor: SlgRegionActor, slgLineSegmentSyncAsk: SlgLineSegmentSyncAsk) {
        regionManager.handleLineSegmentSync(slgRegionActor, slgLineSegmentSyncAsk)
    }

    /*
     功能：处理视口订阅。
     */
    fun handleSubscribeViewport(
        slgRegionActor: SlgRegionActor,
        slgSubscribeViewportAsk: SlgSubscribeViewportAsk,
    ): SlgSubscribeViewportAnswer {
        return regionManager.handleSubscribeViewport(slgRegionActor, slgSubscribeViewportAsk)
    }

    /*
     功能：处理视口退订。
     */
    fun handleUnsubscribeViewport(
        slgRegionActor: SlgRegionActor,
        slgUnsubscribeViewportAsk: SlgUnsubscribeViewportAsk,
    ): SlgUnsubscribeViewportAnswer {
        return regionManager.handleUnsubscribeViewport(slgRegionActor, slgUnsubscribeViewportAsk)
    }

    /*
     功能：处理静态实体详情查询。
     */
    fun handleGetObjDetail(slgRegionActor: SlgRegionActor, slgGetObjDetailAsk: SlgGetObjDetailAsk): SlgGetObjDetailAnswer {
        return regionManager.handleGetObjDetail(slgRegionActor, slgGetObjDetailAsk)
    }

    /*
     功能：处理分块雷达搜索。
     */
    fun handleSearchInRegion(slgRegionActor: SlgRegionActor, slgSearchMapObjAsk: SlgSearchMapObjAsk): SlgSearchMapObjAnswer {
        return regionManager.handleSearchInRegion(slgRegionActor, slgSearchMapObjAsk)
    }

    /*
     功能：处理建城。
     */
    suspend fun handleSpawnCity(slgRegionActor: SlgRegionActor, slgSpawnCityAsk: SlgSpawnCityAsk): SlgSpawnCityAnswer {
        return regionManager.handleSpawnCity(slgRegionActor, slgSpawnCityAsk)
    }

    /*
     功能：处理迁服摘城。
     */
    suspend fun handleRemoveCity(
        slgRegionActor: SlgRegionActor,
        slgRemoveCityForMigrateAsk: SlgRemoveCityForMigrateAsk,
    ): SlgRemoveCityForMigrateAnswer {
        return regionManager.handleRemoveCity(slgRegionActor, slgRemoveCityForMigrateAsk)
    }

    /*
     功能：处理跨服虚影保护态切换。
     */
    suspend fun handleToggleCrossShadow(
        slgRegionActor: SlgRegionActor,
        slgToggleCrossShadowAsk: SlgToggleCrossShadowAsk,
    ): SlgToggleCrossShadowAnswer {
        return regionManager.handleToggleCrossShadow(slgRegionActor, slgToggleCrossShadowAsk)
    }

    /*
     功能：处理同分块迁城。
     */
    suspend fun handleRelocateCityInRegion(
        slgRegionActor: SlgRegionActor,
        slgRelocateCityAsk: SlgRelocateCityAsk,
    ): SlgRelocateCityAnswer {
        return regionManager.handleRelocateCityInRegion(slgRegionActor, slgRelocateCityAsk)
    }

    /*
     功能：处理主城状态与在途部队联盟归属同步。
     */
    suspend fun handleSyncCityState(
        slgRegionActor: SlgRegionActor,
        slgSyncCityStateAsk: SlgSyncCityStateAsk,
    ): SlgSyncCityStateAnswer {
        return regionManager.handleSyncCityState(slgRegionActor, slgSyncCityStateAsk)
    }

    /*
     功能：处理创建出征行军。
     */
    suspend fun handleCreateMarch(slgRegionActor: SlgRegionActor, slgCreateMarchAsk: SlgCreateMarchAsk): SlgCreateMarchAnswer {
        return regionManager.handleCreateMarch(slgRegionActor, slgCreateMarchAsk)
    }

    /*
     功能：处理斥候侦查。
     */
    suspend fun handleCreateScout(slgRegionActor: SlgRegionActor, slgCreateScoutAsk: SlgCreateScoutAsk): SlgCreateScoutAnswer {
        return regionManager.handleCreateScout(slgRegionActor, slgCreateScoutAsk)
    }

    /*
     功能：处理中途改道/拉扯。
     */
    fun handleRedirectMarch(slgRegionActor: SlgRegionActor, slgRedirectMarchAsk: SlgRedirectMarchAsk): SlgRedirectMarchAnswer {
        return regionManager.handleRedirectMarch(slgRegionActor, slgRedirectMarchAsk)
    }

    /*
     功能：处理行军加速。
     */
    fun handleSpeedupMarch(slgRegionActor: SlgRegionActor, slgSpeedupMarchAsk: SlgSpeedupMarchAsk): SlgSpeedupMarchAnswer {
        return regionManager.handleSpeedupMarch(slgRegionActor, slgSpeedupMarchAsk)
    }

    /*
     功能：处理撤军或脱战。
     */
    suspend fun handleRecallMarch(slgRegionActor: SlgRegionActor, slgRecallMarchAsk: SlgRecallMarchAsk): SlgRecallMarchAnswer {
        return regionManager.handleRecallMarch(slgRegionActor, slgRecallMarchAsk)
    }

    /*
     功能：处理放置联盟旗帜/要塞。
     */
    suspend fun handleBuildGuildFlag(
        slgRegionActor: SlgRegionActor,
        slgBuildGuildFlagAsk: SlgBuildGuildFlagAsk,
    ): SlgBuildGuildFlagAnswer {
        return regionManager.handleBuildGuildFlag(slgRegionActor, slgBuildGuildFlagAsk)
    }

    /*
     功能：处理战斗帧广播与战毕结算回写。
     */
    suspend fun handleBattleUpdate(slgRegionActor: SlgRegionActor, slgRegionBattleUpdateAsk: SlgRegionBattleUpdateAsk) {
        regionManager.handleBattleUpdate(slgRegionActor, slgRegionBattleUpdateAsk)
    }

    /*
     功能：将世界坐标换算为所属分块索引 (regionX, regionY)。
     */
    fun resolveRegionCoord(worldX: Int, worldY: Int): Pair<Int, Int> {
        val regionSize = SlgConfigModule.regionSize
        val regionGridCount = SlgConfigModule.regionGridCount
        val regionX = (worldX / regionSize).coerceIn(0, regionGridCount - 1)
        val regionY = (worldY / regionSize).coerceIn(0, regionGridCount - 1)
        return regionX to regionY
    }
}
