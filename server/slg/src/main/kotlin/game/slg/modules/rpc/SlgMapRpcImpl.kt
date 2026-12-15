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
    override suspend fun spawnCity(request: SlgSpawnCityAsk): SlgSpawnCityAnswer {
        return slgWorldService.spawnCity(request)
    }

    /*
     功能：永久迁服原子摘城。
     */
    override suspend fun removeCityForMigrate(request: SlgRemoveCityForMigrateAsk): SlgRemoveCityForMigrateAnswer {
        return slgWorldService.removeCityForMigrate(request)
    }

    /*
     功能：切换原服主城跨服保护虚影态。
     */
    override suspend fun toggleCrossShadow(request: SlgToggleCrossShadowAsk): SlgToggleCrossShadowAnswer {
        return slgWorldService.toggleCrossShadow(request)
    }

    /*
     功能：随机或定点迁城。
     */
    override suspend fun relocateCity(request: SlgRelocateCityAsk): SlgRelocateCityAnswer {
        return slgWorldService.relocateCity(request)
    }

    /*
     功能：同步主城护盾与等级。
     */
    override suspend fun syncCityState(request: SlgSyncCityStateAsk): SlgSyncCityStateAnswer {
        return slgWorldService.syncCityState(request)
    }

    /*
     功能：校验玩家是否在本图有活跃部队或集结。
     */
    override suspend fun checkPlayerBusy(request: SlgCheckPlayerBusyAsk): SlgCheckPlayerBusyAnswer {
        return slgWorldService.checkPlayerBusy(request)
    }

    /*
     功能：订阅或更新视口与无极缩放 LOD。
     */
    override suspend fun subscribeViewport(request: SlgSubscribeViewportAsk): SlgSubscribeViewportAnswer {
        return slgWorldService.subscribeViewport(request)
    }

    /*
     功能：注销视口订阅。
     */
    override suspend fun unsubscribeViewport(request: SlgUnsubscribeViewportAsk): SlgUnsubscribeViewportAnswer {
        return slgWorldService.unsubscribeViewport(request)
    }

    /*
     功能：查询实体详情。
     */
    override suspend fun getObjDetail(request: SlgGetObjDetailAsk): SlgGetObjDetailAnswer {
        return slgWorldService.getObjDetail(request)
    }

    /*
     功能：雷达搜索最近匹配目标。
     */
    override suspend fun searchMapObj(request: SlgSearchMapObjAsk): SlgSearchMapObjAnswer {
        return slgWorldService.searchMapObj(request)
    }

    /*
     功能：创建英雄带兵出征部队。
     */
    override suspend fun createMarch(request: SlgCreateMarchAsk): SlgCreateMarchAnswer {
        return slgWorldService.createMarch(request)
    }

    /*
     功能：自由行军中途改目标与战中拉扯。
     */
    override suspend fun redirectMarch(request: SlgRedirectMarchAsk): SlgRedirectMarchAnswer {
        return slgWorldService.redirectMarch(request)
    }

    /*
     功能：行军加速。
     */
    override suspend fun speedupMarch(request: SlgSpeedupMarchAsk): SlgSpeedupMarchAnswer {
        return slgWorldService.speedupMarch(request)
    }

    /*
     功能：撤军或脱战返城。
     */
    override suspend fun recallMarch(request: SlgRecallMarchAsk): SlgRecallMarchAnswer {
        return slgWorldService.recallMarch(request)
    }

    /*
     功能：派出高速斥候侦查。
     */
    override suspend fun createScout(request: SlgCreateScoutAsk): SlgCreateScoutAnswer {
        return slgWorldService.createScout(request)
    }

    /*
     功能：放置联盟旗帜或要塞。
     */
    override suspend fun buildGuildFlag(request: SlgBuildGuildFlagAsk): SlgBuildGuildFlagAnswer {
        return slgWorldService.buildGuildFlag(request)
    }

    /*
     功能：查询本联盟活跃集结列表。
     */
    override suspend fun listRallies(request: SlgListRalliesAsk): SlgListRalliesAnswer {
        return SlgListRalliesAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .addAllRallies(slgRallyService.listRalliesByGuild(request.guildId))
            .build()
    }

    /*
     功能：发起联盟集结。
     */
    override suspend fun createRally(request: SlgCreateRallyAsk): SlgCreateRallyAnswer {
        return slgRallyService.createRally(request)
    }

    /*
     功能：加入联盟集结。
     */
    override suspend fun joinRally(request: SlgJoinRallyAsk): SlgJoinRallyAnswer {
        return slgRallyService.joinRally(request)
    }

    /*
     功能：查询王座与关隘归属。
     */
    override suspend fun getWonderInfo(request: SlgGetWonderInfoAsk): SlgGetWonderInfoAnswer {
        return slgWorldService.getWonderInfo(request)
    }

    /*
     功能：运维监控与 KvK 清场。
     */
    override suspend fun adminMapControl(request: SlgAdminMapControlAsk): SlgAdminMapControlAnswer {
        return slgWorldService.adminMapControl(request)
    }
}
