package game.slg.modules.actorHandler

import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.SlgBuildGuildFlagAnswer
import game.rpc.proto.SlgBuildGuildFlagAsk
import game.rpc.proto.SlgCreateMarchAnswer
import game.rpc.proto.SlgCreateMarchAsk
import game.rpc.proto.SlgCreateScoutAnswer
import game.rpc.proto.SlgCreateScoutAsk
import game.rpc.proto.SlgGetObjDetailAnswer
import game.rpc.proto.SlgGetObjDetailAsk
import game.rpc.proto.SlgLineSegmentSyncAnswer
import game.rpc.proto.SlgLineSegmentSyncAsk
import game.rpc.proto.SlgRecallMarchAnswer
import game.rpc.proto.SlgRecallMarchAsk
import game.rpc.proto.SlgRedirectMarchAnswer
import game.rpc.proto.SlgRedirectMarchAsk
import game.rpc.proto.SlgRegionBattleUpdateAnswer
import game.rpc.proto.SlgRegionBattleUpdateAsk
import game.rpc.proto.SlgRegionShutdownAnswer
import game.rpc.proto.SlgRegionShutdownAsk
import game.rpc.proto.SlgRegionTickAnswer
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
import game.rpc.proto.SlgTroopHandoverAnswer
import game.rpc.proto.SlgTroopHandoverAsk
import game.rpc.proto.SlgUnsubscribeViewportAnswer
import game.rpc.proto.SlgUnsubscribeViewportAsk
import game.slg.modules.region.SlgRegionService
import game.slg.modules.region.actor.SlgRegionActorId
import game.slg.modules.region.actor.SlgRegionActorState

/*
 功能：SLG 100×100 分块 SlgRegionActor 的消息注册入口。
 */
class SlgRegionActorHandler : IActorHandler {
    private val slgRegionService: SlgRegionService
        get() = SingletonFactory.getInst(SlgRegionService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<SlgRegionActorId, SlgRegionActorState> {
            // 功能：（SlgRegionManager 定时器 -> SlgRegionActor）2Hz 行军、采集、刷怪与 30s 脏盘节拍。
            protoRequestSpawn<SlgRegionTickAsk, SlgRegionTickAnswer> { actor ->
                slgRegionService.handleRegionTick(actor, this)
                SlgRegionTickAnswer.newBuilder().setOk(true).build()
            }

            // 功能：（SlgStart.stop -> SlgRegionActor）停服停止节拍并全量刷盘。
            protoRequest<SlgRegionShutdownAsk, SlgRegionShutdownAnswer> { actor ->
                slgRegionService.handleRegionShutdown(actor, this)
                SlgRegionShutdownAnswer.newBuilder().setOk(true).build()
            }

            // 功能：（相邻 SlgRegionActor -> SlgRegionActor）无锁单向跨区部队交接。
            protoRequest<SlgTroopHandoverAsk, SlgTroopHandoverAnswer> { actor ->
                slgRegionService.handleTroopHandover(actor, this)
                SlgTroopHandoverAnswer.newBuilder().setOk(true).build()
            }

            // 功能：（SlgRegionActor -> SlgRegionActor）穿格行军线同步（维度二 AOI）。
            protoRequest<SlgLineSegmentSyncAsk, SlgLineSegmentSyncAnswer> { actor ->
                slgRegionService.handleLineSegmentSync(actor, this)
                SlgLineSegmentSyncAnswer.newBuilder().setOk(true).build()
            }

            // 功能：（SlgBattleActor -> SlgRegionActor）接收 1Hz 战斗帧广播与战毕结算回写。
            protoRequest<SlgRegionBattleUpdateAsk, SlgRegionBattleUpdateAnswer> { actor ->
                slgRegionService.handleBattleUpdate(actor, this)
                SlgRegionBattleUpdateAnswer.newBuilder().setOk(true).build()
            }

            // 功能：（SlgWorldCoord -> SlgRegionActor）视口订阅。
            protoRequest<SlgSubscribeViewportAsk, SlgSubscribeViewportAnswer> { actor ->
                slgRegionService.handleSubscribeViewport(actor, this)
            }

            // 功能：（SlgWorldCoord -> SlgRegionActor）视口退订。
            protoRequest<SlgUnsubscribeViewportAsk, SlgUnsubscribeViewportAnswer> { actor ->
                slgRegionService.handleUnsubscribeViewport(actor, this)
            }

            // 功能：（SlgWorldCoord -> SlgRegionActor）实体详情查询。
            protoRequest<SlgGetObjDetailAsk, SlgGetObjDetailAnswer> { actor ->
                slgRegionService.handleGetObjDetail(actor, this)
            }

            // 功能：（SlgWorldCoord -> SlgRegionActor）分块雷达搜索。
            protoRequest<SlgSearchMapObjAsk, SlgSearchMapObjAnswer> { actor ->
                slgRegionService.handleSearchInRegion(actor, this)
            }

            // 功能：（SlgWorldCoord -> SlgRegionActor）创建或恢复玩家主城。
            protoRequest<SlgSpawnCityAsk, SlgSpawnCityAnswer> { actor ->
                slgRegionService.handleSpawnCity(actor, this)
            }

            // 功能：（SlgWorldCoord -> SlgRegionActor）迁服原子摘城。
            protoRequest<SlgRemoveCityForMigrateAsk, SlgRemoveCityForMigrateAnswer> { actor ->
                slgRegionService.handleRemoveCity(actor, this)
            }

            // 功能：（SlgWorldCoord -> SlgRegionActor）切换原服主城虚影保护态。
            protoRequest<SlgToggleCrossShadowAsk, SlgToggleCrossShadowAnswer> { actor ->
                slgRegionService.handleToggleCrossShadow(actor, this)
            }

            // 功能：（SlgWorldCoord -> SlgRegionActor）同分块迁城。
            protoRequest<SlgRelocateCityAsk, SlgRelocateCityAnswer> { actor ->
                slgRegionService.handleRelocateCityInRegion(actor, this)
            }

            // 功能：（SlgWorldCoord -> SlgRegionActor）同步主城护盾、等级、联盟归属与在途部队联盟归属。
            protoRequest<SlgSyncCityStateAsk, SlgSyncCityStateAnswer> { actor ->
                slgRegionService.handleSyncCityState(actor, this)
            }

            // 功能：（SlgWorldCoord -> SlgRegionActor）创建出征部队。
            protoRequest<SlgCreateMarchAsk, SlgCreateMarchAnswer> { actor ->
                slgRegionService.handleCreateMarch(actor, this)
            }

            // 功能：（SlgWorldCoord -> SlgRegionActor）派出高速斥候。
            protoRequest<SlgCreateScoutAsk, SlgCreateScoutAnswer> { actor ->
                slgRegionService.handleCreateScout(actor, this)
            }

            // 功能：（SlgWorldCoord -> SlgRegionActor）自由行军中途改道/拉扯。
            protoRequest<SlgRedirectMarchAsk, SlgRedirectMarchAnswer> { actor ->
                slgRegionService.handleRedirectMarch(actor, this)
            }

            // 功能：（SlgWorldCoord -> SlgRegionActor）行军加速。
            protoRequest<SlgSpeedupMarchAsk, SlgSpeedupMarchAnswer> { actor ->
                slgRegionService.handleSpeedupMarch(actor, this)
            }

            // 功能：（SlgWorldCoord -> SlgRegionActor）撤军或脱战。
            protoRequest<SlgRecallMarchAsk, SlgRecallMarchAnswer> { actor ->
                slgRegionService.handleRecallMarch(actor, this)
            }

            // 功能：（SlgWorldCoord -> SlgRegionActor）放置联盟旗帜/要塞。
            protoRequest<SlgBuildGuildFlagAsk, SlgBuildGuildFlagAnswer> { actor ->
                slgRegionService.handleBuildGuildFlag(actor, this)
            }
        }
    }
}
