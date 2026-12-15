package game.center.modules.actorHandler

import game.center.modules.slgroute.SlgMapRouteService
import game.center.modules.slgroute.actor.SlgMapRouteActorId
import game.center.modules.slgroute.actor.SlgMapRouteActorState
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.CenterSlgRegisterMapNodeAnswer
import game.rpc.proto.CenterSlgRegisterMapNodeAsk
import game.rpc.proto.CenterSlgResolveMapNodeAnswer
import game.rpc.proto.CenterSlgResolveMapNodeAsk

/*
 功能：SlgMapRouteActor 的消息注册入口。
 */
class SlgMapRouteActorHandler : IActorHandler {
    private val slgMapRouteService: SlgMapRouteService
        get() = SingletonFactory.getInst(SlgMapRouteService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<SlgMapRouteActorId, SlgMapRouteActorState> {

            /*******************非玩家请求*******************/

            //功能：（Slg.SlgStart -> Center.SlgMapRouteActor）注册或注销大地图 mapId -> slgNodeId 权威路由。
            protoRequestSpawn<CenterSlgRegisterMapNodeAsk, CenterSlgRegisterMapNodeAnswer> { actor, spawning ->
                slgMapRouteService.handleRegisterMapNode(actor, this, spawning)
            }

            //功能：（Game.SlgMapProxyManager / Insight -> Center.SlgMapRouteActor）解析指定大地图对应的 SLG 节点 ID。
            protoRequestSpawn<CenterSlgResolveMapNodeAsk, CenterSlgResolveMapNodeAnswer> { actor, spawning ->
                slgMapRouteService.handleResolveMapNode(actor, this, spawning)
            }
        }
    }
}
