package game.game.modules.friend.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.friend.FriendService
import game.game.modules.player.model.Player
import game.proto.FriendOneKeyGiftReq

/*
 功能：接收一键领取与一键送礼请求。
 */
class MsgFriendOneKeyGiftHandler : AbsPlayerRequestHandler<Player, FriendOneKeyGiftReq>() {
    private val friendService: FriendService
        get() = SingletonFactory.getInst(FriendService::class.java)

    override suspend fun handlePlayerRequest(player: Player, friendOneKeyGiftReq: FriendOneKeyGiftReq) {
        friendService.handleFriendOneKeyGift(player)
    }
}
