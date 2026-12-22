package game.center.modules.slgroute

import game.center.modules.slgroute.actor.SlgMapRouteActor
import game.center.modules.slgroute.manager.SlgMapRouteManager
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.CenterSlgMigrateSyncAnswer
import game.rpc.proto.CenterSlgMigrateSyncAsk
import game.rpc.proto.CenterSlgRegisterMapNodeAnswer
import game.rpc.proto.CenterSlgRegisterMapNodeAsk
import game.rpc.proto.CenterSlgResolveMapNodeAnswer
import game.rpc.proto.CenterSlgResolveMapNodeAsk

/*
 功能：Center SLG 地图路由与迁服榜单同步领域的唯一对外入口。
 */
object SlgMapRouteService : IService {
    private val slgMapRouteManager: SlgMapRouteManager
        get() = SingletonFactory.getInst(SlgMapRouteManager::class.java)

    /*
     功能：在 SlgMapRouteActor 邮箱内注册或注销 mapId -> slgNodeId 路由。
     */
    fun handleRegisterMapNode(
        slgMapRouteActor: SlgMapRouteActor,
        centerSlgRegisterMapNodeAsk: CenterSlgRegisterMapNodeAsk,
    ): CenterSlgRegisterMapNodeAnswer {
        return slgMapRouteManager.handleRegisterMapNode(slgMapRouteActor, centerSlgRegisterMapNodeAsk)
    }

    /*
     功能：在 SlgMapRouteActor 邮箱内查询 mapId -> slgNodeId 映射。
     */
    fun handleResolveMapNode(
        slgMapRouteActor: SlgMapRouteActor,
        centerSlgResolveMapNodeAsk: CenterSlgResolveMapNodeAsk,
    ): CenterSlgResolveMapNodeAnswer {
        return slgMapRouteManager.handleResolveMapNode(slgMapRouteActor, centerSlgResolveMapNodeAsk)
    }

    /*
     功能：对外暴露 SLG 节点注册入口。
     */
    suspend fun callRegisterMapNode(
        centerSlgRegisterMapNodeAsk: CenterSlgRegisterMapNodeAsk,
    ): CenterSlgRegisterMapNodeAnswer {
        return slgMapRouteManager.callRegisterMapNode(centerSlgRegisterMapNodeAsk)
    }

    /*
     功能：对外暴露 SLG 地图路由查询入口。
     */
    suspend fun callResolveMapNode(
        centerSlgResolveMapNodeAsk: CenterSlgResolveMapNodeAsk,
    ): CenterSlgResolveMapNodeAnswer {
        return slgMapRouteManager.callResolveMapNode(centerSlgResolveMapNodeAsk)
    }

    /*
     功能：对外暴露永久迁服后的榜单迁移与聊天区服切换同步入口。
     */
    suspend fun handleMigrateSyncRankAndChat(
        centerSlgMigrateSyncAsk: CenterSlgMigrateSyncAsk,
    ): CenterSlgMigrateSyncAnswer {
        return slgMapRouteManager.handleMigrateSyncRankAndChat(centerSlgMigrateSyncAsk)
    }
}
