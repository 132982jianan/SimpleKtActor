package game.game.modules.session.handler

import game.common.actor.Actor
import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.session.SessionService
import game.game.modules.session.model.SessionActorId
import game.game.modules.session.model.SessionActorState
import game.proto.HeartBeatReq

/*
 功能：接收心跳请求。
 */
class MsgHeartBeatHandler : AbsPlayerRequestHandler<Actor<SessionActorId, SessionActorState>, HeartBeatReq>() {
    private val sessionService: SessionService
        get() = SingletonFactory.getInst(SessionService::class.java)

    override suspend fun handlePlayerRequest(actor: Actor<SessionActorId, SessionActorState>, request: HeartBeatReq) {
        sessionService.handleHeartBeat(actor)
    }
}
