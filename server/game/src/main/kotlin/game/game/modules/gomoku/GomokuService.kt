package game.game.modules.gomoku

import game.common.actor.Actor
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.gomoku.manager.GomokuMatchManager
import game.game.modules.gomoku.manager.GomokuReplayManager
import game.game.modules.gomoku.manager.GomokuRoomProxyManager
import game.game.modules.gomoku.manager.GomokuSettleManager
import game.game.modules.player.model.Player
import game.game.modules.player.actor.PlayerActor
import game.proto.ChatSendReq
import game.proto.GomokuDrawRespondReq
import game.proto.GomokuMoveReq
import game.proto.GomokuReplayPlayReq
import game.rpc.proto.GameGomokuMatchSuccessAsk
import game.rpc.proto.GameGomokuSettleAnswer
import game.rpc.proto.GameGomokuSettleAsk

/*
 功能：Game 节点经典五子棋玩法领域唯一对外入口（匹配、对局转发、终局结算与 72 小时棋谱回放）。
 */
object GomokuService : IService {
    private val gomokuMatchManager: GomokuMatchManager
        get() = SingletonFactory.getInst(GomokuMatchManager::class.java)

    private val gomokuRoomProxyManager: GomokuRoomProxyManager
        get() = SingletonFactory.getInst(GomokuRoomProxyManager::class.java)

    private val gomokuSettleManager: GomokuSettleManager
        get() = SingletonFactory.getInst(GomokuSettleManager::class.java)

    private val gomokuReplayManager: GomokuReplayManager
        get() = SingletonFactory.getInst(GomokuReplayManager::class.java)

    /*
     功能：处理玩家开始五子棋快速匹配请求。
     */
    suspend fun handleGomokuMatchStart(player: Player) {
        gomokuMatchManager.handleGomokuMatchStart(player)
    }

    /*
     功能：处理玩家取消五子棋快速匹配请求。
     */
    suspend fun handleGomokuMatchCancel(player: Player) {
        gomokuMatchManager.handleGomokuMatchCancel(player)
    }

    /*
     功能：绑定五子棋匹配成功的房间并推送对局信息。
     */
    fun applyGomokuMatchAssignment(playerActor: PlayerActor, gameGomokuMatchSuccessAsk: GameGomokuMatchSuccessAsk) {
        gomokuMatchManager.applyGomokuMatchAssignment(playerActor, gameGomokuMatchSuccessAsk)
    }

    /*
     功能：处理五子棋落子请求。
     */
    suspend fun handleGomokuMove(player: Player, gomokuMoveReq: GomokuMoveReq) {
        gomokuRoomProxyManager.handleGomokuMove(player, gomokuMoveReq)
    }

    /*
     功能：处理五子棋认输请求。
     */
    suspend fun handleGomokuResign(player: Player) {
        gomokuRoomProxyManager.handleGomokuResign(player)
    }

    /*
     功能：处理五子棋发起求和请求。
     */
    suspend fun handleGomokuDrawOffer(player: Player) {
        gomokuRoomProxyManager.handleGomokuDrawOffer(player)
    }

    /*
     功能：处理五子棋回应求和请求。
     */
    suspend fun handleGomokuDrawRespond(player: Player, gomokuDrawRespondReq: GomokuDrawRespondReq) {
        gomokuRoomProxyManager.handleGomokuDrawRespond(player, gomokuDrawRespondReq)
    }

    /*
     功能：处理读取五子棋房间聊天历史请求。
     */
    suspend fun handleGomokuRoomChatHistory(player: Player) {
        gomokuRoomProxyManager.handleGomokuRoomChatHistory(player)
    }

    /*
     功能：处理发送五子棋房间聊天消息请求。
     */
    suspend fun handleGomokuRoomChatSend(player: Player, chatSendReq: ChatSendReq) {
        gomokuRoomProxyManager.handleGomokuRoomChatSend(player, chatSendReq)
    }

    /*
     功能：将在线五子棋对局终局结算计入玩家主档并同步榜单与任务。
     */
    suspend fun applyOnlineGomokuSettlement(
        playerActor: PlayerActor,
        gameGomokuSettleAsk: GameGomokuSettleAsk,
    ): GameGomokuSettleAnswer {
        return gomokuSettleManager.applyGomokuSettlement(playerActor, gameGomokuSettleAsk)
    }

    /*
     功能：处理离线玩家五子棋对局终局结算兜底落库。
     */
    suspend fun applyOfflineGomokuSettlement(gameGomokuSettleAsk: GameGomokuSettleAsk): GameGomokuSettleAnswer {
        return gomokuSettleManager.applyOfflineGomokuSettlement(gameGomokuSettleAsk)
    }

    /*
     功能：处理查询本人 72 小时五子棋棋谱摘要列表请求。
     */
    suspend fun handleGomokuReplayList(player: Player) {
        gomokuReplayManager.handleGomokuReplayList(player)
    }

    /*
     功能：处理拉取单局五子棋完整棋谱动作请求。
     */
    suspend fun handleGomokuReplayPlay(player: Player, gomokuReplayPlayReq: GomokuReplayPlayReq) {
        gomokuReplayManager.handleGomokuReplayPlay(player, gomokuReplayPlayReq)
    }
}
