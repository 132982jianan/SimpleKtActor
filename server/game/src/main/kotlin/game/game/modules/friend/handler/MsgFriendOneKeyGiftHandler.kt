package game.game.modules.friend.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.friend.FriendService
import game.game.modules.player.actor.PlayerActor
import game.proto.FriendOneKeyGiftReq

/*
 功能：接收一键领取与一键送礼请求。
 */
class MsgFriendOneKeyGiftHandler : AbsPlayerRequestHandler<PlayerActor, FriendOneKeyGiftReq>() {
    private val friendService: FriendService
        get() = SingletonFactory.getInst(FriendService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, friendOneKeyGiftReq: FriendOneKeyGiftReq) {
        friendService.handleFriendOneKeyGift(playerActor)
    }
}
