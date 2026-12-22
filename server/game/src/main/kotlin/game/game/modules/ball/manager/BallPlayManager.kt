package game.game.modules.ball.manager

import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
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
    fun handleMoveDir(player: Player, request: BallMoveDirReq) {
        // 1. 校验玩家当前处于对应的球球房间中
        val roomId = player.roomId
        val roomNodeId = player.roomNodeId
        if (player.activeGameType != GameType.GameBall || roomId == null || roomNodeId == null || (request.roomId != 0L && request.roomId != roomId)) {
            playerService.postToClient(player, BallMoveDirResp.newBuilder().setCode(ErrorCode.BallRoomNotFound).build())
            return
        }
        // 2. 异步投递转向指令到目标 Room 并立即回复客户端成功
        Cluster.postBallRoom(roomNodeId) { stub ->
            stub.moveDir(
                BallRoomMoveDirAsk.newBuilder()
                    .setRoomId(roomId)
                    .setPlayerId(player.playerId)
                    .setDirX(request.dirX)
                    .setDirY(request.dirY)
                    .setSpeedRatio(request.speedRatio)
                    .build(),
            )
        }
        playerService.postToClient(player, BallMoveDirResp.newBuilder().setCode(ErrorCode.ErrOk).build())
    }

    /*
     功能：转发玩家 Space 分身弹射请求至 Room 并回包。
     */
    suspend fun handleSplit(player: Player, request: BallSplitReq) {
        // 1. 校验玩家所在球球房间与请求房间号是否一致
        val roomId = player.roomId
        val roomNodeId = player.roomNodeId
        if (player.activeGameType != GameType.GameBall || roomId == null || roomNodeId == null || (request.roomId != 0L && request.roomId != roomId)) {
            playerService.postToClient(player, BallSplitResp.newBuilder().setCode(ErrorCode.BallRoomNotFound).build())
            return
        }
        // 2. 转发分裂请求至 Room 并回传结果给客户端
        val answer = Cluster.callBallRoom(roomNodeId) { stub ->
            stub.split(
                BallRoomSplitAsk.newBuilder()
                    .setRoomId(roomId)
                    .setPlayerId(player.playerId)
                    .build(),
            )
        }
        val response = answer?.response ?: BallSplitResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：转发玩家 W 吐孢子请求至 Room 并回包。
     */
    suspend fun handleEject(player: Player, request: BallEjectReq) {
        // 1. 校验玩家所在球球房间与请求房间号是否一致
        val roomId = player.roomId
        val roomNodeId = player.roomNodeId
        if (player.activeGameType != GameType.GameBall || roomId == null || roomNodeId == null || (request.roomId != 0L && request.roomId != roomId)) {
            playerService.postToClient(player, BallEjectResp.newBuilder().setCode(ErrorCode.BallRoomNotFound).build())
            return
        }
        // 2. 转发吐孢子请求至 Room 并回传结果给客户端
        val answer = Cluster.callBallRoom(roomNodeId) { stub ->
            stub.eject(
                BallRoomEjectAsk.newBuilder()
                    .setRoomId(roomId)
                    .setPlayerId(player.playerId)
                    .build(),
            )
        }
        val response = answer?.response ?: BallEjectResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：转发玩家主动退出当前球球房间请求并释放本地六玩法互斥锁。
     */
    suspend fun handleLeaveRoom(player: Player, request: BallLeaveRoomReq) {
        // 1. 若玩家已不在球球房间则直接幂等返回成功
        val roomId = player.roomId
        val roomNodeId = player.roomNodeId
        if (player.activeGameType != GameType.GameBall || roomId == null || roomNodeId == null) {
            playerService.postToClient(player, BallLeaveRoomResp.newBuilder().setCode(ErrorCode.ErrOk).build())
            return
        }
        // 2. 通知 Room 执行退房，并清理本地房间绑定与玩法互斥状态
        val targetRoomId = if (request.roomId != 0L) request.roomId else roomId
        val answer = Cluster.callBallRoom(roomNodeId) { stub ->
            stub.leaveRoom(
                BallRoomLeaveAsk.newBuilder()
                    .setRoomId(targetRoomId)
                    .setPlayerId(player.playerId)
                    .build(),
            )
        }
        player.activeGameType = GameType.GameUnknown
        player.roomId = null
        player.roomNodeId = null
        // 3. 将退房响应下发给客户端
        val response = answer?.response ?: BallLeaveRoomResp.newBuilder().setCode(ErrorCode.ErrOk).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：转发查询球球房间聊天历史请求至 Room。
     */
    suspend fun handleRoomChatHistory(player: Player) {
        // 1. 校验玩家当前处于球球房间中
        val roomId = player.roomId
        val roomNodeId = player.roomNodeId
        if (player.activeGameType != GameType.GameBall || roomId == null || roomNodeId == null) {
            playerService.postToClient(
                player,
                ChatHistoryResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).setChannel(ChatChannel.ChatRoom).build(),
            )
            return
        }
        // 2. 向对应 Room 拉取房间聊天历史并返回客户端
        val answer = Cluster.callBallRoom(roomNodeId) { stub ->
            stub.ballRoomChatHistory(
                BallRoomChatHistoryAsk.newBuilder()
                    .setRoomId(roomId)
                    .setPlayerId(player.playerId)
                    .build(),
            )
        }
        val response = answer?.response
            ?: ChatHistoryResp.newBuilder().setCode(ErrorCode.ErrServerBusy).setChannel(ChatChannel.ChatRoom).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：转发发送球球房间聊天消息请求至 Room。
     */
    suspend fun handleRoomChatSend(player: Player, request: ChatSendReq) {
        // 1. 校验玩家当前处于球球房间中
        val roomId = player.roomId
        val roomNodeId = player.roomNodeId
        if (player.activeGameType != GameType.GameBall || roomId == null || roomNodeId == null) {
            playerService.postToClient(player, ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build())
            return
        }
        // 2. 转发聊天内容至对应 Room 并回传发送结果
        val answer = Cluster.callBallRoom(roomNodeId) { stub ->
            stub.ballRoomChatSend(
                BallRoomChatSendAsk.newBuilder()
                    .setRoomId(roomId)
                    .setPlayerId(player.playerId)
                    .setRequest(request)
                    .build(),
            )
        }
        val response = answer?.response ?: ChatSendResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, response)
    }
}
