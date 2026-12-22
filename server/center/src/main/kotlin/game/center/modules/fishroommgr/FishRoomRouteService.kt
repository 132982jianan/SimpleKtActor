package game.center.modules.fishroommgr

import game.center.modules.fishroommgr.actor.FishRoomMgrActor
import game.center.modules.fishroommgr.manager.FishRoomMgrActorManager
import game.center.modules.fishroommgr.actor.FishRoomMgrActorId
import game.center.modules.fishroommgr.actor.FishRoomMgrActorState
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
    suspend fun callFishRoomMgrActorTierStats(centerFishTierStatsAsk: CenterFishTierStatsAsk): CenterFishTierStatsAnswer {
        return fishRoomMgrActorManager.callFishRoomMgrActorTierStats(centerFishTierStatsAsk)
    }

    /*
     功能：查询指定场次的活跃捕鱼房间列表。
     */
    suspend fun callFishRoomMgrActorRoomList(centerFishRoomListAsk: CenterFishRoomListAsk): CenterFishRoomListAnswer {
        return fishRoomMgrActorManager.callFishRoomMgrActorRoomList(centerFishRoomListAsk)
    }

    /*
     功能：为玩家快速分配或校验指定捕鱼房间并登记路由。
     */
    suspend fun callFishRoomMgrActorEnterRoom(centerEnterFishRoomAsk: CenterEnterFishRoomAsk): CenterEnterFishRoomAnswer {
        return fishRoomMgrActorManager.callFishRoomMgrActorEnterRoom(centerEnterFishRoomAsk)
    }

    /*
     功能：同步 Room 上报的捕鱼房间在座/观战人数及玩家离房路由移除。
     */
    suspend fun callFishRoomMgrActorSyncStats(
        centerSyncFishRoomStatsAsk: CenterSyncFishRoomStatsAsk,
    ): CenterSyncFishRoomStatsAnswer {
        return fishRoomMgrActorManager.callFishRoomMgrActorSyncStats(centerSyncFishRoomStatsAsk)
    }

    /*
     功能：注销空房回收或停服的捕鱼房间路由。
     */
    suspend fun callFishRoomMgrActorRoomClosed(
        centerFishRoomClosedAsk: CenterFishRoomClosedAsk,
    ): CenterFishRoomClosedAnswer {
        return fishRoomMgrActorManager.callFishRoomMgrActorRoomClosed(centerFishRoomClosedAsk)
    }

    /*
     功能：单向只读查询玩家当前是否处于捕鱼房间中（供跨玩法互斥与上线重连使用）。
     */
    suspend fun callFishRoomMgrActorQueryPlayerRoom(
        fishRoomMgrQueryPlayerAsk: FishRoomMgrQueryPlayerAsk,
    ): FishRoomMgrQueryPlayerAnswer {
        return fishRoomMgrActorManager.callFishRoomMgrActorQueryPlayerRoom(fishRoomMgrQueryPlayerAsk)
    }

    // ==================== Actor 邮箱内处理入口 ====================

    /*
     功能：在 FishRoomMgrActor 邮箱内统计各场次房间数与人数。
     */
    fun handleFishRoomTierStats(fishRoomMgrActor: FishRoomMgrActor): CenterFishTierStatsAnswer {
        return fishRoomMgrActorManager.handleFishRoomTierStats(fishRoomMgrActor)
    }

    /*
     功能：在 FishRoomMgrActor 邮箱内查询指定场次房间列表。
     */
    fun handleFishRoomList(
        fishRoomMgrActor: FishRoomMgrActor,
        centerFishRoomListAsk: CenterFishRoomListAsk,
    ): CenterFishRoomListAnswer {
        return fishRoomMgrActorManager.handleFishRoomList(fishRoomMgrActor, centerFishRoomListAsk)
    }

    /*
     功能：在 FishRoomMgrActor 邮箱内分配或校验捕鱼房间并登记玩家路由。
     */
    suspend fun handleFishRoomEnter(
        fishRoomMgrActor: FishRoomMgrActor,
        centerEnterFishRoomAsk: CenterEnterFishRoomAsk,
    ): CenterEnterFishRoomAnswer {
        return fishRoomMgrActorManager.handleFishRoomEnter(fishRoomMgrActor, centerEnterFishRoomAsk)
    }

    /*
     功能：在 FishRoomMgrActor 邮箱内更新房间人数并清理离房玩家路由。
     */
    fun handleFishRoomSyncStats(
        fishRoomMgrActor: FishRoomMgrActor,
        centerSyncFishRoomStatsAsk: CenterSyncFishRoomStatsAsk,
    ): CenterSyncFishRoomStatsAnswer {
        return fishRoomMgrActorManager.handleFishRoomSyncStats(fishRoomMgrActor, centerSyncFishRoomStatsAsk)
    }

    /*
     功能：在 FishRoomMgrActor 邮箱内注销已关闭的捕鱼房间路由。
     */
    fun handleFishRoomClosed(
        fishRoomMgrActor: FishRoomMgrActor,
        centerFishRoomClosedAsk: CenterFishRoomClosedAsk,
    ): CenterFishRoomClosedAnswer {
        return fishRoomMgrActorManager.handleFishRoomClosed(fishRoomMgrActor, centerFishRoomClosedAsk)
    }

    /*
     功能：在 FishRoomMgrActor 邮箱内只读查询玩家捕鱼房间路由。
     */
    fun handleFishRoomQueryPlayer(
        fishRoomMgrActor: FishRoomMgrActor,
        fishRoomMgrQueryPlayerAsk: FishRoomMgrQueryPlayerAsk,
    ): FishRoomMgrQueryPlayerAnswer {
        return fishRoomMgrActorManager.handleFishRoomQueryPlayer(fishRoomMgrActor, fishRoomMgrQueryPlayerAsk)
    }
}
