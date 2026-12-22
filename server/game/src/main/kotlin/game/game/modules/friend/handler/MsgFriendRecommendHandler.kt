package game.game.modules.friend.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.friend.FriendService
import game.game.modules.player.model.Player
import game.proto.FriendRecommendReq

/*
 功能：接收获取推荐好友请求。
 */
class MsgFriendRecommendHandler : AbsPlayerRequestHandler<Player, FriendRecommendReq>() {
    private val friendService: FriendService
        get() = SingletonFactory.getInst(FriendService::class.java)

    override suspend fun handlePlayerRequest(player: Player, friendRecommendReq: FriendRecommendReq) {
        friendService.handleFriendRecommend(player)
    }
}
