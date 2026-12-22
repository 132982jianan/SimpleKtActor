package game.game.modules.friend.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.friend.FriendService
import game.game.modules.player.model.Player
import game.proto.FriendClaimGiftReq

/*
 功能：接收玩家领取指定好友礼豆的请求。
 */
class MsgFriendClaimGiftHandler : AbsPlayerRequestHandler<Player, FriendClaimGiftReq>() {
    private val friendService: FriendService
        get() = SingletonFactory.getInst(FriendService::class.java)

    override suspend fun handlePlayerRequest(player: Player, friendClaimGiftReq: FriendClaimGiftReq) {
        friendService.handleFriendClaimGift(player, friendClaimGiftReq)
    }
}
