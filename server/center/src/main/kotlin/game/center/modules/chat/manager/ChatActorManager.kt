package game.center.modules.chat.manager

import game.center.modules.chat.actor.ChatActor
import game.center.modules.chat.actor.ChatActorState
import game.center.modules.friend.FriendService
import game.center.modules.player.CenterPlayerService
import game.common.actor.ActorManagerService
import game.common.modules.chat.config.ChatConfigModule
import game.common.modules.id.IdService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.proto.ChatChannel
import game.proto.ChatHistoryReq
import game.proto.ChatHistoryResp
import game.proto.ChatMessage
import game.proto.ChatMessagePush
import game.proto.ChatSendReq
import game.proto.ChatSendResp
import game.proto.ErrorCode

/*
 功能：ChatActor 生命周期与 100% Protobuf 世界/好友私聊管理器。
 */
object ChatActorManager : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val idService: IdService
        get() = SingletonFactory.getInst(IdService::class.java)

    // 跨模块玩家在线推送服务入口
    private val centerPlayerService: CenterPlayerService
        get() = SingletonFactory.getInst(CenterPlayerService::class.java)

    // 跨模块好友关系查询服务入口
    private val friendService: FriendService
        get() = SingletonFactory.getInst(FriendService::class.java)

    private fun ensureState(chatActor: ChatActor): ChatActorState {
        if (!chatActor.hasState()) {
            chatActor.state = ChatActorState()
        }
        return chatActor.state
    }

    /*
     功能：校验频道和发送内容，保存聊天记录并推送给接收玩家。
     */
    suspend fun handleChatSend(
        chatActor: ChatActor,
        senderId: Long,
        chatSendReq: ChatSendReq,
    ): ChatSendResp {
        // 1. 校验聊天内容非空且不超过配置长度上限
        val chatActorState = ensureState(chatActor)
        val content = chatSendReq.content.trim()
        if (content.isEmpty()) {
            return ChatSendResp.newBuilder().setCode(ErrorCode.ChatEmptyContent).build()
        }
        if (content.length > ChatConfigModule.chatMaxContentLen) {
            return ChatSendResp.newBuilder().setCode(ErrorCode.ChatTooLong).build()
        }

        // 2. 获取发送者昵称、所属区服与当前逻辑时间戳
        val senderBrief = centerPlayerService.getOrLoadBrief(senderId)
        val senderName = senderBrief?.nickname ?: senderId.toString()
        val senderSectorId = if (senderBrief != null && senderBrief.sectorId > 0) senderBrief.sectorId else 1
        val nowMillis = GameClock.nowMillis()

        // 3. 按频道分别写入对应环形历史缓存并向目标在线范围推送消息
        when (chatSendReq.channel) {
            ChatChannel.ChatWorld -> {
                val chatMessage = ChatMessage.newBuilder()
                    .setMsgUid(idService.newChatId())
                    .setChannel(ChatChannel.ChatWorld)
                    .setSenderId(senderId)
                    .setSenderName(senderName)
                    .setTargetId(0L)
                    .setContent(content)
                    .setTimestamp(nowMillis)
                    .setSectorId(senderSectorId)
                    .build()

                val sectorDeque = chatActorState.sectorId2WorldHistoryMap.computeIfAbsent(senderSectorId) { ArrayDeque() }
                appendRing(sectorDeque, chatMessage)
                centerPlayerService.postSectorBroadcastOnline(
                    senderSectorId,
                    ChatMessagePush.newBuilder().setMessage(chatMessage).build(),
                )
                return ChatSendResp.newBuilder().setCode(ErrorCode.ErrOk).build()
            }

            ChatChannel.ChatCrossBlock -> {
                val chatMessage = ChatMessage.newBuilder()
                    .setMsgUid(idService.newChatId())
                    .setChannel(ChatChannel.ChatCrossBlock)
                    .setSenderId(senderId)
                    .setSenderName(senderName)
                    .setTargetId(0L)
                    .setContent(content)
                    .setTimestamp(nowMillis)
                    .setSectorId(senderSectorId)
                    .build()

                appendRing(chatActorState.crossBlockHistory, chatMessage)
                centerPlayerService.postAllGameBroadcastOnline(
                    ChatMessagePush.newBuilder().setMessage(chatMessage).build(),
                )
                return ChatSendResp.newBuilder().setCode(ErrorCode.ErrOk).build()
            }

            ChatChannel.ChatPrivate -> {
                val targetId = chatSendReq.targetId
                if (targetId == 0L || targetId == senderId) {
                    return ChatSendResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
                }
                val relation = friendService.callFriendActorRelationSnapshot(senderId)
                if (targetId !in relation.friendIdsList) {
                    return ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotFriend).build()
                }

                val chatMessage = ChatMessage.newBuilder()
                    .setMsgUid(idService.newChatId())
                    .setChannel(ChatChannel.ChatPrivate)
                    .setSenderId(senderId)
                    .setSenderName(senderName)
                    .setTargetId(targetId)
                    .setContent(content)
                    .setTimestamp(nowMillis)
                    .build()

                val sessionPairKey = privateSessionKey(senderId, targetId)
                val privateHistoryDeque = chatActorState.playerPair2PrivateHistoryMap.computeIfAbsent(sessionPairKey) { ArrayDeque() }
                appendRing(privateHistoryDeque, chatMessage)
                chatActorState.playerId2PrivatePeerIdSetMap.getOrPut(senderId) { mutableSetOf() }.add(targetId)
                chatActorState.playerId2PrivatePeerIdSetMap.getOrPut(targetId) { mutableSetOf() }.add(senderId)

                val chatMessagePush = ChatMessagePush.newBuilder().setMessage(chatMessage).build()
                centerPlayerService.postGamePushToPlayer(senderId, chatMessagePush)
                centerPlayerService.postGamePushToPlayer(targetId, chatMessagePush)

                return ChatSendResp.newBuilder().setCode(ErrorCode.ErrOk).build()
            }

            else -> {
                return ChatSendResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
            }
        }
    }

    /*
     功能：按频道读取本服世界聊天、跨服战区聊天或指定私聊会话的最近消息。
     */
    suspend fun handleChatHistory(
        chatActor: ChatActor,
        playerId: Long,
        chatHistoryReq: ChatHistoryReq,
    ): ChatHistoryResp {
        // 1. 获取聊天 Actor 状态并按请求频道分流查询历史记录
        val chatActorState = ensureState(chatActor)
        return when (chatHistoryReq.channel) {
            ChatChannel.ChatWorld -> {
                // 2. 世界频道：定位玩家所在区服并返回该服历史队列
                val playerBrief = try {
                    centerPlayerService.getOrLoadBrief(playerId)
                } catch (_: Exception) {
                    null
                }
                val sectorId = if (playerBrief != null && playerBrief.sectorId > 0) playerBrief.sectorId else 1
                val history = chatActorState.sectorId2WorldHistoryMap[sectorId] ?: emptyList()
                ChatHistoryResp.newBuilder()
                    .setCode(ErrorCode.ErrOk)
                    .setChannel(ChatChannel.ChatWorld)
                    .addAllMessages(history)
                    .build()
            }

            ChatChannel.ChatCrossBlock -> {
                // 2. 跨服战区频道：直接返回全服跨战区历史队列
                ChatHistoryResp.newBuilder()
                    .setCode(ErrorCode.ErrOk)
                    .setChannel(ChatChannel.ChatCrossBlock)
                    .addAllMessages(chatActorState.crossBlockHistory)
                    .build()
            }

            ChatChannel.ChatPrivate -> {
                // 2. 私聊频道：targetId 为 0 时返回各会话最新一条，否则返回指定双方完整历史
                val targetId = chatHistoryReq.targetId
                if (targetId == 0L) {
                    val latestPrivateMessages = chatActorState.playerId2PrivatePeerIdSetMap[playerId].orEmpty().mapNotNull { peerId ->
                        chatActorState.playerPair2PrivateHistoryMap[privateSessionKey(playerId, peerId)]?.lastOrNull()
                    }
                    return ChatHistoryResp.newBuilder()
                        .setChannel(ChatChannel.ChatPrivate)
                        .setCode(ErrorCode.ErrOk)
                        .addAllMessages(latestPrivateMessages.sortedByDescending { it.timestamp })
                        .build()
                }
                val sessionPairKey = privateSessionKey(playerId, targetId)
                val privateMessages = chatActorState.playerPair2PrivateHistoryMap[sessionPairKey] ?: emptyList()
                ChatHistoryResp.newBuilder()
                    .setCode(ErrorCode.ErrOk)
                    .setChannel(ChatChannel.ChatPrivate)
                    .setTargetId(targetId)
                    .addAllMessages(privateMessages)
                    .build()
            }

            else -> {
                ChatHistoryResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
            }
        }
    }

    /*
     功能：追加聊天消息，并按配置的历史条数移除最早记录。
     */
    private fun appendRing(deque: ArrayDeque<ChatMessage>, chatMessage: ChatMessage) {
        deque.addLast(chatMessage)
        while (deque.size > ChatConfigModule.chatHistoryLimit) {
            deque.removeFirst()
        }
    }

    /*
     功能：按两个玩家 ID 的固定次序生成双方共用的私聊会话键。
     */
    private fun privateSessionKey(playerIdA: Long, playerIdB: Long): Pair<Long, Long> {
        return if (playerIdA <= playerIdB) {
            playerIdA to playerIdB
        } else {
            playerIdB to playerIdA
        }
    }


}
