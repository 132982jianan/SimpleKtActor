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
    private fun ensureState(actor: SlgMapRouteActor): SlgMapRouteActorState {
        if (!actor.hasState()) {
            actor.state = SlgMapRouteActorState()
        }
        return actor.state
    }

    /*
     功能：处理 SLG 地图节点注册或注销 mapId -> slgNodeId 映射。
     */
    fun handleRegisterMapNode(
        actor: SlgMapRouteActor,
        ask: CenterSlgRegisterMapNodeAsk,
    ): CenterSlgRegisterMapNodeAnswer {
        // 1. 按注销或注册标志更新 mapId 到 slgNodeId 的内存路由映射
        val state = ensureState(actor)
        if (ask.unregister) {
            if (state.mapId2SlgNodeIdMap[ask.mapId] == ask.slgNodeId) {
                state.mapId2SlgNodeIdMap.remove(ask.mapId)
                logger.info { "注销 SLG 地图路由: mapId=${ask.mapId}, slgNodeId=${ask.slgNodeId}" }
            }
        } else {
            val prev = state.mapId2SlgNodeIdMap.put(ask.mapId, ask.slgNodeId)
            if (prev != ask.slgNodeId) {
                logger.info { "注册 SLG 地图路由: mapId=${ask.mapId} -> slgNodeId=${ask.slgNodeId}" }
            } else {
                logger.debug { "幂等刷新 SLG 地图路由: mapId=${ask.mapId} -> slgNodeId=${ask.slgNodeId}" }
            }
        }
        // 2. 返回路由变更成功确认
        return CenterSlgRegisterMapNodeAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：按 mapId 查询承载节点 ID 或返回全量映射表。
     */
    fun handleResolveMapNode(
        actor: SlgMapRouteActor,
        ask: CenterSlgResolveMapNodeAsk,
    ): CenterSlgResolveMapNodeAnswer {
        val map = ensureState(actor).mapId2SlgNodeIdMap
        val resolved = if (ask.mapId > 0) map[ask.mapId] ?: 0 else 0
        return CenterSlgResolveMapNodeAnswer.newBuilder()
            .setFound(resolved > 0)
            .setSlgNodeId(resolved)
            .putAllMapId2NodeIdMap(map)
            .build()
    }

    /*
     功能：将地图节点注册请求路由至 SlgMapRouteActor。
     */
    suspend fun callRegisterMapNode(ask: CenterSlgRegisterMapNodeAsk): CenterSlgRegisterMapNodeAnswer {
        return actorManagerService.callProto(SlgMapRouteActorId, ask)
            ?: CenterSlgRegisterMapNodeAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：将地图路由解析请求路由至 SlgMapRouteActor。
     */
    suspend fun callResolveMapNode(ask: CenterSlgResolveMapNodeAsk): CenterSlgResolveMapNodeAnswer {
        return actorManagerService.callProto(SlgMapRouteActorId, ask)
            ?: CenterSlgResolveMapNodeAnswer.newBuilder().setFound(false).build()
    }

    /*
     功能：永久迁服后摘除旧服战力/击杀榜、写入新服榜并切换玩家在 Center 缓存的区服上下文。
     */
    suspend fun handleMigrateSyncRankAndChat(ask: CenterSlgMigrateSyncAsk): CenterSlgMigrateSyncAnswer {
        // 1. 构造旧服与新服的战力榜和击杀榜 Redis 键，并完成榜单迁移
        val fromPowerKey = RedisKeyEnum.SLG_POWER_RANK.buildKey(ask.fromSector.toString())
        val toPowerKey = RedisKeyEnum.SLG_POWER_RANK.buildKey(ask.toSector.toString())
        val fromKillKey = RedisKeyEnum.SLG_KILL_RANK.buildKey(ask.fromSector.toString())
        val toKillKey = RedisKeyEnum.SLG_KILL_RANK.buildKey(ask.toSector.toString())
        val nowMs = rankRedisService.currentRankTimeMillis()

        rankRedisService.removePlayerFromRank(fromPowerKey, ask.playerId)
        rankRedisService.removePlayerFromRank(fromKillKey, ask.playerId)
        rankRedisService.updateRankScore(toPowerKey, ask.playerId, ask.slgPower, nowMs)
        rankRedisService.updateRankScore(toKillKey, ask.playerId, ask.slgKills, nowMs)

        // 2. 更新 Center 玩家缓存中的区服 ID 以切换本服聊天上下文
        centerPlayerService.updatePlayerSector(ask.playerId, ask.toSector)
        logger.info {
            "永久迁服榜单与聊天上下文切换完成: playerId=${ask.playerId}, ${ask.fromSector} -> ${ask.toSector}"
        }
        return CenterSlgMigrateSyncAnswer.newBuilder().setOk(true).build()
    }
}
