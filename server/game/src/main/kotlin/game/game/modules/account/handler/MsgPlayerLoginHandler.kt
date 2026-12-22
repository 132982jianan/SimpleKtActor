package game.game.modules.account.handler

import game.game.modules.account.actor.AccountActor
import game.common.actor.Actor
import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.account.AccountService
import game.game.modules.account.actor.AccountActorId
import game.game.modules.account.actor.AccountActorState
import game.proto.PlayerLoginReq

/*
 功能：接收选服进入游戏请求。
 */
class MsgPlayerLoginHandler : AbsPlayerRequestHandler<AccountActor, PlayerLoginReq>() {
    private val accountService: AccountService
        get() = SingletonFactory.getInst(AccountService::class.java)

    override suspend fun handlePlayerRequest(accountActor: AccountActor, playerLoginReq: PlayerLoginReq) {
        accountService.handlePlayerLogin(accountActor, playerLoginReq)
    }
}
