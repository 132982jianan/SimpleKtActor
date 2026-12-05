package game.game.modules.session.handler

import game.common.actor.Actor
import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.session.SessionService
import game.game.modules.session.model.SessionActorId
import game.game.modules.session.model.SessionActorState
import game.proto.AccountLoginReq

/*
 功能：接收账号登录请求。
 */
class MsgAccountLoginHandler : AbsPlayerRequestHandler<Actor<SessionActorId, SessionActorState>, AccountLoginReq>() {
    private val sessionService: SessionService
        get() = SingletonFactory.getInst(SessionService::class.java)

    override suspend fun handlePlayerRequest(actor: Actor<SessionActorId, SessionActorState>, request: AccountLoginReq) {
        sessionService.handleAccountLogin(actor, request)
    }
}
