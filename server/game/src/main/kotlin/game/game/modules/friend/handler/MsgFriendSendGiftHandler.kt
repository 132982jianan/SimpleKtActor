package game.game.modules.friend.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.friend.FriendService
import game.game.modules.player.model.Player
import game.proto.FriendSendGiftReq

/*
 功能：接收玩家向指定好友赠送礼豆的请求。
 */
class MsgFriendSendGiftHandler : AbsPlayerRequestHandler<Player, FriendSendGiftReq>() {
    private val friendService: FriendService
        get() = SingletonFactory.getInst(FriendService::class.java)

    override suspend fun handlePlayerRequest(player: Player, friendSendGiftReq: FriendSendGiftReq) {
        friendService.handleFriendSendGift(player, friendSendGiftReq)
    }
}
