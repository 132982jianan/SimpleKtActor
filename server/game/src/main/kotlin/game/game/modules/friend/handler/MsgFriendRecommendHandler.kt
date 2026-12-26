package game.game.modules.friend.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.friend.FriendService
import game.game.modules.player.actor.PlayerActor
import game.proto.FriendRecommendReq

/*
 功能：接收获取推荐好友请求。
 */
class MsgFriendRecommendHandler : AbsPlayerRequestHandler<PlayerActor, FriendRecommendReq>() {
    private val friendService: FriendService
        get() = SingletonFactory.getInst(FriendService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, friendRecommendReq: FriendRecommendReq) {
        friendService.handleFriendRecommend(playerActor)
    }
}
