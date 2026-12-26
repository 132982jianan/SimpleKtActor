package game.game.modules.friend.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.friend.FriendService
import game.game.modules.player.actor.PlayerActor
import game.proto.FriendClaimGiftReq

/*
 功能：接收玩家领取指定好友礼豆的请求。
 */
class MsgFriendClaimGiftHandler : AbsPlayerRequestHandler<PlayerActor, FriendClaimGiftReq>() {
    private val friendService: FriendService
        get() = SingletonFactory.getInst(FriendService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, friendClaimGiftReq: FriendClaimGiftReq) {
        friendService.handleFriendClaimGift(playerActor, friendClaimGiftReq)
    }
}
