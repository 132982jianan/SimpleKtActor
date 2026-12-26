package game.game.modules.chat.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.chat.ChatService
import game.game.modules.player.actor.PlayerActor
import game.proto.ChatSendReq

/*
 功能：接收发送世界或私聊聊天消息的请求。
 */
class MsgChatSendHandler : AbsPlayerRequestHandler<PlayerActor, ChatSendReq>() {
    private val chatService: ChatService
        get() = SingletonFactory.getInst(ChatService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, chatSendReq: ChatSendReq) {
        chatService.handleChatSend(playerActor, chatSendReq)
    }
}
