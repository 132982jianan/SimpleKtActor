package game.game.modules.account.handler

import game.common.actor.Actor
import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.account.AccountService
import game.game.modules.account.model.AccountActorId
import game.game.modules.account.model.AccountActorState
import game.proto.PlayerLoginReq

/*
 功能：接收选服进入游戏请求。
 */
class MsgPlayerLoginHandler : AbsPlayerRequestHandler<Actor<AccountActorId, AccountActorState>, PlayerLoginReq>() {
    private val accountService: AccountService
        get() = SingletonFactory.getInst(AccountService::class.java)

    override suspend fun handlePlayerRequest(actor: Actor<AccountActorId, AccountActorState>, request: PlayerLoginReq) {
        accountService.handlePlayerLogin(actor, request)
    }
}
