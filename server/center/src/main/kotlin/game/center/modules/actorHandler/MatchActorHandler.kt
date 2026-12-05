package game.center.modules.actorHandler

import game.center.modules.match.MatchService
import game.center.modules.match.model.MatchActorId
import game.center.modules.match.model.MatchActorState
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.CenterCancelMatchAnswer
import game.rpc.proto.CenterCancelMatchAsk
import game.rpc.proto.CenterJoinMatchAnswer
import game.rpc.proto.CenterJoinMatchAsk

/*
 功能：MatchActor 的消息注册入口。
 */
class MatchActorHandler : IActorHandler {
    private val matchService: MatchService
        get() = SingletonFactory.getInst(MatchService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<MatchActorId, MatchActorState> {

            /*******************玩家请求*******************/

            //功能：（经 Game 转发）将玩家加入匹配队列，有合适对手时发起建房。
            protoRequestSpawn<CenterJoinMatchAsk, CenterJoinMatchAnswer> { actor, spawning ->
                matchService.handleMatchJoinQueue(actor, this, spawning)
            }

            //功能：（主动取消由 Game.PlayerActor -> Center.MatchActor；离线由 Game.PlayerActor -> Center.CenterRpcImpl.playerOffline -> Center.MatchActor）玩家主动取消匹配或 Center 收到下线通知时移除排队记录，返回是否移除成功。
            protoRequestSpawn<CenterCancelMatchAsk, CenterCancelMatchAnswer> { actor, spawning ->
                matchService.handleMatchCancelQueue(actor, this, spawning)
            }
        }
    }
}
