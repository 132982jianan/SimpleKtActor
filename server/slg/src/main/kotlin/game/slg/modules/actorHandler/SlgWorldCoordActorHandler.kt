package game.slg.modules.actorHandler

import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.SlgAdminMapControlAnswer
import game.rpc.proto.SlgAdminMapControlAsk
import game.rpc.proto.SlgBuildGuildFlagAnswer
import game.rpc.proto.SlgBuildGuildFlagAsk
import game.rpc.proto.SlgRelocateCityAnswer
import game.rpc.proto.SlgRelocateCityAsk
import game.rpc.proto.SlgRemoveCityForMigrateAnswer
import game.rpc.proto.SlgRemoveCityForMigrateAsk
import game.rpc.proto.SlgSpawnCityAnswer
import game.rpc.proto.SlgSpawnCityAsk
import game.rpc.proto.SlgSyncCityStateAnswer
import game.rpc.proto.SlgSyncCityStateAsk
import game.rpc.proto.SlgToggleCrossShadowAnswer
import game.rpc.proto.SlgToggleCrossShadowAsk
import game.rpc.proto.SlgWorldCoordInitAnswer
import game.rpc.proto.SlgWorldCoordInitAsk
import game.rpc.proto.SlgWorldObjIndexSyncAnswer
import game.rpc.proto.SlgWorldObjIndexSyncAsk
import game.rpc.proto.SlgWorldShutdownAnswer
import game.rpc.proto.SlgWorldShutdownAsk
import game.rpc.proto.SlgWorldTroopIndexSyncAnswer
import game.rpc.proto.SlgWorldTroopIndexSyncAsk
import game.rpc.proto.SlgWorldWatcherSyncAnswer
import game.rpc.proto.SlgWorldWatcherSyncAsk
import game.slg.modules.world.SlgWorldService
import game.slg.modules.world.actor.SlgWorldCoordActorId
import game.slg.modules.world.actor.SlgWorldCoordActorState

/*
 功能：SLG 单图全局世界协调 SlgWorldCoordActor 的消息注册入口（单写者串行仲裁全部写操作，并刷新无锁只读投影）。
 */
class SlgWorldCoordActorHandler : IActorHandler {
    private val slgWorldService: SlgWorldService
        get() = SingletonFactory.getInst(SlgWorldService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<SlgWorldCoordActorId, SlgWorldCoordActorState> {
            // 功能：（SlgWorldCoordManager.initWorld -> SlgWorldCoordActor）启动装配权威状态并发布只读投影。
            protoRequestSpawn<SlgWorldCoordInitAsk, SlgWorldCoordInitAnswer> { actor ->
                slgWorldService.handleWorldCoordInit(actor, this)
                SlgWorldCoordInitAnswer.newBuilder().setOk(true).build()
            }

            // 功能：（SlgWorldCoordManager.shutdownWorld -> SlgWorldCoordActor）停服前串行关闭写入口。
            protoRequest<SlgWorldShutdownAsk, SlgWorldShutdownAnswer> { actor ->
                slgWorldService.handleWorldCoordShutdown(actor, this)
                SlgWorldShutdownAnswer.newBuilder().setOk(true).build()
            }

            // 功能：（SlgMapRpcImpl -> SlgWorldCoordActor）串行幂等创建或恢复玩家主城。
            protoRequest<SlgSpawnCityAsk, SlgSpawnCityAnswer> { actor ->
                slgWorldService.handleSpawnCity(actor, this)
            }

            // 功能：（SlgMapRpcImpl -> SlgWorldCoordActor）串行原子校验在外部队并摘除主城。
            protoRequest<SlgRemoveCityForMigrateAsk, SlgRemoveCityForMigrateAnswer> { actor ->
                slgWorldService.handleRemoveCityForMigrate(actor, this)
            }

            // 功能：（SlgMapRpcImpl -> SlgWorldCoordActor）串行切换原服主城跨服虚影保护态。
            protoRequest<SlgToggleCrossShadowAsk, SlgToggleCrossShadowAnswer> { actor ->
                slgWorldService.handleToggleCrossShadow(actor, this)
            }

            // 功能：（SlgMapRpcImpl -> SlgWorldCoordActor）串行执行同分块或跨分块迁城。
            protoRequest<SlgRelocateCityAsk, SlgRelocateCityAnswer> { actor ->
                slgWorldService.handleRelocateCity(actor, this)
            }

            // 功能：（SlgMapRpcImpl -> SlgWorldCoordActor）串行同步主城等级、战力、护盾与联盟归属。
            protoRequest<SlgSyncCityStateAsk, SlgSyncCityStateAnswer> { actor ->
                slgWorldService.handleSyncCityState(actor, this)
            }

            // 功能：（SlgMapRpcImpl -> SlgWorldCoordActor）串行放置联盟旗帜/要塞并更新疆域中心。
            protoRequest<SlgBuildGuildFlagAsk, SlgBuildGuildFlagAnswer> { actor ->
                slgWorldService.handleBuildGuildFlag(actor, this)
            }

            // 功能：（SlgMapRpcImpl -> SlgWorldCoordActor）串行执行运维控制与 KvK 分批清场返乡。
            protoRequest<SlgAdminMapControlAsk, SlgAdminMapControlAnswer> { actor ->
                slgWorldService.handleAdminMapControl(actor, this)
            }

            // 功能：（SlgRegionActor / createMarch -> SlgWorldCoordActor）串行更新或注销部队路由索引。
            protoRequest<SlgWorldTroopIndexSyncAsk, SlgWorldTroopIndexSyncAnswer> { actor ->
                slgWorldService.handleTroopIndexSync(actor, this)
                SlgWorldTroopIndexSyncAnswer.newBuilder().setOk(true).build()
            }

            // 功能：（getObjDetail 兜底发现 -> SlgWorldCoordActor）串行补录或移除静态实体分块路由索引。
            protoRequest<SlgWorldObjIndexSyncAsk, SlgWorldObjIndexSyncAnswer> { actor ->
                slgWorldService.handleObjIndexSync(actor, this)
                SlgWorldObjIndexSyncAnswer.newBuilder().setOk(true).build()
            }

            // 功能：（视口订阅/退订 -> SlgWorldCoordActor）串行维护在线观察者集合。
            protoRequest<SlgWorldWatcherSyncAsk, SlgWorldWatcherSyncAnswer> { actor ->
                slgWorldService.handleWatcherSync(actor, this)
                SlgWorldWatcherSyncAnswer.newBuilder().setOk(true).build()
            }
        }
    }
}
