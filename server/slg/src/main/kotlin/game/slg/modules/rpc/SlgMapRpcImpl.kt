package game.slg.modules.rpc

import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.ErrorCode
import game.rpc.proto.SlgAdminMapControlAnswer
import game.rpc.proto.SlgAdminMapControlAsk
import game.rpc.proto.SlgBuildGuildFlagAnswer
import game.rpc.proto.SlgBuildGuildFlagAsk
import game.rpc.proto.SlgCheckPlayerBusyAnswer
import game.rpc.proto.SlgCheckPlayerBusyAsk
import game.rpc.proto.SlgCreateMarchAnswer
import game.rpc.proto.SlgCreateMarchAsk
import game.rpc.proto.SlgCreateRallyAnswer
import game.rpc.proto.SlgCreateRallyAsk
import game.rpc.proto.SlgCreateScoutAnswer
import game.rpc.proto.SlgCreateScoutAsk
import game.rpc.proto.SlgGetObjDetailAnswer
import game.rpc.proto.SlgGetObjDetailAsk
import game.rpc.proto.SlgGetWonderInfoAnswer
import game.rpc.proto.SlgGetWonderInfoAsk
import game.rpc.proto.SlgJoinRallyAnswer
import game.rpc.proto.SlgJoinRallyAsk
import game.rpc.proto.SlgListRalliesAnswer
import game.rpc.proto.SlgListRalliesAsk
import game.rpc.proto.SlgMapRpcServiceGrpcKt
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
import game.slg.modules.rally.SlgRallyService
import game.slg.modules.world.SlgWorldService

/*
 功能：SLG 大地图独立进程 gRPC 服务实现，统一将全部 20 个大地图/行军/战斗/集结/运维 RPC 委托给 SlgWorldService 与 SlgRallyService。
 */
class SlgMapRpcImpl : SlgMapRpcServiceGrpcKt.SlgMapRpcServiceCoroutineImplBase(), IService {
    private val slgWorldService: SlgWorldService
        get() = SingletonFactory.getInst(SlgWorldService::class.java)

    private val slgRallyService: SlgRallyService
        get() = SingletonFactory.getInst(SlgRallyService::class.java)

    /*
     功能：幂等创建或恢复玩家主城。
     */
    override suspend fun spawnCity(slgSpawnCityAsk: SlgSpawnCityAsk): SlgSpawnCityAnswer {
        return slgWorldService.spawnCity(slgSpawnCityAsk)
    }

    /*
     功能：永久迁服原子摘城。
     */
    override suspend fun removeCityForMigrate(slgRemoveCityForMigrateAsk: SlgRemoveCityForMigrateAsk): SlgRemoveCityForMigrateAnswer {
        return slgWorldService.removeCityForMigrate(slgRemoveCityForMigrateAsk)
    }

    /*
     功能：切换原服主城跨服保护虚影态。
     */
    override suspend fun toggleCrossShadow(slgToggleCrossShadowAsk: SlgToggleCrossShadowAsk): SlgToggleCrossShadowAnswer {
        return slgWorldService.toggleCrossShadow(slgToggleCrossShadowAsk)
    }

    /*
     功能：随机或定点迁城。
     */
    override suspend fun relocateCity(slgRelocateCityAsk: SlgRelocateCityAsk): SlgRelocateCityAnswer {
        return slgWorldService.relocateCity(slgRelocateCityAsk)
    }

    /*
     功能：同步主城护盾与等级。
     */
    override suspend fun syncCityState(slgSyncCityStateAsk: SlgSyncCityStateAsk): SlgSyncCityStateAnswer {
        return slgWorldService.syncCityState(slgSyncCityStateAsk)
    }

    /*
     功能：校验玩家是否在本图有活跃部队或集结。
     */
    override suspend fun checkPlayerBusy(slgCheckPlayerBusyAsk: SlgCheckPlayerBusyAsk): SlgCheckPlayerBusyAnswer {
        return slgWorldService.checkPlayerBusy(slgCheckPlayerBusyAsk)
    }

    /*
     功能：订阅或更新视口与无极缩放 LOD。
     */
    override suspend fun subscribeViewport(slgSubscribeViewportAsk: SlgSubscribeViewportAsk): SlgSubscribeViewportAnswer {
        return slgWorldService.subscribeViewport(slgSubscribeViewportAsk)
    }

    /*
     功能：注销视口订阅。
     */
    override suspend fun unsubscribeViewport(slgUnsubscribeViewportAsk: SlgUnsubscribeViewportAsk): SlgUnsubscribeViewportAnswer {
        return slgWorldService.unsubscribeViewport(slgUnsubscribeViewportAsk)
    }

    /*
     功能：查询实体详情。
     */
    override suspend fun getObjDetail(slgGetObjDetailAsk: SlgGetObjDetailAsk): SlgGetObjDetailAnswer {
        return slgWorldService.getObjDetail(slgGetObjDetailAsk)
    }

    /*
     功能：雷达搜索最近匹配目标。
     */
    override suspend fun searchMapObj(slgSearchMapObjAsk: SlgSearchMapObjAsk): SlgSearchMapObjAnswer {
        return slgWorldService.searchMapObj(slgSearchMapObjAsk)
    }

    /*
     功能：创建英雄带兵出征部队。
     */
    override suspend fun createMarch(slgCreateMarchAsk: SlgCreateMarchAsk): SlgCreateMarchAnswer {
        return slgWorldService.createMarch(slgCreateMarchAsk)
    }

    /*
     功能：自由行军中途改目标与战中拉扯。
     */
    override suspend fun redirectMarch(slgRedirectMarchAsk: SlgRedirectMarchAsk): SlgRedirectMarchAnswer {
        return slgWorldService.redirectMarch(slgRedirectMarchAsk)
    }

    /*
     功能：行军加速。
     */
    override suspend fun speedupMarch(slgSpeedupMarchAsk: SlgSpeedupMarchAsk): SlgSpeedupMarchAnswer {
        return slgWorldService.speedupMarch(slgSpeedupMarchAsk)
    }

    /*
     功能：撤军或脱战返城。
     */
    override suspend fun recallMarch(slgRecallMarchAsk: SlgRecallMarchAsk): SlgRecallMarchAnswer {
        return slgWorldService.recallMarch(slgRecallMarchAsk)
    }

    /*
     功能：派出高速斥候侦查。
     */
    override suspend fun createScout(slgCreateScoutAsk: SlgCreateScoutAsk): SlgCreateScoutAnswer {
        return slgWorldService.createScout(slgCreateScoutAsk)
    }

    /*
     功能：放置联盟旗帜或要塞。
     */
    override suspend fun buildGuildFlag(slgBuildGuildFlagAsk: SlgBuildGuildFlagAsk): SlgBuildGuildFlagAnswer {
        return slgWorldService.buildGuildFlag(slgBuildGuildFlagAsk)
    }

    /*
     功能：查询本联盟活跃集结列表。
     */
    override suspend fun listRallies(slgListRalliesAsk: SlgListRalliesAsk): SlgListRalliesAnswer {
        return SlgListRalliesAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .addAllRallies(slgRallyService.listRalliesByGuild(slgListRalliesAsk.guildId))
            .build()
    }

    /*
     功能：发起联盟集结。
     */
    override suspend fun createRally(slgCreateRallyAsk: SlgCreateRallyAsk): SlgCreateRallyAnswer {
        return slgRallyService.createRally(slgCreateRallyAsk)
    }

    /*
     功能：加入联盟集结。
     */
    override suspend fun joinRally(slgJoinRallyAsk: SlgJoinRallyAsk): SlgJoinRallyAnswer {
        return slgRallyService.joinRally(slgJoinRallyAsk)
    }

    /*
     功能：查询王座与关隘归属。
     */
    override suspend fun getWonderInfo(slgGetWonderInfoAsk: SlgGetWonderInfoAsk): SlgGetWonderInfoAnswer {
        return slgWorldService.getWonderInfo(slgGetWonderInfoAsk)
    }

    /*
     功能：运维监控与 KvK 清场。
     */
    override suspend fun adminMapControl(slgAdminMapControlAsk: SlgAdminMapControlAsk): SlgAdminMapControlAnswer {
        return slgWorldService.adminMapControl(slgAdminMapControlAsk)
    }
}
