package game.game.modules.ddz

import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.ddz.manager.DdzMatchManager
import game.game.modules.ddz.manager.DdzReplayManager
import game.game.modules.ddz.manager.DdzRoomProxyManager
import game.game.modules.ddz.manager.DdzSettleManager
import game.game.modules.player.actor.PlayerActor
import game.proto.ChatSendReq
import game.proto.DdzBidReq
import game.proto.DdzMatchStartReq
import game.proto.DdzPlayReq
import game.proto.DdzReplayPlayReq
import game.proto.DdzTrusteeReq
import game.rpc.proto.GameDdzMatchSuccessAsk
import game.rpc.proto.GameDdzSettleAnswer
import game.rpc.proto.GameDdzSettleAsk

/*
 功能：Game 斗地主玩法领域唯一对外入口，处理斗地主客户端请求、匹配绑定、房间聊天转发与两阶段结算。
 */
object DdzService : IService {
    private val ddzMatchManager: DdzMatchManager
        get() = SingletonFactory.getInst(DdzMatchManager::class.java)

    private val ddzRoomProxyManager: DdzRoomProxyManager
        get() = SingletonFactory.getInst(DdzRoomProxyManager::class.java)

    private val ddzSettleManager: DdzSettleManager
        get() = SingletonFactory.getInst(DdzSettleManager::class.java)

    private val ddzReplayManager: DdzReplayManager
        get() = SingletonFactory.getInst(DdzReplayManager::class.java)

    /*
     功能：处理查询斗地主场次配置列表与排队人数请求。
     */
    suspend fun handleDdzTierList(playerActor: PlayerActor) {
        ddzMatchManager.handleDdzTierList(playerActor)
    }

    /*
     功能：处理开始指定场次斗地主匹配请求。
     */
    suspend fun handleDdzMatchStart(playerActor: PlayerActor, ddzMatchStartReq: DdzMatchStartReq) {
        ddzMatchManager.handleDdzMatchStart(playerActor, ddzMatchStartReq)
    }

    /*
     功能：处理取消斗地主匹配请求。
     */
    suspend fun handleDdzMatchCancel(playerActor: PlayerActor) {
        ddzMatchManager.handleDdzMatchCancel(playerActor)
    }

    /*
     功能：将匹配成功的斗地主房间绑定到在线玩家并推送给客户端。
     */
    fun applyDdzMatchAssignment(
        playerActor: PlayerActor,
        gameDdzMatchSuccessAsk: GameDdzMatchSuccessAsk,
    ) {
        ddzMatchManager.applyDdzMatchAssignment(playerActor, gameDdzMatchSuccessAsk)
    }

    /*
     功能：转发叫分请求至所在斗地主房间。
     */
    suspend fun handleDdzBid(playerActor: PlayerActor, ddzBidReq: DdzBidReq) {
        ddzRoomProxyManager.handleDdzBid(playerActor, ddzBidReq)
    }

    /*
     功能：转发出牌请求至所在斗地主房间。
     */
    suspend fun handleDdzPlay(playerActor: PlayerActor, ddzPlayReq: DdzPlayReq) {
        ddzRoomProxyManager.handleDdzPlay(playerActor, ddzPlayReq)
    }

    /*
     功能：转发不出/过牌请求至所在斗地主房间。
     */
    suspend fun handleDdzPass(playerActor: PlayerActor) {
        ddzRoomProxyManager.handleDdzPass(playerActor)
    }

    /*
     功能：转发托管切换请求至所在斗地主房间。
     */
    suspend fun handleDdzTrustee(playerActor: PlayerActor, ddzTrusteeReq: DdzTrusteeReq) {
        ddzRoomProxyManager.handleDdzTrustee(playerActor, ddzTrusteeReq)
    }

    /*
     功能：转发读取斗地主房间聊天历史请求。
     */
    suspend fun handleDdzRoomChatHistory(playerActor: PlayerActor) {
        ddzRoomProxyManager.handleDdzRoomChatHistory(playerActor)
    }

    /*
     功能：转发发送斗地主房间聊天消息请求。
     */
    suspend fun handleDdzRoomChatSend(playerActor: PlayerActor, chatSendReq: ChatSendReq) {
        ddzRoomProxyManager.handleDdzRoomChatSend(playerActor, chatSendReq)
    }

    /*
     功能：处理在线玩家的斗地主终局两阶段结算。
     */
    suspend fun applyOnlineDdzSettlement(
        playerActor: PlayerActor,
        gameDdzSettleAsk: GameDdzSettleAsk,
    ): GameDdzSettleAnswer {
        return ddzSettleManager.applyOnlineDdzSettlement(playerActor, gameDdzSettleAsk)
    }

    /*
     功能：处理离线玩家的斗地主终局结算落库兜底。
     */
    suspend fun applyOfflineDdzSettlement(gameDdzSettleAsk: GameDdzSettleAsk): GameDdzSettleAnswer {
        return ddzSettleManager.applyOfflineDdzSettlement(gameDdzSettleAsk)
    }

    /*
     功能：查询玩家最近 72 逻辑小时斗地主历史摘要。
     */
    suspend fun handleDdzReplayList(playerActor: PlayerActor) {
        ddzReplayManager.handleDdzReplayList(playerActor)
    }

    /*
     功能：校验并下发单局斗地主完整明牌回放。
     */
    suspend fun handleDdzReplayPlay(playerActor: PlayerActor, ddzReplayPlayReq: DdzReplayPlayReq) {
        ddzReplayManager.handleDdzReplayPlay(playerActor, ddzReplayPlayReq)
    }
}
