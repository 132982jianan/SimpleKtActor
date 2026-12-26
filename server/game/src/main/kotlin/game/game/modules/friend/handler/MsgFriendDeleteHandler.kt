package game.game.modules.friend.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.friend.FriendService
import game.game.modules.player.actor.PlayerActor
import game.proto.FriendDeleteReq

/*
 功能：接收删除好友请求。
 */
class MsgFriendDeleteHandler : AbsPlayerRequestHandler<PlayerActor, FriendDeleteReq>() {
    private val friendService: FriendService
        get() = SingletonFactory.getInst(FriendService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, friendDeleteReq: FriendDeleteReq) {
        friendService.handleFriendDelete(playerActor, friendDeleteReq)
    }
}
