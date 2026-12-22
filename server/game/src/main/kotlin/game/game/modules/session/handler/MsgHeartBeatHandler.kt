package game.game.modules.session.handler

import game.game.modules.session.actor.SessionActor
import game.common.actor.Actor
import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.session.SessionService
import game.game.modules.session.actor.SessionActorId
import game.game.modules.session.actor.SessionActorState
import game.proto.HeartBeatReq

/*
 功能：接收心跳请求。
 */
class MsgHeartBeatHandler : AbsPlayerRequestHandler<SessionActor, HeartBeatReq>() {
    private val sessionService: SessionService
        get() = SingletonFactory.getInst(SessionService::class.java)

    override suspend fun handlePlayerRequest(sessionActor: SessionActor, heartBeatReq: HeartBeatReq) {
        sessionService.handleHeartBeat(sessionActor)
    }
}
