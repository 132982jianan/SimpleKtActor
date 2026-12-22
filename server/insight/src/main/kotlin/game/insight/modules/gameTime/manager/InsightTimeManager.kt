package game.insight.modules.gameTime.manager

import game.common.modules.gameTime.GameTimeService
import game.common.modules.gameTime.model.UpdateGameTimeResponse
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.insight.modules.gameTime.model.GameTimeResponse
import game.insight.modules.gameTime.model.UpdateGameTimeRequest

/*
 功能：Insight 分布式逻辑时间运维管理器，经 SingletonFactory 调用公共 GameTimeService。
 */
object InsightTimeManager : IService {
    // 公共分布式时间领域服务入口
    private val gameTimeService: GameTimeService
        get() = SingletonFactory.getInst(GameTimeService::class.java)

    /*
     功能：获取当前集群逻辑时间与偏移快照。
     */
    fun getGameTime(): GameTimeResponse {
        return GameTimeResponse(
            systemTimeMillis = GameClock.systemNowMillis(),
            gameTimeMillis = GameClock.nowMillis(),
            offsetMillis = GameClock.gmTimeOffsetMillis(),
            dayKey = GameClock.currentDayKey(),
        )
    }

    /*
     功能：根据运维指令执行分布式时间推进或重置。
     */
    suspend fun updateGameTime(updateGameTimeRequest: UpdateGameTimeRequest): UpdateGameTimeResponse {
        // 1. 归一化操作指令并分发至对应的时间推进或重置分支
        return when (updateGameTimeRequest.operation.trim().uppercase()) {
            // 2. 指定绝对时间戳推进：校验目标时间戳合法后同步全集群
            "SET" -> {
                val targetTimeMillis = updateGameTimeRequest.targetTimeMillis
                if (targetTimeMillis == null || targetTimeMillis <= 0L) {
                    buildInvalidTimeResponse("SET 操作必须传入合法的 targetTimeMillis")
                } else {
                    gameTimeService.advanceToTargetMillis(targetTimeMillis)
                }
            }

            // 3. 按小时增量推进：校验增量大于 0 后计算目标时间并推进
            "ADD_HOURS" -> {
                val deltaHours = updateGameTimeRequest.deltaHours ?: 0L
                if (deltaHours <= 0L) {
                    buildInvalidTimeResponse("ADD_HOURS 操作必须传入大于 0 的小时数")
                } else {
                    val targetTimeMillis = GameClock.nowMillis() + deltaHours * 3_600_000L
                    gameTimeService.advanceToTargetMillis(targetTimeMillis)
                }
            }

            // 4. 快捷推进至次日或次周零点后 1 秒，或重置为物理系统时间
            "NEXT_DAY" -> {
                val targetTimeMillis = GameClock.nextDayStartMillis() + 1_000L
                gameTimeService.advanceToTargetMillis(targetTimeMillis)
            }

            "NEXT_WEEK" -> {
                val targetTimeMillis = GameClock.nextWeekStartMillis() + 1_000L
                gameTimeService.advanceToTargetMillis(targetTimeMillis)
            }

            "RESET" -> {
                gameTimeService.resetToSystemTime()
            }

            // 5. 未知操作类型返回参数错误响应
            else -> {
                buildInvalidTimeResponse("不支持的操作类型: ${updateGameTimeRequest.operation}")
            }
        }
    }

    /*
     功能：构造时间调整参数无效的响应。
     */
    private fun buildInvalidTimeResponse(message: String): UpdateGameTimeResponse {
        return UpdateGameTimeResponse(
            success = false,
            message = message,
            systemTimeMillis = GameClock.systemNowMillis(),
            gameTimeMillis = GameClock.nowMillis(),
            offsetMillis = GameClock.gmTimeOffsetMillis(),
            dayKey = GameClock.currentDayKey(),
            nodes = emptyList(),
        )
    }
}
