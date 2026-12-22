package game.game.modules.account.handler

import game.game.modules.account.actor.AccountActor
import game.common.actor.Actor
import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.account.AccountService
import game.game.modules.account.actor.AccountActorId
import game.game.modules.account.actor.AccountActorState
import game.proto.SectorListReq

/*
 功能：接收获取区服列表请求。
 */
class MsgSectorListHandler : AbsPlayerRequestHandler<AccountActor, SectorListReq>() {
    private val accountService: AccountService
        get() = SingletonFactory.getInst(AccountService::class.java)

    override suspend fun handlePlayerRequest(accountActor: AccountActor, sectorListReq: SectorListReq) {
        accountService.handleSectorList(accountActor.state)
    }
}
