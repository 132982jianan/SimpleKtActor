package game.insight.modules.gameTime

import game.common.modules.gameTime.model.UpdateGameTimeResponse
import game.common.service.IService
import game.common.service.SingletonFactory
import game.insight.modules.gameTime.manager.InsightTimeManager
import game.insight.modules.gameTime.model.GameTimeResponse
import game.insight.modules.gameTime.model.UpdateGameTimeRequest

/*
 功能：Insight 分布式逻辑时间运维模块的唯一对外服务入口。
 */
object InsightTimeService : IService {
    // 分布式时间运维管理器
    private val insightTimeManager: InsightTimeManager
        get() = SingletonFactory.getInst(InsightTimeManager::class.java)

    /*
     功能：获取当前集群逻辑时间状态。
     */
    fun getGameTime(): GameTimeResponse {
        return insightTimeManager.getGameTime()
    }

    /*
     功能：执行集群逻辑时间推进或重置。
     */
    suspend fun updateGameTime(updateGameTimeRequest: UpdateGameTimeRequest): UpdateGameTimeResponse {
        return insightTimeManager.updateGameTime(updateGameTimeRequest)
    }
}
