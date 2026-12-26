package game.game.modules.ball.manager

import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
import game.proto.BallEjectReq
import game.proto.BallEjectResp
import game.proto.BallLeaveRoomReq
import game.proto.BallLeaveRoomResp
import game.proto.BallMoveDirReq
import game.proto.BallMoveDirResp
import game.proto.BallSplitReq
import game.proto.BallSplitResp
import game.proto.ChatChannel
import game.proto.ChatHistoryResp
import game.proto.ChatSendReq
import game.proto.ChatSendResp
import game.proto.ErrorCode
import game.proto.GameType
import game.rpc.proto.BallRoomChatHistoryAsk
import game.rpc.proto.BallRoomChatSendAsk
import game.rpc.proto.BallRoomEjectAsk
import game.rpc.proto.BallRoomLeaveAsk
import game.rpc.proto.BallRoomMoveDirAsk
import game.rpc.proto.BallRoomSplitAsk

/*
 功能：Game 侧球球对局内高频操作转发管理器（转向/分裂/吐孢子/退房/房间聊天）。
 */
object BallPlayManager : IService {
    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    /*
     功能：处理玩家 20Hz 高频转向输入（经 postBallRoom 异步低延迟投递，不阻塞 PlayerActor）。
     */
    fun handleMoveDir(playerActor: PlayerActor, ballMoveDirReq: BallMoveDirReq) {
        // 1. 校验玩家当前处于对应的球球房间中
        val playerActorState = playerActor.state
        val roomId = playerActorState.roomId
        val roomNodeId = playerActorState.roomNodeId
        if (playerActorState.activeGameType != GameType.GameBall || roomId == null || roomNodeId == null || (ballMoveDirReq.roomId != 0L && ballMoveDirReq.roomId != roomId)) {
            playerService.postToClient(playerActorState, BallMoveDirResp.newBuilder().setCode(ErrorCode.BallRoomNotFound).build())
            return
        }
        // 2. 异步投递转向指令到目标 Room 并立即回复客户端成功
        Cluster.postBallRoom(roomNodeId) { stub ->
            stub.moveDir(
                BallRoomMoveDirAsk.newBuilder()
                    .setRoomId(roomId)
                    .setPlayerId(playerActorState.playerId)
                    .setDirX(ballMoveDirReq.dirX)
                    .setDirY(ballMoveDirReq.dirY)
                    .setSpeedRatio(ballMoveDirReq.speedRatio)
                    .build(),
            )
        }
        playerService.postToClient(playerActorState, BallMoveDirResp.newBuilder().setCode(ErrorCode.ErrOk).build())
    }

    /*
     功能：转发玩家 Space 分身弹射请求至 Room 并回包。
     */
    suspend fun handleSplit(playerActor: PlayerActor, ballSplitReq: BallSplitReq) {
        // 1. 校验玩家所在球球房间与请求房间号是否一致
        val playerActorState = playerActor.state
        val roomId = playerActorState.roomId
        val roomNodeId = playerActorState.roomNodeId
        if (playerActorState.activeGameType != GameType.GameBall || roomId == null || roomNodeId == null || (ballSplitReq.roomId != 0L && ballSplitReq.roomId != roomId)) {
            playerService.postToClient(playerActorState, BallSplitResp.newBuilder().setCode(ErrorCode.BallRoomNotFound).build())
            return
        }
        // 2. 转发分裂请求至 Room 并回传结果给客户端
        val ballRoomSplitAnswer = Cluster.callBallRoom(roomNodeId) { stub ->
            stub.split(
                BallRoomSplitAsk.newBuilder()
                    .setRoomId(roomId)
                    .setPlayerId(playerActorState.playerId)
                    .build(),
            )
        }
        val ballSplitResp = ballRoomSplitAnswer?.response ?: BallSplitResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, ballSplitResp)
    }

    /*
     功能：转发玩家 W 吐孢子请求至 Room 并回包。
     */
    suspend fun handleEject(playerActor: PlayerActor, ballEjectReq: BallEjectReq) {
        // 1. 校验玩家所在球球房间与请求房间号是否一致
        val playerActorState = playerActor.state
        val roomId = playerActorState.roomId
        val roomNodeId = playerActorState.roomNodeId
        if (playerActorState.activeGameType != GameType.GameBall || roomId == null || roomNodeId == null || (ballEjectReq.roomId != 0L && ballEjectReq.roomId != roomId)) {
            playerService.postToClient(playerActorState, BallEjectResp.newBuilder().setCode(ErrorCode.BallRoomNotFound).build())
            return
        }
        // 2. 转发吐孢子请求至 Room 并回传结果给客户端
        val ballRoomEjectAnswer = Cluster.callBallRoom(roomNodeId) { stub ->
            stub.eject(
                BallRoomEjectAsk.newBuilder()
                    .setRoomId(roomId)
                    .setPlayerId(playerActorState.playerId)
                    .build(),
            )
        }
        val ballEjectResp = ballRoomEjectAnswer?.response ?: BallEjectResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, ballEjectResp)
    }

    /*
     功能：转发玩家主动退出当前球球房间请求并释放本地六玩法互斥锁。
     */
    suspend fun handleLeaveRoom(playerActor: PlayerActor, ballLeaveRoomReq: BallLeaveRoomReq) {
        // 1. 若玩家已不在球球房间则直接幂等返回成功
        val playerActorState = playerActor.state
        val roomId = playerActorState.roomId
        val roomNodeId = playerActorState.roomNodeId
        if (playerActorState.activeGameType != GameType.GameBall || roomId == null || roomNodeId == null) {
            playerService.postToClient(playerActorState, BallLeaveRoomResp.newBuilder().setCode(ErrorCode.ErrOk).build())
            return
        }
        // 2. 通知 Room 执行退房，并清理本地房间绑定与玩法互斥状态
        val targetRoomId = if (ballLeaveRoomReq.roomId != 0L) ballLeaveRoomReq.roomId else roomId
        val ballRoomLeaveAnswer = Cluster.callBallRoom(roomNodeId) { stub ->
            stub.leaveRoom(
                BallRoomLeaveAsk.newBuilder()
                    .setRoomId(targetRoomId)
                    .setPlayerId(playerActorState.playerId)
                    .build(),
            )
        }
        playerActorState.activeGameType = GameType.GameUnknown
        playerActorState.roomId = null
        playerActorState.roomNodeId = null
        // 3. 将退房响应下发给客户端
        val ballLeaveRoomResp = ballRoomLeaveAnswer?.response ?: BallLeaveRoomResp.newBuilder().setCode(ErrorCode.ErrOk).build()
        playerService.postToClient(playerActorState, ballLeaveRoomResp)
    }

    /*
     功能：转发查询球球房间聊天历史请求至 Room。
     */
    suspend fun handleRoomChatHistory(playerActor: PlayerActor) {
        // 1. 校验玩家当前处于球球房间中
        val playerActorState = playerActor.state
        val roomId = playerActorState.roomId
        val roomNodeId = playerActorState.roomNodeId
        if (playerActorState.activeGameType != GameType.GameBall || roomId == null || roomNodeId == null) {
            playerService.postToClient(
                playerActorState,
                ChatHistoryResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).setChannel(ChatChannel.ChatRoom).build(),
            )
            return
        }
        // 2. 向对应 Room 拉取房间聊天历史并返回客户端
        val ballRoomChatHistoryAnswer = Cluster.callBallRoom(roomNodeId) { stub ->
            stub.ballRoomChatHistory(
                BallRoomChatHistoryAsk.newBuilder()
                    .setRoomId(roomId)
                    .setPlayerId(playerActorState.playerId)
                    .build(),
            )
        }
        val chatHistoryResp = ballRoomChatHistoryAnswer?.response
            ?: ChatHistoryResp.newBuilder().setCode(ErrorCode.ErrServerBusy).setChannel(ChatChannel.ChatRoom).build()
        playerService.postToClient(playerActorState, chatHistoryResp)
    }

    /*
     功能：转发发送球球房间聊天消息请求至 Room。
     */
    suspend fun handleRoomChatSend(playerActor: PlayerActor, chatSendReq: ChatSendReq) {
        // 1. 校验玩家当前处于球球房间中
        val playerActorState = playerActor.state
        val roomId = playerActorState.roomId
        val roomNodeId = playerActorState.roomNodeId
        if (playerActorState.activeGameType != GameType.GameBall || roomId == null || roomNodeId == null) {
            playerService.postToClient(playerActorState, ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build())
            return
        }
        // 2. 转发聊天内容至对应 Room 并回传发送结果
        val ballRoomChatSendAnswer = Cluster.callBallRoom(roomNodeId) { stub ->
            stub.ballRoomChatSend(
                BallRoomChatSendAsk.newBuilder()
                    .setRoomId(roomId)
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(chatSendReq)
                    .build(),
            )
        }
        val chatSendResp = ballRoomChatSendAnswer?.response ?: ChatSendResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, chatSendResp)
    }
}
