package game.game.modules.friend.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.friend.FriendService
import game.game.modules.player.model.Player
import game.proto.FriendDeleteReq

/*
 功能：接收删除好友请求。
 */
class MsgFriendDeleteHandler : AbsPlayerRequestHandler<Player, FriendDeleteReq>() {
    private val friendService: FriendService
        get() = SingletonFactory.getInst(FriendService::class.java)

    override suspend fun handlePlayerRequest(player: Player, friendDeleteReq: FriendDeleteReq) {
        friendService.handleFriendDelete(player, friendDeleteReq)
    }
}
