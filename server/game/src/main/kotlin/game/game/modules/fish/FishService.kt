package game.game.modules.fish

import game.common.actor.Actor
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.fish.manager.FishRoomProxyManager
import game.game.modules.fish.manager.FishSettleManager
import game.game.modules.fish.manager.FishShopManager
import game.game.modules.player.model.Player
import game.game.modules.player.model.PlayerActorId
import game.proto.ChatSendReq
import game.proto.FishBuyBulletReq
import game.proto.FishFireReq
import game.proto.FishJoinRoomReq
import game.proto.FishRoomListReq
import game.proto.FishSitDownReq
import game.proto.FishSwitchCannonReq
import game.rpc.proto.GameFishRewardBatchAnswer
import game.rpc.proto.GameFishRewardBatchAsk
import game.rpc.proto.GameFishSeatLeaveSettleAnswer
import game.rpc.proto.GameFishSeatLeaveSettleAsk

/*
 功能：Game 多人在线捕鱼领域唯一对外服务入口（涵盖场次/房间代理、弹药商店、房间聊天与收益/退弹结账）。
 */
object FishService : IService {
    private val fishRoomProxyManager: FishRoomProxyManager
        get() = SingletonFactory.getInst(FishRoomProxyManager::class.java)

    private val fishShopManager: FishShopManager
        get() = SingletonFactory.getInst(FishShopManager::class.java)

    private val fishSettleManager: FishSettleManager
        get() = SingletonFactory.getInst(FishSettleManager::class.java)

    /*
     功能：查询捕鱼场次列表与各场次活跃房间/人数概览。
     */
    suspend fun handleFishTierList(player: Player) {
        fishRoomProxyManager.handleFishTierList(player)
    }

    /*
     功能：查询指定捕鱼场次的活跃房间列表。
     */
    suspend fun handleFishRoomList(player: Player, request: FishRoomListReq) {
        fishRoomProxyManager.handleFishRoomList(player, request)
    }

    /*
     功能：处理玩家快速进房或加入指定捕鱼房间请求（默认观战态）。
     */
    suspend fun handleFishJoinRoom(player: Player, request: FishJoinRoomReq) {
        fishRoomProxyManager.handleFishJoinRoom(player, request)
    }

    /*
     功能：处理玩家主动退出捕鱼房间请求。
     */
    suspend fun handleFishLeaveRoom(player: Player) {
        fishRoomProxyManager.handleFishLeaveRoom(player)
    }

    /*
     功能：处理玩家入座、一键入座或换座请求（含 Seat-Escrow 子弹托管与失败回滚）。
     */
    suspend fun handleFishSitDown(player: Player, request: FishSitDownReq) {
        fishRoomProxyManager.handleFishSitDown(player, request)
    }

    /*
     功能：处理在座玩家主动离座转为观战请求。
     */
    suspend fun handleFishStandUp(player: Player) {
        fishRoomProxyManager.handleFishStandUp(player)
    }

    /*
     功能：处理在座玩家切换炮台倍率请求。
     */
    suspend fun handleFishSwitchCannon(player: Player, request: FishSwitchCannonReq) {
        fishRoomProxyManager.handleFishSwitchCannon(player, request)
    }

    /*
     功能：处理在座玩家发射炮弹请求。
     */
    suspend fun handleFishFire(player: Player, request: FishFireReq) {
        fishRoomProxyManager.handleFishFire(player, request)
    }

    /*
     功能：查询捕鱼弹药商店货架与当前子弹余额。
     */
    fun handleFishShopList(player: Player) {
        fishShopManager.handleFishShopList(player)
    }

    /*
     功能：消耗大厅豆子购买炮塔子弹包。
     */
    suspend fun handleFishBuyBullet(player: Player, request: FishBuyBulletReq) {
        fishShopManager.handleFishBuyBullet(player, request)
    }

    /*
     功能：读取捕鱼房间聊天历史。
     */
    suspend fun handleFishRoomChatHistory(player: Player) {
        fishRoomProxyManager.handleFishRoomChatHistory(player)
    }

    /*
     功能：发送捕鱼房间聊天消息。
     */
    suspend fun handleFishRoomChatSend(player: Player, request: ChatSendReq) {
        fishRoomProxyManager.handleFishRoomChatSend(player, request)
    }

    /*
     功能：在在线玩家 PlayerActor 邮箱内串行入账捕鱼周期批量收益与任务进度。
     */
    suspend fun applyOnlineFishRewardBatch(
        actor: Actor<PlayerActorId, Player>,
        ask: GameFishRewardBatchAsk,
    ): GameFishRewardBatchAnswer {
        return fishSettleManager.applyOnlineRewardBatch(actor, ask)
    }

    /*
     功能：离线玩家捕鱼收益入账兜底落库。
     */
    suspend fun applyOfflineFishRewardBatch(ask: GameFishRewardBatchAsk): GameFishRewardBatchAnswer {
        return fishSettleManager.applyOfflineRewardBatch(ask)
    }

    /*
     功能：在在线玩家 PlayerActor 邮箱内执行挂机/断线超时/停服离座退弹结清。
     */
    suspend fun applyOnlineFishSeatLeaveSettle(
        actor: Actor<PlayerActorId, Player>,
        ask: GameFishSeatLeaveSettleAsk,
    ): GameFishSeatLeaveSettleAnswer {
        return fishSettleManager.applyOnlineSeatLeaveSettle(actor, ask)
    }

    /*
     功能：离线玩家捕鱼离座退弹与未结清收益兜底落库。
     */
    suspend fun applyOfflineFishSeatLeaveSettle(ask: GameFishSeatLeaveSettleAsk): GameFishSeatLeaveSettleAnswer {
        return fishSettleManager.applyOfflineSeatLeaveSettle(ask)
    }
}
