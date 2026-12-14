package game.center.modules.actorHandler

import game.center.modules.mjmatch.actor.MjMatchActor
import game.center.modules.mjmatch.MjMatchService
import game.center.modules.mjmatch.actor.MjMatchActorId
import game.center.modules.mjmatch.actor.MjMatchActorState
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.CenterCancelMjMatchAnswer
import game.rpc.proto.CenterCancelMjMatchAsk
import game.rpc.proto.CenterJoinMjMatchAnswer
import game.rpc.proto.CenterJoinMjMatchAsk
import game.rpc.proto.CenterMjQueueStatsAnswer
import game.rpc.proto.CenterMjQueueStatsAsk

/*
 功能：MjMatchActor 的消息注册入口。
 */
class MjMatchActorHandler : IActorHandler {
    private val mjMatchService: MjMatchService
        get() = SingletonFactory.getInst(MjMatchService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<MjMatchActorId, MjMatchActorState> {

            /*******************非玩家请求*******************/

            //功能：（Game.PlayerActor -> Center.MjMatchActor）查询当前各麻将场次排队人数。
            protoRequestSpawn<CenterMjQueueStatsAsk, CenterMjQueueStatsAnswer> { actor, spawning ->
                mjMatchService.handleMjQueueStats(actor, spawning)
            }

            //功能：（Game.PlayerActor -> Center.MjMatchActor）将玩家加入指定麻将场次 4 人 FIFO 队列并尝试成局建房。
            protoRequestSpawn<CenterJoinMjMatchAsk, CenterJoinMjMatchAnswer> { actor, spawning ->
                mjMatchService.handleMjMatchJoinQueue(actor, this, spawning)
            }

            //功能：（Game.PlayerActor 或 Center.CenterRpcImpl -> Center.MjMatchActor）将玩家移出麻将匹配队列。
            protoRequestSpawn<CenterCancelMjMatchAsk, CenterCancelMjMatchAnswer> { actor, spawning ->
                mjMatchService.handleMjMatchCancelQueue(actor, this, spawning)
            }
        }
    }
}
