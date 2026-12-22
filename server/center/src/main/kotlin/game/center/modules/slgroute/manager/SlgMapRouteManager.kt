package game.center.modules.slgroute.manager

import game.center.modules.player.CenterPlayerService
import game.center.modules.slgroute.actor.SlgMapRouteActor
import game.center.modules.slgroute.actor.SlgMapRouteActorId
import game.center.modules.slgroute.actor.SlgMapRouteActorState
import game.common.actor.ActorManagerService
import game.common.modules.rank.RankRedisService
import game.common.redis.RedisKeyEnum
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.CenterSlgMigrateSyncAnswer
import game.rpc.proto.CenterSlgMigrateSyncAsk
import game.rpc.proto.CenterSlgRegisterMapNodeAnswer
import game.rpc.proto.CenterSlgRegisterMapNodeAsk
import game.rpc.proto.CenterSlgResolveMapNodeAnswer
import game.rpc.proto.CenterSlgResolveMapNodeAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：SLG 大地图节点路由表与永久迁服榜单/频道切换同步管理器。
 */
object SlgMapRouteManager : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val rankRedisService: RankRedisService
        get() = SingletonFactory.getInst(RankRedisService::class.java)

    private val centerPlayerService: CenterPlayerService
        get() = SingletonFactory.getInst(CenterPlayerService::class.java)

    private val logger = KotlinLogging.logger {}

    /*
     功能：确保 SlgMapRouteActor 状态已初始化。
     */
    private fun ensureState(slgMapRouteActor: SlgMapRouteActor): SlgMapRouteActorState {
        if (!slgMapRouteActor.hasState()) {
            slgMapRouteActor.state = SlgMapRouteActorState()
        }
        return slgMapRouteActor.state
    }

    /*
     功能：处理 SLG 地图节点注册或注销 mapId -> slgNodeId 映射。
     */
    fun handleRegisterMapNode(
        slgMapRouteActor: SlgMapRouteActor,
        centerSlgRegisterMapNodeAsk: CenterSlgRegisterMapNodeAsk,
    ): CenterSlgRegisterMapNodeAnswer {
        // 1. 按注销或注册标志更新 mapId 到 slgNodeId 的内存路由映射
        val slgMapRouteActorState = ensureState(slgMapRouteActor)
        if (centerSlgRegisterMapNodeAsk.unregister) {
            if (slgMapRouteActorState.mapId2SlgNodeIdMap[centerSlgRegisterMapNodeAsk.mapId] == centerSlgRegisterMapNodeAsk.slgNodeId) {
                slgMapRouteActorState.mapId2SlgNodeIdMap.remove(centerSlgRegisterMapNodeAsk.mapId)
                logger.info {
                    "注销 SLG 地图路由: mapId=${centerSlgRegisterMapNodeAsk.mapId}, slgNodeId=${centerSlgRegisterMapNodeAsk.slgNodeId}"
                }
            }
        } else {
            val previousNodeId = slgMapRouteActorState.mapId2SlgNodeIdMap.put(
                centerSlgRegisterMapNodeAsk.mapId,
                centerSlgRegisterMapNodeAsk.slgNodeId,
            )
            if (previousNodeId != centerSlgRegisterMapNodeAsk.slgNodeId) {
                logger.info {
                    "注册 SLG 地图路由: mapId=${centerSlgRegisterMapNodeAsk.mapId} -> slgNodeId=${centerSlgRegisterMapNodeAsk.slgNodeId}"
                }
            } else {
                logger.debug {
                    "幂等刷新 SLG 地图路由: mapId=${centerSlgRegisterMapNodeAsk.mapId} -> slgNodeId=${centerSlgRegisterMapNodeAsk.slgNodeId}"
                }
            }
        }
        // 2. 返回路由变更成功确认
        return CenterSlgRegisterMapNodeAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：按 mapId 查询承载节点 ID 或返回全量映射表。
     */
    fun handleResolveMapNode(
        slgMapRouteActor: SlgMapRouteActor,
        centerSlgResolveMapNodeAsk: CenterSlgResolveMapNodeAsk,
    ): CenterSlgResolveMapNodeAnswer {
        val mapId2NodeIdMap = ensureState(slgMapRouteActor).mapId2SlgNodeIdMap
        val resolvedNodeId = if (centerSlgResolveMapNodeAsk.mapId > 0) mapId2NodeIdMap[centerSlgResolveMapNodeAsk.mapId] ?: 0 else 0
        return CenterSlgResolveMapNodeAnswer.newBuilder()
            .setFound(resolvedNodeId > 0)
            .setSlgNodeId(resolvedNodeId)
            .putAllMapId2NodeIdMap(mapId2NodeIdMap)
            .build()
    }

    /*
     功能：将地图节点注册请求路由至 SlgMapRouteActor。
     */
    suspend fun callRegisterMapNode(
        centerSlgRegisterMapNodeAsk: CenterSlgRegisterMapNodeAsk,
    ): CenterSlgRegisterMapNodeAnswer {
        return actorManagerService.callProto(SlgMapRouteActorId, centerSlgRegisterMapNodeAsk)
            ?: CenterSlgRegisterMapNodeAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：将地图路由解析请求路由至 SlgMapRouteActor。
     */
    suspend fun callResolveMapNode(
        centerSlgResolveMapNodeAsk: CenterSlgResolveMapNodeAsk,
    ): CenterSlgResolveMapNodeAnswer {
        return actorManagerService.callProto(SlgMapRouteActorId, centerSlgResolveMapNodeAsk)
            ?: CenterSlgResolveMapNodeAnswer.newBuilder().setFound(false).build()
    }

    /*
     功能：永久迁服后摘除旧服战力/击杀榜、写入新服榜并切换玩家在 Center 缓存的区服上下文。
     */
    suspend fun handleMigrateSyncRankAndChat(
        centerSlgMigrateSyncAsk: CenterSlgMigrateSyncAsk,
    ): CenterSlgMigrateSyncAnswer {
        // 1. 构造旧服与新服的战力榜和击杀榜 Redis 键，并完成榜单迁移
        val fromPowerKey = RedisKeyEnum.SLG_POWER_RANK.buildKey(centerSlgMigrateSyncAsk.fromSector.toString())
        val toPowerKey = RedisKeyEnum.SLG_POWER_RANK.buildKey(centerSlgMigrateSyncAsk.toSector.toString())
        val fromKillKey = RedisKeyEnum.SLG_KILL_RANK.buildKey(centerSlgMigrateSyncAsk.fromSector.toString())
        val toKillKey = RedisKeyEnum.SLG_KILL_RANK.buildKey(centerSlgMigrateSyncAsk.toSector.toString())
        val nowMillis = rankRedisService.currentRankTimeMillis()

        rankRedisService.removePlayerFromRank(fromPowerKey, centerSlgMigrateSyncAsk.playerId)
        rankRedisService.removePlayerFromRank(fromKillKey, centerSlgMigrateSyncAsk.playerId)
        rankRedisService.updateRankScore(toPowerKey, centerSlgMigrateSyncAsk.playerId, centerSlgMigrateSyncAsk.slgPower, nowMillis)
        rankRedisService.updateRankScore(toKillKey, centerSlgMigrateSyncAsk.playerId, centerSlgMigrateSyncAsk.slgKills, nowMillis)

        // 2. 更新 Center 玩家缓存中的区服 ID 以切换本服聊天上下文
        centerPlayerService.updatePlayerSector(centerSlgMigrateSyncAsk.playerId, centerSlgMigrateSyncAsk.toSector)
        logger.info {
            "永久迁服榜单与聊天上下文切换完成: playerId=${centerSlgMigrateSyncAsk.playerId}, ${centerSlgMigrateSyncAsk.fromSector} -> ${centerSlgMigrateSyncAsk.toSector}"
        }
        return CenterSlgMigrateSyncAnswer.newBuilder().setOk(true).build()
    }
}
