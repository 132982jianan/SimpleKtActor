package game.center.modules.actorHandler

import game.center.modules.gomokumatch.actor.GomokuMatchActor
import game.center.modules.gomokumatch.GomokuMatchService
import game.center.modules.gomokumatch.actor.GomokuMatchActorId
import game.center.modules.gomokumatch.actor.GomokuMatchActorState
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.CenterCancelGomokuMatchAnswer
import game.rpc.proto.CenterCancelGomokuMatchAsk
import game.rpc.proto.CenterJoinGomokuMatchAnswer
import game.rpc.proto.CenterJoinGomokuMatchAsk

/*
 功能：GomokuMatchActor 的消息注册入口。
 */
class GomokuMatchActorHandler : IActorHandler {
    private val gomokuMatchService: GomokuMatchService
        get() = SingletonFactory.getInst(GomokuMatchService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<GomokuMatchActorId, GomokuMatchActorState> {

            /*******************玩家请求*******************/

            //功能：（Game.PlayerActor -> Center.GomokuMatchActor）将玩家加入五子棋匹配队列，有合适对手时发起建房。
            protoRequestSpawn<CenterJoinGomokuMatchAsk, CenterJoinGomokuMatchAnswer> { actor, spawning ->
                gomokuMatchService.handleGomokuMatchJoinQueue(actor, this, spawning)
            }

            //功能：（主动取消由 Game.PlayerActor -> Center.GomokuMatchActor；离线由 Game.PlayerActor -> Center.CenterRpcImpl.playerOffline -> Center.GomokuMatchActor）玩家主动取消匹配或 Center 收到下线通知时移除五子棋排队记录，返回是否移除成功。
            protoRequestSpawn<CenterCancelGomokuMatchAsk, CenterCancelGomokuMatchAnswer> { actor, spawning ->
                gomokuMatchService.handleGomokuMatchCancelQueue(actor, this, spawning)
            }
        }
    }
}
