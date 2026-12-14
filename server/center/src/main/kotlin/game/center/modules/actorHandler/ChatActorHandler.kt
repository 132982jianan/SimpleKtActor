package game.center.modules.actorHandler

import game.center.modules.chat.actor.ChatActor
import game.center.modules.chat.ChatService
import game.center.modules.chat.actor.ChatActorId
import game.center.modules.chat.actor.ChatActorState
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.CenterChatHistoryAnswer
import game.rpc.proto.CenterChatHistoryAsk
import game.rpc.proto.CenterChatSendAnswer
import game.rpc.proto.CenterChatSendAsk

/*
 功能：ChatActor 的消息注册入口。
 */
class ChatActorHandler : IActorHandler {
    private val chatService: ChatService
        get() = SingletonFactory.getInst(ChatService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<ChatActorId, ChatActorState> {

            /*******************玩家请求*******************/

            //功能：（Game.PlayerActor -> Center.ChatActor）读取世界或私聊聊天历史。
            protoRequestSpawn<CenterChatHistoryAsk, CenterChatHistoryAnswer> { actor, _ ->
                if (!actor.hasState()) {
                    actor.state = ChatActorState()
                }
                val response = chatService.handleChatHistory(actor.state, playerId, request)
                CenterChatHistoryAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Center.ChatActor）发送世界或私聊聊天消息。
            protoRequestSpawn<CenterChatSendAsk, CenterChatSendAnswer> { actor, _ ->
                if (!actor.hasState()) {
                    actor.state = ChatActorState()
                }
                val response = chatService.handleChatSend(actor.state, playerId, request)
                CenterChatSendAnswer.newBuilder().setResponse(response).build()
            }
        }
    }
}
