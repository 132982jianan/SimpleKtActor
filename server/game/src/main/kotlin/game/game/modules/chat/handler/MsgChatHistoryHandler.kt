package game.game.modules.chat.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.chat.ChatService
import game.game.modules.player.model.Player
import game.proto.ChatHistoryReq

/*
 功能：接收读取世界或私聊聊天历史的请求。
 */
class MsgChatHistoryHandler : AbsPlayerRequestHandler<Player, ChatHistoryReq>() {
    private val chatService: ChatService
        get() = SingletonFactory.getInst(ChatService::class.java)

    override suspend fun handlePlayerRequest(player: Player, chatHistoryReq: ChatHistoryReq) {
        chatService.handleChatHistory(player, chatHistoryReq)
    }
}
