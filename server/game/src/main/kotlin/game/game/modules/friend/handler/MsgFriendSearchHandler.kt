package game.game.modules.friend.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.friend.FriendService
import game.game.modules.player.actor.PlayerActor
import game.proto.FriendSearchReq

/*
 功能：接收精准搜索玩家请求。
 */
class MsgFriendSearchHandler : AbsPlayerRequestHandler<PlayerActor, FriendSearchReq>() {
    private val friendService: FriendService
        get() = SingletonFactory.getInst(FriendService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, friendSearchReq: FriendSearchReq) {
        friendService.handleFriendSearch(playerActor, friendSearchReq)
    }
}
