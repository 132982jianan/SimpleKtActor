package game.portal.modules.game

import game.common.service.IService
import game.common.service.SingletonFactory
import game.portal.modules.game.manager.GameRouteManager
import game.portal.modules.game.model.GameAddressResponse
import game.portal.modules.game.model.HealthResponse

/*
 功能：Portal 游戏节点分配与健康检查的唯一对外领域服务入口。
 */
object GameRouteService : IService {
    // 负责游戏节点健康检查与轮询分配
    private val gameRouteManager: GameRouteManager
        get() = SingletonFactory.getInst(GameRouteManager::class.java)

    /*
     功能：获取集群核心节点健康概览。
     */
    fun getHealthStatus(): HealthResponse {
        return gameRouteManager.getHealthStatus()
    }

    /*
     功能：按轮询顺序 分配游戏节点地址。
     */
    fun selectGameAddress(): GameAddressResponse {
        return gameRouteManager.selectGameAddress()
    }
}
