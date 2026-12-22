package game.insight.modules.slg

import game.common.service.IService
import game.common.service.SingletonFactory
import game.insight.modules.slg.manager.SlgInsightManager
import game.insight.modules.slg.model.SlgClusterStatusResponse
import game.insight.modules.slg.model.SlgGmGrantRequest
import game.insight.modules.slg.model.SlgGmGrantResponse
import game.insight.modules.slg.model.SlgKvkPhaseRequest
import game.insight.modules.slg.model.SlgKvkPhaseResponse

/*
 功能：Insight SLG 运维模块对外唯一门面服务。
 */
class SlgInsightService : IService {
    private val slgInsightManager: SlgInsightManager
        get() = SingletonFactory.getInst(SlgInsightManager::class.java)

    /*
     功能：查询全集群 SLG 地图负载与 KvK 赛季状态。
     */
    suspend fun getClusterStatus(): SlgClusterStatusResponse {
        return slgInsightManager.getClusterStatus()
    }

    /*
     功能：手动推进或重置跨服 KvK 赛季阶段。
     */
    suspend fun updateKvkPhase(slgKvkPhaseRequest: SlgKvkPhaseRequest): SlgKvkPhaseResponse {
        return slgInsightManager.updateKvkPhase(slgKvkPhaseRequest)
    }

    /*
     功能：向指定玩家定向发放 SLG 资源与道具。
     */
    suspend fun grantItems(slgGmGrantRequest: SlgGmGrantRequest): SlgGmGrantResponse {
        return slgInsightManager.grantItems(slgGmGrantRequest)
    }
}
