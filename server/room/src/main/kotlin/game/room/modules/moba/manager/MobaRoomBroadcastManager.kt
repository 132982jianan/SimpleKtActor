package game.room.modules.moba.manager

import com.google.protobuf.Message
import game.common.modules.chat.config.ChatConfigModule
import game.common.modules.id.IdService
import game.common.nacos.NodeId
import game.common.proto.ClientMsgProtocol
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.proto.ChatChannel
import game.proto.ChatHistoryResp
import game.proto.ChatMessage
import game.proto.ChatMessagePush
import game.proto.ChatSendReq
import game.proto.ChatSendResp
import game.proto.ErrorCode
import game.room.modules.moba.model.MobaRoomActorState
import game.rpc.proto.GameBatchPushAsk
import game.rpc.proto.GamePushPlayerAsk

/*
 功能：英雄峡谷房间广播与双频道聊天管理器（按 Game 节点聚合 BatchPush 降低 20Hz RPC 扇出，支持全员与队内两套频道）。
 */
object MobaRoomBroadcastManager : IService {
    private val idService: IdService
        get() = SingletonFactory.getInst(IdService::class.java)

    /*
     功能：向房内全部在线真人玩家按 Game 节点聚包下发下行消息（20Hz 帧同步核心通道）。
     */
    fun broadcastToAllHumans(state: MobaRoomActorState, message: Message) {
        val gameNodeId2PlayerIdListMap = LinkedHashMap<NodeId, MutableList<Long>>()
        for (seatState in state.seats) {
            val targetNodeId = seatState.gameNodeId
            if (!seatState.isBot && seatState.playerId > 0L && seatState.online && targetNodeId != null) {
                gameNodeId2PlayerIdListMap
                    .computeIfAbsent(targetNodeId) { ArrayList() }
                    .add(seatState.playerId)
            }
        }
        sendBatchPush(gameNodeId2PlayerIdListMap, message)
    }

    /*
     功能：仅向指定阵营（1=蓝方 2=红方）的在线真人玩家按 Game 节点聚包下发下行消息（盲选快照、队内聊天与投降投票）。
     */
    fun broadcastToTeam(state: MobaRoomActorState, team: Int, message: Message) {
        val gameNodeId2PlayerIdListMap = LinkedHashMap<NodeId, MutableList<Long>>()
        for (seatState in state.seats) {
            val targetNodeId = seatState.gameNodeId
            if (!seatState.isBot && seatState.team == team && seatState.playerId > 0L && seatState.online && targetNodeId != null) {
                gameNodeId2PlayerIdListMap
                    .computeIfAbsent(targetNodeId) { ArrayList() }
                    .add(seatState.playerId)
            }
        }
        sendBatchPush(gameNodeId2PlayerIdListMap, message)
    }

    /*
     功能：向单个指定在线玩家推送客户端下行消息。
     */
    fun pushToPlayer(gameNodeId: NodeId?, playerId: Long, message: Message) {
        if (gameNodeId == null || playerId <= 0L) {
            return
        }
        val msgId = ClientMsgProtocol.resolveOutboundMsgId(message)
        val body = message.toByteString()
        Cluster.postGame(gameNodeId) { stub ->
            stub.pushToPlayer(
                GamePushPlayerAsk.newBuilder()
                    .setPlayerId(playerId)
                    .setMsgId(msgId)
                    .setBody(body)
                    .build(),
            )
        }
    }

    /*
     功能：读取英雄峡谷全员（ChatRoom）或本队（ChatTeam）聊天历史记录。
     */
    fun handleChatHistory(
        state: MobaRoomActorState,
        playerId: Long,
        channel: ChatChannel,
    ): ChatHistoryResp {
        val seatState = state.findSeatByPlayerId(playerId)
            ?: return ChatHistoryResp.newBuilder()
                .setCode(ErrorCode.ChatNotInRoom)
                .setChannel(channel)
                .build()
        val historyMessages = if (channel == ChatChannel.ChatTeam) {
            state.teamChatDeque(seatState.team)
        } else {
            state.roomChatList
        }
        return ChatHistoryResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setChannel(channel)
            .setTargetId(state.roomId)
            .addAllMessages(historyMessages)
            .build()
    }

    /*
     功能：校验房内成员与内容长度，发送全员或队内聊天消息并广播至对应受众。
     */
    fun handleChatSend(
        state: MobaRoomActorState,
        playerId: Long,
        request: ChatSendReq,
    ): ChatSendResp {
        val seatState = state.findSeatByPlayerId(playerId)
            ?: return ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build()

        val trimmedContent = request.content.trim()
        if (trimmedContent.isEmpty()) {
            return ChatSendResp.newBuilder().setCode(ErrorCode.ChatEmptyContent).build()
        }
        val maxLen = ChatConfigModule.chatMaxContentLen.coerceAtLeast(1)
        if (trimmedContent.length > maxLen) {
            return ChatSendResp.newBuilder().setCode(ErrorCode.ChatTooLong).build()
        }

        val resolvedChannel = if (request.channel == ChatChannel.ChatTeam) {
            ChatChannel.ChatTeam
        } else {
            ChatChannel.ChatRoom
        }
        val chatMessage = ChatMessage.newBuilder()
            .setMsgUid(idService.newChatId())
            .setChannel(resolvedChannel)
            .setSenderId(seatState.playerId)
            .setSenderName(seatState.nickname())
            .setTargetId(state.roomId)
            .setContent(trimmedContent)
            .setTimestamp(GameClock.nowMillis())
            .build()

        val targetDeque = if (resolvedChannel == ChatChannel.ChatTeam) {
            state.teamChatDeque(seatState.team)
        } else {
            state.roomChatList
        }
        targetDeque.addLast(chatMessage)
        val maxLimit = ChatConfigModule.chatHistoryLimit.coerceAtLeast(1)
        while (targetDeque.size > maxLimit) {
            targetDeque.removeFirst()
        }

        val pushMsg = ChatMessagePush.newBuilder()
            .setMessage(chatMessage)
            .build()
        if (resolvedChannel == ChatChannel.ChatTeam) {
            broadcastToTeam(state, seatState.team, pushMsg)
        } else {
            broadcastToAllHumans(state, pushMsg)
        }
        return ChatSendResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    private fun sendBatchPush(
        gameNodeId2PlayerIdListMap: Map<NodeId, List<Long>>,
        message: Message,
    ) {
        if (gameNodeId2PlayerIdListMap.isEmpty()) {
            return
        }
        val msgId = ClientMsgProtocol.resolveOutboundMsgId(message)
        val body = message.toByteString()
        for ((gameNodeId, playerIdList) in gameNodeId2PlayerIdListMap) {
            val ask = GameBatchPushAsk.newBuilder()
                .addAllPlayerIds(playerIdList)
                .setMsgId(msgId)
                .setBody(body)
                .build()
            Cluster.postGame(gameNodeId) { stub ->
                stub.batchPushClientMsg(ask)
            }
        }
    }
}
