package game.game.modules.ball

import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.ball.manager.BallMatchManager
import game.game.modules.ball.manager.BallPlayManager
import game.game.modules.ball.manager.BallSettleManager
import game.game.modules.player.actor.PlayerActor
import game.proto.BallEjectReq
import game.proto.BallLeaveRoomReq
import game.proto.BallMatchStartReq
import game.proto.BallMoveDirReq
import game.proto.BallSplitReq
import game.proto.ChatSendReq
import game.rpc.proto.GameBallMatchSuccessAsk
import game.rpc.proto.GameBallSettleAnswer
import game.rpc.proto.GameBallSettleAsk

/*
 功能：Game 节点球球大作战领域唯一对外入口。
 */
object BallService : IService {
    private val ballMatchManager: BallMatchManager
        get() = SingletonFactory.getInst(BallMatchManager::class.java)

    private val ballPlayManager: BallPlayManager
        get() = SingletonFactory.getInst(BallPlayManager::class.java)

    private val ballSettleManager: BallSettleManager
        get() = SingletonFactory.getInst(BallSettleManager::class.java)

    /*
     功能：处理客户端查询球球大作战场次列表与实时人数请求。
     */
    suspend fun handleTierList(playerActor: PlayerActor) {
        ballMatchManager.handleTierList(playerActor)
    }

    /*
     功能：处理客户端加入球球大作战匹配队列请求。
     */
    suspend fun handleMatchStart(playerActor: PlayerActor, ballMatchStartReq: BallMatchStartReq) {
        ballMatchManager.handleMatchStart(playerActor, ballMatchStartReq)
    }

    /*
     功能：处理客户端取消球球大作战匹配请求。
     */
    suspend fun handleMatchCancel(playerActor: PlayerActor) {
        ballMatchManager.handleMatchCancel(playerActor)
    }

    /*
     功能：处理客户端高频球球移动方向向量上报请求。
     */
    fun handleMoveDir(playerActor: PlayerActor, ballMoveDirReq: BallMoveDirReq) {
        ballPlayManager.handleMoveDir(playerActor, ballMoveDirReq)
    }

    /*
     功能：处理客户端触发 Space 分身弹射请求。
     */
    suspend fun handleSplit(playerActor: PlayerActor, ballSplitReq: BallSplitReq) {
        ballPlayManager.handleSplit(playerActor, ballSplitReq)
    }

    /*
     功能：处理客户端触发 W 吐孢子请求。
     */
    suspend fun handleEject(playerActor: PlayerActor, ballEjectReq: BallEjectReq) {
        ballPlayManager.handleEject(playerActor, ballEjectReq)
    }

    /*
     功能：处理客户端主动退出球球房间请求。
     */
    suspend fun handleLeaveRoom(playerActor: PlayerActor, ballLeaveRoomReq: BallLeaveRoomReq) {
        ballPlayManager.handleLeaveRoom(playerActor, ballLeaveRoomReq)
    }

    /*
     功能：处理查询球球房间聊天历史请求。
     */
    suspend fun handleBallRoomChatHistory(playerActor: PlayerActor) {
        ballPlayManager.handleRoomChatHistory(playerActor)
    }

    /*
     功能：处理发送球球房间聊天消息请求。
     */
    suspend fun handleBallRoomChatSend(playerActor: PlayerActor, chatSendReq: ChatSendReq) {
        ballPlayManager.handleRoomChatSend(playerActor, chatSendReq)
    }

    /*
     功能：在 PlayerActor 邮箱内绑定球球匹配成功的房间并推送通知。
     */
    fun applyBallMatchAssignment(playerActor: PlayerActor, gameBallMatchSuccessAsk: GameBallMatchSuccessAsk) {
        ballMatchManager.applyMatchAssignment(playerActor, gameBallMatchSuccessAsk)
    }

    /*
     功能：在 PlayerActor 邮箱内执行球球在线终局结算或停服退费。
     */
    suspend fun applyOnlineBallSettlement(playerActor: PlayerActor, gameBallSettleAsk: GameBallSettleAsk): GameBallSettleAnswer {
        return ballSettleManager.applyOnlineSettlement(playerActor, gameBallSettleAsk)
    }
}
