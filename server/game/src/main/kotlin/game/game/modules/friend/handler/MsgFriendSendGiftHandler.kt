package game.game.modules.friend.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.friend.FriendService
import game.game.modules.player.actor.PlayerActor
import game.proto.FriendSendGiftReq

/*
 功能：接收玩家向指定好友赠送礼豆的请求。
 */
class MsgFriendSendGiftHandler : AbsPlayerRequestHandler<PlayerActor, FriendSendGiftReq>() {
    private val friendService: FriendService
        get() = SingletonFactory.getInst(FriendService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, friendSendGiftReq: FriendSendGiftReq) {
        friendService.handleFriendSendGift(playerActor, friendSendGiftReq)
    }
}
