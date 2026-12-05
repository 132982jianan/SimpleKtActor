package game.center.modules.fishroommgr

import game.center.modules.fishroommgr.manager.FishRoomMgrActorManager
import game.center.modules.fishroommgr.model.FishRoomMgrActorId
import game.center.modules.fishroommgr.model.FishRoomMgrActorState
import game.common.actor.Actor
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.CenterEnterFishRoomAnswer
import game.rpc.proto.CenterEnterFishRoomAsk
import game.rpc.proto.CenterFishRoomClosedAnswer
import game.rpc.proto.CenterFishRoomClosedAsk
import game.rpc.proto.CenterFishRoomListAnswer
import game.rpc.proto.CenterFishRoomListAsk
import game.rpc.proto.CenterFishTierStatsAnswer
import game.rpc.proto.CenterFishTierStatsAsk
import game.rpc.proto.CenterSyncFishRoomStatsAnswer
import game.rpc.proto.CenterSyncFishRoomStatsAsk
import game.rpc.proto.FishRoomMgrQueryPlayerAnswer
import game.rpc.proto.FishRoomMgrQueryPlayerAsk

/*
 功能：Center 捕鱼房间路由与多场次动态房间池领域唯一对外服务入口。
 */
object FishRoomRouteService : IService {
    private val fishRoomMgrActorManager: FishRoomMgrActorManager
        get() = SingletonFactory.getInst(FishRoomMgrActorManager::class.java)

    /*
     功能：查询各捕鱼场次当前活跃房间数与总人数。
     */
    suspend fun callFishRoomMgrActorTierStats(request: CenterFishTierStatsAsk): CenterFishTierStatsAnswer {
        return fishRoomMgrActorManager.callFishRoomMgrActorTierStats(request)
    }

    /*
     功能：查询指定场次的活跃捕鱼房间列表。
     */
    suspend fun callFishRoomMgrActorRoomList(request: CenterFishRoomListAsk): CenterFishRoomListAnswer {
        return fishRoomMgrActorManager.callFishRoomMgrActorRoomList(request)
    }

    /*
     功能：为玩家快速分配或校验指定捕鱼房间并登记路由。
     */
    suspend fun callFishRoomMgrActorEnterRoom(request: CenterEnterFishRoomAsk): CenterEnterFishRoomAnswer {
        return fishRoomMgrActorManager.callFishRoomMgrActorEnterRoom(request)
    }

    /*
     功能：同步 Room 上报的捕鱼房间在座/观战人数及玩家离房路由移除。
     */
    suspend fun callFishRoomMgrActorSyncStats(request: CenterSyncFishRoomStatsAsk): CenterSyncFishRoomStatsAnswer {
        return fishRoomMgrActorManager.callFishRoomMgrActorSyncStats(request)
    }

    /*
     功能：注销空房回收或停服的捕鱼房间路由。
     */
    suspend fun callFishRoomMgrActorRoomClosed(request: CenterFishRoomClosedAsk): CenterFishRoomClosedAnswer {
        return fishRoomMgrActorManager.callFishRoomMgrActorRoomClosed(request)
    }

    /*
     功能：单向只读查询玩家当前是否处于捕鱼房间中（供跨玩法互斥与上线重连使用）。
     */
    suspend fun callFishRoomMgrActorQueryPlayerRoom(request: FishRoomMgrQueryPlayerAsk): FishRoomMgrQueryPlayerAnswer {
        return fishRoomMgrActorManager.callFishRoomMgrActorQueryPlayerRoom(request)
    }

    // ==================== Actor 邮箱内处理入口 ====================

    /*
     功能：在 FishRoomMgrActor 邮箱内统计各场次房间数与人数。
     */
    fun handleFishRoomTierStats(
        actor: Actor<FishRoomMgrActorId, FishRoomMgrActorState>,
        spawning: Boolean,
    ): CenterFishTierStatsAnswer {
        return fishRoomMgrActorManager.handleFishRoomTierStats(actor, spawning)
    }

    /*
     功能：在 FishRoomMgrActor 邮箱内查询指定场次房间列表。
     */
    fun handleFishRoomList(
        actor: Actor<FishRoomMgrActorId, FishRoomMgrActorState>,
        request: CenterFishRoomListAsk,
        spawning: Boolean,
    ): CenterFishRoomListAnswer {
        return fishRoomMgrActorManager.handleFishRoomList(actor, request, spawning)
    }

    /*
     功能：在 FishRoomMgrActor 邮箱内分配或校验捕鱼房间并登记玩家路由。
     */
    suspend fun handleFishRoomEnter(
        actor: Actor<FishRoomMgrActorId, FishRoomMgrActorState>,
        request: CenterEnterFishRoomAsk,
        spawning: Boolean,
    ): CenterEnterFishRoomAnswer {
        return fishRoomMgrActorManager.handleFishRoomEnter(actor, request, spawning)
    }

    /*
     功能：在 FishRoomMgrActor 邮箱内更新房间人数并清理离房玩家路由。
     */
    fun handleFishRoomSyncStats(
        actor: Actor<FishRoomMgrActorId, FishRoomMgrActorState>,
        request: CenterSyncFishRoomStatsAsk,
        spawning: Boolean,
    ): CenterSyncFishRoomStatsAnswer {
        return fishRoomMgrActorManager.handleFishRoomSyncStats(actor, request, spawning)
    }

    /*
     功能：在 FishRoomMgrActor 邮箱内注销已关闭的捕鱼房间路由。
     */
    fun handleFishRoomClosed(
        actor: Actor<FishRoomMgrActorId, FishRoomMgrActorState>,
        request: CenterFishRoomClosedAsk,
        spawning: Boolean,
    ): CenterFishRoomClosedAnswer {
        return fishRoomMgrActorManager.handleFishRoomClosed(actor, request, spawning)
    }

    /*
     功能：在 FishRoomMgrActor 邮箱内只读查询玩家捕鱼房间路由。
     */
    fun handleFishRoomQueryPlayer(
        actor: Actor<FishRoomMgrActorId, FishRoomMgrActorState>,
        request: FishRoomMgrQueryPlayerAsk,
        spawning: Boolean,
    ): FishRoomMgrQueryPlayerAnswer {
        return fishRoomMgrActorManager.handleFishRoomQueryPlayer(actor, request, spawning)
    }
}
