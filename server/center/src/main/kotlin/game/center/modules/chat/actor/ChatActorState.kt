package game.center.modules.chat.actor
import game.common.actor.ActorStateBase
import game.proto.ChatMessage

/*
 功能：ChatActor 纯内存聊天记录缓存数据模型（按区服隔离的世界频道 50 条 + 跨服战区频道 50 条 + 好友私聊各会话 50 条）。
 */
data class ChatActorState(
    val sectorId2WorldHistoryMap: MutableMap<Int, ArrayDeque<ChatMessage>> = mutableMapOf(),
    val crossBlockHistory: ArrayDeque<ChatMessage> = ArrayDeque(),
    val playerId2PrivatePeerIdSetMap: MutableMap<Long, MutableSet<Long>> = mutableMapOf(),
    val playerPair2PrivateHistoryMap: MutableMap<Pair<Long, Long>, ArrayDeque<ChatMessage>> = mutableMapOf(),
) : ActorStateBase<ChatActorId>
