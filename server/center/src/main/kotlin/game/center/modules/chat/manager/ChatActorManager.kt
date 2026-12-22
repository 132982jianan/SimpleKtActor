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

    private fun ensureState(actor: ChatActor): ChatActorState {
        if (!actor.hasState()) {
            actor.state = ChatActorState()
        }
        return actor.state
    }

    /*
     功能：校验频道和发送内容，保存聊天记录并推送给接收玩家。
     */
    suspend fun handleChatSend(
        actor: ChatActor,
        senderId: Long,
        request: ChatSendReq,
    ): ChatSendResp {
        // 1. 校验聊天内容非空且不超过配置长度上限
        val state = ensureState(actor)
        val content = request.content.trim()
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
        val now = GameClock.nowMillis()

        // 3. 按频道分别写入对应环形历史缓存并向目标在线范围推送消息
        when (request.channel) {
            ChatChannel.ChatWorld -> {
                val chatMsg = ChatMessage.newBuilder()
                    .setMsgUid(idService.newChatId())
                    .setChannel(ChatChannel.ChatWorld)
                    .setSenderId(senderId)
                    .setSenderName(senderName)
                    .setTargetId(0L)
                    .setContent(content)
                    .setTimestamp(now)
                    .setSectorId(senderSectorId)
                    .build()

                val sectorDeque = state.sectorId2WorldHistoryMap.computeIfAbsent(senderSectorId) { ArrayDeque() }
                appendRing(sectorDeque, chatMsg)
                centerPlayerService.postSectorBroadcastOnline(
                    senderSectorId,
                    ChatMessagePush.newBuilder().setMessage(chatMsg).build(),
                )
                return ChatSendResp.newBuilder().setCode(ErrorCode.ErrOk).build()
            }

            ChatChannel.ChatCrossBlock -> {
                val chatMsg = ChatMessage.newBuilder()
                    .setMsgUid(idService.newChatId())
                    .setChannel(ChatChannel.ChatCrossBlock)
                    .setSenderId(senderId)
                    .setSenderName(senderName)
                    .setTargetId(0L)
                    .setContent(content)
                    .setTimestamp(now)
                    .setSectorId(senderSectorId)
                    .build()

                appendRing(state.crossBlockHistory, chatMsg)
                centerPlayerService.postAllGameBroadcastOnline(
                    ChatMessagePush.newBuilder().setMessage(chatMsg).build(),
                )
                return ChatSendResp.newBuilder().setCode(ErrorCode.ErrOk).build()
            }

            ChatChannel.ChatPrivate -> {
                val targetId = request.targetId
                if (targetId == 0L || targetId == senderId) {
                    return ChatSendResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
                }
                val relation = friendService.callFriendActorRelationSnapshot(senderId)
                if (targetId !in relation.friendIdsList) {
                    return ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotFriend).build()
                }

                val chatMsg = ChatMessage.newBuilder()
                    .setMsgUid(idService.newChatId())
                    .setChannel(ChatChannel.ChatPrivate)
                    .setSenderId(senderId)
                    .setSenderName(senderName)
                    .setTargetId(targetId)
                    .setContent(content)
                    .setTimestamp(now)
                    .build()

                val sessionPairKey = privateSessionKey(senderId, targetId)
                val privateHistoryDeque = state.playerPair2PrivateHistoryMap.computeIfAbsent(sessionPairKey) { ArrayDeque() }
                appendRing(privateHistoryDeque, chatMsg)
                state.playerId2PrivatePeerIdSetMap.getOrPut(senderId) { mutableSetOf() }.add(targetId)
                state.playerId2PrivatePeerIdSetMap.getOrPut(targetId) { mutableSetOf() }.add(senderId)

                val push = ChatMessagePush.newBuilder().setMessage(chatMsg).build()
                centerPlayerService.postGamePushToPlayer(senderId, push)
                centerPlayerService.postGamePushToPlayer(targetId, push)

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
        actor: ChatActor,
        playerId: Long,
        request: ChatHistoryReq,
    ): ChatHistoryResp {
        // 1. 获取聊天 Actor 状态并按请求频道分流查询历史记录
        val state = ensureState(actor)
        return when (request.channel) {
            ChatChannel.ChatWorld -> {
                // 2. 世界频道：定位玩家所在区服并返回该服历史队列
                val brief = try {
                    centerPlayerService.getOrLoadBrief(playerId)
                } catch (_: Exception) {
                    null
                }
                val sectorId = if (brief != null && brief.sectorId > 0) brief.sectorId else 1
                val history = state.sectorId2WorldHistoryMap[sectorId] ?: emptyList()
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
                    .addAllMessages(state.crossBlockHistory)
                    .build()
            }

            ChatChannel.ChatPrivate -> {
                // 2. 私聊频道：targetId 为 0 时返回各会话最新一条，否则返回指定双方完整历史
                val targetId = request.targetId
                if (targetId == 0L) {
                    val latestPrivateMessages = state.playerId2PrivatePeerIdSetMap[playerId].orEmpty().mapNotNull { peerId ->
                        state.playerPair2PrivateHistoryMap[privateSessionKey(playerId, peerId)]?.lastOrNull()
                    }
                    return ChatHistoryResp.newBuilder()
                        .setChannel(ChatChannel.ChatPrivate)
                        .setCode(ErrorCode.ErrOk)
                        .addAllMessages(latestPrivateMessages.sortedByDescending { it.timestamp })
                        .build()
                }
                val sessionPairKey = privateSessionKey(playerId, targetId)
                val privateMessages = state.playerPair2PrivateHistoryMap[sessionPairKey] ?: emptyList()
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
    private fun appendRing(deque: ArrayDeque<ChatMessage>, msg: ChatMessage) {
        deque.addLast(msg)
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
