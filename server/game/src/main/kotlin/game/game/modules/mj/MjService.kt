package game.game.modules.mj

import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.mj.manager.MjMatchManager
import game.game.modules.mj.manager.MjReplayManager
import game.game.modules.mj.manager.MjRoomProxyManager
import game.game.modules.mj.manager.MjSettleManager
import game.game.modules.player.actor.PlayerActor
import game.proto.ChatSendReq
import game.proto.MjChiReq
import game.proto.MjDiscardReq
import game.proto.MjGangReq
import game.proto.MjMatchStartReq
import game.proto.MjReplayPlayReq
import game.proto.MjTrusteeReq
import game.rpc.proto.GameMjMatchSuccessAsk
import game.rpc.proto.GameMjSettleAnswer
import game.rpc.proto.GameMjSettleAsk

/*
 功能：Game 经典大众麻将玩法领域唯一对外入口，处理麻将客户端请求、匹配绑定、房间聊天转发与两阶段结算。
 */
object MjService : IService {
    private val mjMatchManager: MjMatchManager
        get() = SingletonFactory.getInst(MjMatchManager::class.java)

    private val mjRoomProxyManager: MjRoomProxyManager
        get() = SingletonFactory.getInst(MjRoomProxyManager::class.java)

    private val mjSettleManager: MjSettleManager
        get() = SingletonFactory.getInst(MjSettleManager::class.java)

    private val mjReplayManager: MjReplayManager
        get() = SingletonFactory.getInst(MjReplayManager::class.java)

    /*
     功能：处理查询麻将场次配置列表与排队人数请求。
     */
    suspend fun handleMjTierList(playerActor: PlayerActor) {
        mjMatchManager.handleMjTierList(playerActor)
    }

    /*
     功能：处理开始指定场次麻将匹配请求。
     */
    suspend fun handleMjMatchStart(playerActor: PlayerActor, mjMatchStartReq: MjMatchStartReq) {
        mjMatchManager.handleMjMatchStart(playerActor, mjMatchStartReq)
    }

    /*
     功能：处理取消麻将匹配请求。
     */
    suspend fun handleMjMatchCancel(playerActor: PlayerActor) {
        mjMatchManager.handleMjMatchCancel(playerActor)
    }

    /*
     功能：将匹配成功的麻将房间绑定到在线玩家并推送给客户端。
     */
    fun applyMjMatchAssignment(
        playerActor: PlayerActor,
        gameMjMatchSuccessAsk: GameMjMatchSuccessAsk,
    ) {
        mjMatchManager.applyMjMatchAssignment(playerActor, gameMjMatchSuccessAsk)
    }

    /*
     功能：转发麻将出牌请求至所在麻将房间。
     */
    suspend fun handleMjDiscard(playerActor: PlayerActor, mjDiscardReq: MjDiscardReq) {
        mjRoomProxyManager.handleMjDiscard(playerActor, mjDiscardReq)
    }

    /*
     功能：转发麻将吃牌请求至所在麻将房间。
     */
    suspend fun handleMjChi(playerActor: PlayerActor, mjChiReq: MjChiReq) {
        mjRoomProxyManager.handleMjChi(playerActor, mjChiReq)
    }

    /*
     功能：转发麻将碰牌请求至所在麻将房间。
     */
    suspend fun handleMjPeng(playerActor: PlayerActor) {
        mjRoomProxyManager.handleMjPeng(playerActor)
    }

    /*
     功能：转发麻将杠牌请求（直杠/补杠/暗杠）至所在麻将房间。
     */
    suspend fun handleMjGang(playerActor: PlayerActor, mjGangReq: MjGangReq) {
        mjRoomProxyManager.handleMjGang(playerActor, mjGangReq)
    }

    /*
     功能：转发麻将胡牌请求（自摸/点炮/抢杠胡）至所在麻将房间。
     */
    suspend fun handleMjHu(playerActor: PlayerActor) {
        mjRoomProxyManager.handleMjHu(playerActor)
    }

    /*
     功能：转发麻将过牌请求至所在麻将房间。
     */
    suspend fun handleMjPass(playerActor: PlayerActor) {
        mjRoomProxyManager.handleMjPass(playerActor)
    }

    /*
     功能：转发麻将托管状态切换请求至所在麻将房间。
     */
    suspend fun handleMjTrustee(playerActor: PlayerActor, mjTrusteeReq: MjTrusteeReq) {
        mjRoomProxyManager.handleMjTrustee(playerActor, mjTrusteeReq)
    }

    /*
     功能：转发读取麻将房间聊天历史请求。
     */
    suspend fun handleMjRoomChatHistory(playerActor: PlayerActor) {
        mjRoomProxyManager.handleMjRoomChatHistory(playerActor)
    }

    /*
     功能：转发发送麻将房间聊天消息请求。
     */
    suspend fun handleMjRoomChatSend(playerActor: PlayerActor, chatSendReq: ChatSendReq) {
        mjRoomProxyManager.handleMjRoomChatSend(playerActor, chatSendReq)
    }

    /*
     功能：处理在线玩家的麻将终局两阶段结算。
     */
    suspend fun applyOnlineMjSettlement(
        playerActor: PlayerActor,
        gameMjSettleAsk: GameMjSettleAsk,
    ): GameMjSettleAnswer {
        return mjSettleManager.applyOnlineMjSettlement(playerActor, gameMjSettleAsk)
    }

    /*
     功能：处理离线玩家的麻将终局结算落库兜底。
     */
    suspend fun applyOfflineMjSettlement(gameMjSettleAsk: GameMjSettleAsk): GameMjSettleAnswer {
        return mjSettleManager.applyOfflineMjSettlement(gameMjSettleAsk)
    }

    /*
     功能：查询玩家最近 72 逻辑小时麻将历史摘要。
     */
    suspend fun handleMjReplayList(playerActor: PlayerActor) {
        mjReplayManager.handleMjReplayList(playerActor)
    }

    /*
     功能：校验并下发单局麻将 4 家明牌完整回放。
     */
    suspend fun handleMjReplayPlay(playerActor: PlayerActor, mjReplayPlayReq: MjReplayPlayReq) {
        mjReplayManager.handleMjReplayPlay(playerActor, mjReplayPlayReq)
    }
}
