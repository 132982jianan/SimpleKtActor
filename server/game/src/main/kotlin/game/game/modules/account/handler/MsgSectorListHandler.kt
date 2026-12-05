package game.game.modules.account.handler

import game.common.actor.Actor
import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.account.AccountService
import game.game.modules.account.model.AccountActorId
import game.game.modules.account.model.AccountActorState
import game.proto.SectorListReq

/*
 功能：接收获取区服列表请求。
 */
class MsgSectorListHandler : AbsPlayerRequestHandler<Actor<AccountActorId, AccountActorState>, SectorListReq>() {
    private val accountService: AccountService
        get() = SingletonFactory.getInst(AccountService::class.java)

    override suspend fun handlePlayerRequest(actor: Actor<AccountActorId, AccountActorState>, request: SectorListReq) {
        accountService.handleSectorList(actor.state)
    }
}
