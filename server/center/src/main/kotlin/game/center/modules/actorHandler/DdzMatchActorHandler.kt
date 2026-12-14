package game.center.modules.actorHandler

import game.center.modules.ddzmatch.actor.DdzMatchActor
import game.center.modules.ddzmatch.DdzMatchService
import game.center.modules.ddzmatch.actor.DdzMatchActorId
import game.center.modules.ddzmatch.actor.DdzMatchActorState
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.CenterCancelDdzMatchAnswer
import game.rpc.proto.CenterCancelDdzMatchAsk
import game.rpc.proto.CenterDdzQueueStatsAnswer
import game.rpc.proto.CenterDdzQueueStatsAsk
import game.rpc.proto.CenterJoinDdzMatchAnswer
import game.rpc.proto.CenterJoinDdzMatchAsk

/*
 功能：DdzMatchActor 的消息注册入口。
 */
class DdzMatchActorHandler : IActorHandler {
    private val ddzMatchService: DdzMatchService
        get() = SingletonFactory.getInst(DdzMatchService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<DdzMatchActorId, DdzMatchActorState> {

            /*******************非玩家请求*******************/

            //功能：（Game.PlayerActor -> Center.DdzMatchActor）查询当前各斗地主场次排队人数。
            protoRequestSpawn<CenterDdzQueueStatsAsk, CenterDdzQueueStatsAnswer> { actor, spawning ->
                ddzMatchService.handleDdzQueueStats(actor, spawning)
            }

            //功能：（Game.PlayerActor -> Center.DdzMatchActor）将玩家加入指定斗地主场次 3 人 FIFO 队列并尝试成局建房。
            protoRequestSpawn<CenterJoinDdzMatchAsk, CenterJoinDdzMatchAnswer> { actor, spawning ->
                ddzMatchService.handleDdzMatchJoinQueue(actor, this, spawning)
            }

            //功能：（Game.PlayerActor 或 Center.CenterRpcImpl -> Center.DdzMatchActor）将玩家移出斗地主匹配队列。
            protoRequestSpawn<CenterCancelDdzMatchAsk, CenterCancelDdzMatchAnswer> { actor, spawning ->
                ddzMatchService.handleDdzMatchCancelQueue(actor, this, spawning)
            }
        }
    }
}
