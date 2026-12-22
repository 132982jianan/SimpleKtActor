package game.room.modules.fish.manager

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
import game.room.modules.fish.actor.FishSceneActorState
import game.rpc.proto.GameBatchPushAsk
import game.rpc.proto.GamePushPlayerAsk

/*
 功能：捕鱼房间广播与聊天管理器，按 Game 节点聚合打包 BatchPush 降低 7~14 倍跨进程 RPC 扇出。
 */
object FishSceneBroadcastManager : IService {
    private val idService: IdService
        get() = SingletonFactory.getInst(IdService::class.java)

    /*
     功能：向捕鱼房间内所有在线玩家（在座在线玩家 + 全部观战玩家）按 Game 节点聚合广播下行消息。
     */
    fun broadcastToRoom(state: FishSceneActorState, message: Message) {
        // 1. 按所属 Game 节点收集全部在线在座玩家与观战玩家 ID
        val gameNodeId2PlayerIdListMap = LinkedHashMap<NodeId, MutableList<Long>>()
        for (seatState in state.seatIndex2SeatStateArray) {
            if (seatState != null && seatState.online) {
                gameNodeId2PlayerIdListMap
                    .computeIfAbsent(seatState.gameNodeId) { ArrayList() }
                    .add(seatState.playerId)
            }
        }
        for (spectator in state.playerId2SpectatorMap.values) {
            gameNodeId2PlayerIdListMap
                .computeIfAbsent(spectator.gameNodeId) { ArrayList() }
                .add(spectator.playerId)
        }
        if (gameNodeId2PlayerIdListMap.isEmpty()) {
            return
        }

        // 2. 序列化消息一次并按节点批量发往各 Game 进程
        val msgId = ClientMsgProtocol.resolveOutboundMsgId(message)
        val body = message.toByteString()
        for ((gameNodeId, playerIdList) in gameNodeId2PlayerIdListMap) {
            val gameBatchPushAsk = GameBatchPushAsk.newBuilder()
                .addAllPlayerIds(playerIdList)
                .setMsgId(msgId)
                .setBody(body)
                .build()
            Cluster.postGame(gameNodeId) { stub ->
                stub.batchPushClientMsg(gameBatchPushAsk)
            }
        }
    }

    /*
     功能：向单个指定在线玩家推送客户端下行消息（如进房全量快照）。
     */
    fun pushToPlayer(gameNodeId: NodeId, playerId: Long, message: Message) {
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
     功能：读取捕鱼房间近期聊天历史记录。
     */
    fun handleChatHistory(state: FishSceneActorState): ChatHistoryResp {
        return ChatHistoryResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setChannel(ChatChannel.ChatRoom)
            .setTargetId(state.roomId)
            .addAllMessages(state.recentChatList)
            .build()
    }

    /*
     功能：校验房内成员身份与内容长度，将房间聊天消息缓存并广播全房（在座 + 观战）。
     */
    fun handleChatSend(state: FishSceneActorState, playerId: Long, chatSendReq: ChatSendReq): ChatSendResp {
        // 1. 校验发言玩家是否在座或观战以及聊天文本非空与长度限制
        val seatState = state.findSeatByPlayerId(playerId)
        val spectatorState = state.playerId2SpectatorMap[playerId]
        val senderBrief = seatState?.brief ?: spectatorState?.brief
        if (senderBrief == null) {
            return ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build()
        }

        val trimmedContent = chatSendReq.content.trim()
        if (trimmedContent.isEmpty()) {
            return ChatSendResp.newBuilder().setCode(ErrorCode.ChatEmptyContent).build()
        }
        val maxLength = ChatConfigModule.chatMaxContentLen.coerceAtLeast(1)
        if (trimmedContent.length > maxLength) {
            return ChatSendResp.newBuilder().setCode(ErrorCode.ChatTooLong).build()
        }

        // 2. 构建聊天消息并写入房间近期聊天定长队列
        val chatMessage = ChatMessage.newBuilder()
            .setMsgUid(idService.newChatId())
            .setChannel(ChatChannel.ChatRoom)
            .setSenderId(senderBrief.playerId)
            .setSenderName(senderBrief.nickname)
            .setTargetId(state.roomId)
            .setContent(trimmedContent)
            .setTimestamp(GameClock.nowMillis())
            .build()

        state.recentChatList.addLast(chatMessage)
        val maxLimit = ChatConfigModule.chatHistoryLimit.coerceAtLeast(1)
        while (state.recentChatList.size > maxLimit) {
            state.recentChatList.removeFirst()
        }

        // 3. 广播至全房在座与观战玩家并返回成功
        broadcastToRoom(
            state,
            ChatMessagePush.newBuilder()
                .setMessage(chatMessage)
                .build(),
        )
        return ChatSendResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .build()
    }
}
