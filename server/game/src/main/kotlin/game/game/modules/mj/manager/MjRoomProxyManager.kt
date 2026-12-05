package game.game.modules.mj.manager

import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.proto.ChatChannel
import game.proto.ChatHistoryResp
import game.proto.ChatSendReq
import game.proto.ChatSendResp
import game.proto.ErrorCode
import game.proto.GameType
import game.proto.MjChiReq
import game.proto.MjChiResp
import game.proto.MjDiscardReq
import game.proto.MjDiscardResp
import game.proto.MjGangReq
import game.proto.MjGangResp
import game.proto.MjHuResp
import game.proto.MjPassResp
import game.proto.MjPengResp
import game.proto.MjTrusteeReq
import game.proto.MjTrusteeResp
import game.rpc.proto.MjRoomChatHistoryAsk
import game.rpc.proto.MjRoomChatSendAsk
import game.rpc.proto.MjRoomChiAsk
import game.rpc.proto.MjRoomDiscardAsk
import game.rpc.proto.MjRoomGangAsk
import game.rpc.proto.MjRoomHuAsk
import game.rpc.proto.MjRoomPassAsk
import game.rpc.proto.MjRoomPengAsk
import game.rpc.proto.MjRoomRpcServiceGrpcKt.MjRoomRpcServiceCoroutineStub
import game.rpc.proto.MjRoomTrusteeAsk

/*
 功能：Game 经典麻将牌桌操作代理管理器，经 Cluster.callMjRoom 转发打牌/吃/碰/杠/胡/过/托管/聊天至 Room 节点。
 */
object MjRoomProxyManager : IService {
    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private suspend fun <R> callCurrentMjRoom(
        player: Player,
        call: suspend MjRoomRpcServiceCoroutineStub.(Long) -> R,
    ): R? {
        if (player.activeGameType != GameType.GameMahjong) {
            return null
        }
        val roomId = player.roomId ?: return null
        val nodeId = player.roomNodeId ?: return null
        return Cluster.callMjRoom(nodeId) { stub -> stub.call(roomId) }
    }

    /*
     功能：将玩家出牌请求转发至所在 Room 节点的 MjRoomRpcService，并将结果返回客户端。
     */
    suspend fun handleMjDiscard(player: Player, request: MjDiscardReq) {
        val response = callCurrentMjRoom(player) { roomId ->
            mjDiscard(
                MjRoomDiscardAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .setRequest(request)
                    .build(),
            )
        }?.response ?: MjDiscardResp.newBuilder().setCode(ErrorCode.MjRoomNotFound).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：将玩家吃牌请求转发至所在 Room 节点的 MjRoomRpcService，并将结果返回客户端。
     */
    suspend fun handleMjChi(player: Player, request: MjChiReq) {
        val response = callCurrentMjRoom(player) { roomId ->
            mjChi(
                MjRoomChiAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .setRequest(request)
                    .build(),
            )
        }?.response ?: MjChiResp.newBuilder().setCode(ErrorCode.MjRoomNotFound).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：将玩家碰牌请求转发至所在 Room 节点的 MjRoomRpcService，并将结果返回客户端。
     */
    suspend fun handleMjPeng(player: Player) {
        val response = callCurrentMjRoom(player) { roomId ->
            mjPeng(
                MjRoomPengAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .build(),
            )
        }?.response ?: MjPengResp.newBuilder().setCode(ErrorCode.MjRoomNotFound).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：将玩家杠牌请求转发至所在 Room 节点的 MjRoomRpcService，并将结果返回客户端。
     */
    suspend fun handleMjGang(player: Player, request: MjGangReq) {
        val response = callCurrentMjRoom(player) { roomId ->
            mjGang(
                MjRoomGangAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .setRequest(request)
                    .build(),
            )
        }?.response ?: MjGangResp.newBuilder().setCode(ErrorCode.MjRoomNotFound).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：将玩家胡牌请求转发至所在 Room 节点的 MjRoomRpcService，并将结果返回客户端。
     */
    suspend fun handleMjHu(player: Player) {
        val response = callCurrentMjRoom(player) { roomId ->
            mjHu(
                MjRoomHuAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .build(),
            )
        }?.response ?: MjHuResp.newBuilder().setCode(ErrorCode.MjRoomNotFound).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：将玩家过牌请求转发至所在 Room 节点的 MjRoomRpcService，并将结果返回客户端。
     */
    suspend fun handleMjPass(player: Player) {
        val response = callCurrentMjRoom(player) { roomId ->
            mjPass(
                MjRoomPassAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .build(),
            )
        }?.response ?: MjPassResp.newBuilder().setCode(ErrorCode.MjRoomNotFound).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：将玩家托管切换请求转发至所在 Room 节点的 MjRoomRpcService，并将结果返回客户端。
     */
    suspend fun handleMjTrustee(player: Player, request: MjTrusteeReq) {
        val response = callCurrentMjRoom(player) { roomId ->
            mjTrustee(
                MjRoomTrusteeAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .setRequest(request)
                    .build(),
            )
        }?.response ?: MjTrusteeResp.newBuilder().setCode(ErrorCode.MjRoomNotFound).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：将读取麻将房间聊天历史请求转发至所在 Room 节点，并将结果返回客户端。
     */
    suspend fun handleMjRoomChatHistory(player: Player) {
        val response = callCurrentMjRoom(player) { roomId ->
            mjRoomChatHistory(
                MjRoomChatHistoryAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .build(),
            )
        }?.response ?: ChatHistoryResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).setChannel(ChatChannel.ChatRoom).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：将发送麻将房间聊天消息请求转发至所在 Room 节点，并将结果返回客户端。
     */
    suspend fun handleMjRoomChatSend(player: Player, request: ChatSendReq) {
        val response = callCurrentMjRoom(player) { roomId ->
            mjRoomChatSend(
                MjRoomChatSendAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRoomId(roomId)
                    .setRequest(request)
                    .build(),
            )
        }?.response ?: ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build()
        playerService.postToClient(player, response)
    }
}
