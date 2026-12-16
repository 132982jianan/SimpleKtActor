package game.center.modules.chat

import game.center.modules.chat.actor.ChatActor
import game.center.modules.chat.manager.ChatActorManager
import game.center.modules.chat.actor.ChatActorId
import game.center.modules.chat.actor.ChatActorState
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.ChatHistoryReq
import game.proto.ChatHistoryResp
import game.proto.ChatSendReq
import game.proto.ChatSendResp
import game.proto.ErrorCode
import game.rpc.proto.CenterChatHistoryAnswer
import game.rpc.proto.CenterChatHistoryAsk
import game.rpc.proto.CenterChatSendAnswer
import game.rpc.proto.CenterChatSendAsk

/*
 功能：Center 世界与好友私聊领域的唯一对外服务入口（全 Protobuf 通信）。
 */
object ChatService : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    // 聊天 Actor 管理器
    private val chatActorManager: ChatActorManager
        get() = SingletonFactory.getInst(ChatActorManager::class.java)

    /*
     功能：按频道读取本服世界聊天、跨服战区聊天或指定私聊会话的最近消息。
     */
    suspend fun handleChatHistory(
        actor: ChatActor,
        ask: CenterChatHistoryAsk,
    ): CenterChatHistoryAnswer {
        val response = chatActorManager.handleChatHistory(actor, ask.playerId, ask.request)
        return CenterChatHistoryAnswer.newBuilder().setResponse(response).build()
    }

    /*
     功能：校验频道和发送内容，保存聊天记录并推送给接收玩家。
     */
    suspend fun handleChatSend(
        actor: ChatActor,
        ask: CenterChatSendAsk,
    ): CenterChatSendAnswer {
        val response = chatActorManager.handleChatSend(actor, ask.playerId, ask.request)
        return CenterChatSendAnswer.newBuilder().setResponse(response).build()
    }

    /*
     功能：将读取世界或私聊聊天历史交给 ChatActor 串行处理。
     */
    suspend fun callChatActorHistory(request: CenterChatHistoryAsk): CenterChatHistoryAnswer {
        return actorManagerService.callProto(ChatActorId, request)
            ?: CenterChatHistoryAnswer.newBuilder()
                .setResponse(ChatHistoryResp.newBuilder().setCode(ErrorCode.ErrServerBusy))
                .build()
    }

    /*
     功能：将发送世界或私聊聊天消息交给 ChatActor 串行处理。
     */
    suspend fun callChatActorSend(request: CenterChatSendAsk): CenterChatSendAnswer {
        return actorManagerService.callProto(ChatActorId, request)
            ?: CenterChatSendAnswer.newBuilder()
                .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ErrServerBusy))
                .build()
    }
}
