package game.game.modules.activity.manager

import game.common.db.DbPlayer
import game.common.db.model.activity.ActivityBasic
import game.common.db.model.activity.ActivitySignData
import game.common.db.model.activity.ActivityTimeGiftData
import game.common.db.model.activity.BaseActivityData
import game.common.db.model.activity.PlayerActivityData
import game.common.modules.activity.config.ActivityConfigModule
import game.common.mongo.GlobalDb
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.xls.EActivityTimeType
import game.game.modules.activity.enums.EnumActivityGenre
import game.proto.ActivitySignReq
import game.proto.ActivityTimeGiftClaimReq
import game.proto.ErrorCode
import kotlin.time.Instant

/**
 * 活动核心管理器（参考 SLM PlayerActivityModuleService）：统一执行时间控制、互斥校验、启停生命周期及子玩法调度。
 */
object ActivityManager : IService {
    private val activityTimeManager: ActivityTimeManager
        get() = SingletonFactory.getInst(ActivityTimeManager::class.java)

    private val activityFactory: ActivityFactory
        get() = SingletonFactory.getInst(ActivityFactory::class.java)

    private val activitySignManager: ActivitySignManager
        get() = SingletonFactory.getInst(ActivitySignManager::class.java)

    private val activityTimeGiftManager: ActivityTimeGiftManager
        get() = SingletonFactory.getInst(ActivityTimeGiftManager::class.java)

    /**
     * 刷新玩家活动状态：
     * 1. 清理已删除或已到期的活动时间控制；
     * 2. 关闭失去控制策略、被禁用或模板变更的活动并回调 onCloseActivity；
     * 3. 检查全部控制策略与互斥组，激活新满足条件的控制策略；
     * 4. 为激活控制策略下的启用活动创建存档并回调 onOpenActivity；
     * 5. 遍历当前进行中的活动执行 onRefresh。
     */
    fun refreshPlayerActivities(
        profile: DbPlayer,
        nowMillis: Long,
        serverFirstOpenAt: Instant? = GlobalDb.firstOpenAt,
    ): DbPlayer {
        val nowInstant = Instant.fromEpochMilliseconds(nowMillis)
        val storedData = profile.activities

        val openControlMap = LinkedHashMap<Int, Instant>(storedData.openControlMap)
        val mutualEndMap = LinkedHashMap<Int, Instant>(storedData.mutualEndMap)
        val openActivityMap = LinkedHashMap<Int, BaseActivityData>(storedData.openActivityMap)
        var changedFlag = false

        // 1. 清理失效或已结束的活动时间控制
        val expiredControlIds = ArrayList<Int>()
        for ((controlId, recordedOpenAt) in openControlMap) {
            val controlConfig = ActivityConfigModule.getControlConfig(controlId)
            if (controlConfig == null) {
                expiredControlIds.add(controlId)
                continue
            }
            if (controlConfig.timeType == EActivityTimeType.server_open) {
                val expectedOpenAt = activityTimeManager.resolveOpenAt(controlConfig, profile, nowInstant, serverFirstOpenAt)
                if (expectedOpenAt != recordedOpenAt) {
                    expiredControlIds.add(controlId)
                    continue
                }
            }
            if (nowInstant < recordedOpenAt) {
                expiredControlIds.add(controlId)
                continue
            }
            val closeAt = activityTimeManager.resolveCloseAt(recordedOpenAt, controlConfig)
            if (closeAt != null && nowInstant >= closeAt) {
                expiredControlIds.add(controlId)
            }
        }
        for (controlId in expiredControlIds) {
            openControlMap.remove(controlId)
            changedFlag = true
        }

        // 2. 关闭不再有效的活动并回调关闭钩子
        val closingActivities = ArrayList<BaseActivityData>()
        for ((activityId, activityData) in openActivityMap) {
            val activityConfig = ActivityConfigModule.getActivityConfig(activityId)
            val invalidConfig = activityConfig == null ||
                !activityConfig.enabled ||
                !openControlMap.containsKey(activityConfig.timeControlId) ||
                ActivityConfigModule.getControlConfig(activityConfig.timeControlId) == null
            if (invalidConfig) {
                closingActivities.add(activityData)
                continue
            }
            val expectedGenre = EnumActivityGenre.fromGenreId(activityConfig.genreId)
            if (expectedGenre == null || !activityFactory.matchesGenre(expectedGenre, activityData)) {
                closingActivities.add(activityData)
            }
        }
        for (closingActivity in closingActivities) {
            openActivityMap.remove(closingActivity.activityId)
            activityFactory.onCloseActivity(profile, closingActivity, nowMillis)
            changedFlag = true
        }

        // 3. 扫描全部时间控制策略，按互斥组激活新窗口
        for (controlConfig in ActivityConfigModule.controlId2ControlConfigMap.values) {
            val controlId = controlConfig.controlId
            if (openControlMap.containsKey(controlId)) {
                continue
            }
            val mutualGroup = controlConfig.mutualGroup
            if (mutualGroup > 0) {
                val mutualEndAt = mutualEndMap[mutualGroup]
                if (mutualEndAt != null && mutualEndAt > nowInstant) {
                    continue
                }
            }
            val openAt = activityTimeManager.resolveOpenAt(controlConfig, profile, nowInstant, serverFirstOpenAt)
                ?: continue
            val closeAt = activityTimeManager.resolveCloseAt(openAt, controlConfig)
            if (closeAt != null && nowInstant >= closeAt) {
                continue
            }
            if (mutualGroup > 0) {
                mutualEndMap[mutualGroup] = closeAt ?: Instant.DISTANT_FUTURE
            }
            openControlMap[controlId] = openAt
            changedFlag = true
        }

        // 4. 为已生效控制策略下的启用活动创建实例并回调开启钩子
        for (activityConfig in ActivityConfigModule.enabledActivityConfigList) {
            val activityId = activityConfig.activityId
            if (openActivityMap.containsKey(activityId)) {
                continue
            }
            val openAt = openControlMap[activityConfig.timeControlId] ?: continue
            val controlConfig = ActivityConfigModule.getControlConfig(activityConfig.timeControlId) ?: continue
            val genre = EnumActivityGenre.fromGenreId(activityConfig.genreId) ?: continue
            val closeAt = activityTimeManager.resolveCloseAt(openAt, controlConfig)
            val createdData = activityFactory.newActivity(
                genre = genre,
                basic = ActivityBasic(
                    activityId = activityId,
                    openAt = openAt,
                    closeAt = closeAt,
                ),
            ) ?: continue
            val openedData = activityFactory.onOpenActivity(profile, createdData, nowMillis)
            openActivityMap[activityId] = openedData
            changedFlag = true
        }

        // 5. 对全部进行中的活动同步调整结束时间（支持热更调持续天数）并执行 onRefresh
        for ((activityId, currentData) in openActivityMap.toMap()) {
            val activityConfig = ActivityConfigModule.getActivityConfig(activityId) ?: continue
            val controlConfig = ActivityConfigModule.getControlConfig(activityConfig.timeControlId) ?: continue
            val expectedCloseAt = activityTimeManager.resolveCloseAt(currentData.basic.openAt, controlConfig)
            var workingData = currentData
            if (workingData.basic.closeAt != expectedCloseAt) {
                workingData = updateCloseAt(workingData, expectedCloseAt)
                changedFlag = true
            }
            val refreshedData = activityFactory.onRefresh(profile, workingData, nowMillis)
            if (refreshedData !== workingData || refreshedData != currentData) {
                openActivityMap[activityId] = refreshedData
                changedFlag = true
            }
        }

        if (!changedFlag) {
            return profile
        }
        return profile.copy(
            activities = PlayerActivityData(
                mutualEndMap = mutualEndMap.toMap(),
                openControlMap = openControlMap.toMap(),
                openActivityMap = openActivityMap.toMap(),
            ),
        )
    }

    /** 处理签到活动请求（每日签到 / 领取累签宝箱）。 */
    fun handleSign(
        profile: DbPlayer,
        activitySignReq: ActivitySignReq,
        nowMillis: Long,
        serverFirstOpenAt: Instant? = GlobalDb.firstOpenAt,
    ): Pair<ErrorCode, DbPlayer> {
        // 1. 先刷新玩家活动状态并校验目标活动是否存在且为签到类型
        val refreshedProfile = refreshPlayerActivities(profile, nowMillis, serverFirstOpenAt)
        val activityData = refreshedProfile.activities.openActivityMap[activitySignReq.activityId]
            ?: return ErrorCode.ActivityNotFound to refreshedProfile
        if (activityData !is ActivitySignData) {
            return ErrorCode.ErrInvalidParam to refreshedProfile
        }

        // 2. 委派签到模板管理器执行具体签到或宝箱领取逻辑
        val (errorCode, updatedSignData, addedBeans) = activitySignManager.handleSignAction(
            profile = refreshedProfile,
            activitySignData = activityData,
            activitySignReq = activitySignReq,
            nowMillis = nowMillis,
        )
        if (errorCode != ErrorCode.ErrOk) {
            return errorCode to refreshedProfile
        }

        // 3. 发放奖励豆子并写回更新后的签到活动存档
        val nextActivityMap = LinkedHashMap<Int, BaseActivityData>(refreshedProfile.activities.openActivityMap)
        nextActivityMap[activitySignReq.activityId] = updatedSignData
        val updatedProfile = refreshedProfile.withBeans(refreshedProfile.beans + addedBeans).copy(
            activities = refreshedProfile.activities.copy(openActivityMap = nextActivityMap.toMap()),
        )
        return ErrorCode.ErrOk to updatedProfile
    }

    /** 处理定时吉时福利领取请求。 */
    fun handleTimeGiftClaim(
        profile: DbPlayer,
        activityTimeGiftClaimReq: ActivityTimeGiftClaimReq,
        nowMillis: Long,
        serverFirstOpenAt: Instant? = GlobalDb.firstOpenAt,
    ): Pair<ErrorCode, DbPlayer> {
        // 1. 先刷新玩家活动状态并校验目标活动是否存在且为定时福利类型
        val refreshedProfile = refreshPlayerActivities(profile, nowMillis, serverFirstOpenAt)
        val activityData = refreshedProfile.activities.openActivityMap[activityTimeGiftClaimReq.activityId]
            ?: return ErrorCode.ActivityNotFound to refreshedProfile
        if (activityData !is ActivityTimeGiftData) {
            return ErrorCode.ErrInvalidParam to refreshedProfile
        }

        // 2. 委派定时福利模板管理器校验并标记领取
        val (errorCode, updatedGiftData, addedBeans) = activityTimeGiftManager.handleClaim(
            profile = refreshedProfile,
            data = activityData,
        )
        if (errorCode != ErrorCode.ErrOk) {
            return errorCode to refreshedProfile
        }

        // 3. 发放奖励豆子并写回更新后的活动存档
        val nextActivityMap = LinkedHashMap<Int, BaseActivityData>(refreshedProfile.activities.openActivityMap)
        nextActivityMap[activityTimeGiftClaimReq.activityId] = updatedGiftData
        val updatedProfile = refreshedProfile.withBeans(refreshedProfile.beans + addedBeans).copy(
            activities = refreshedProfile.activities.copy(openActivityMap = nextActivityMap.toMap()),
        )
        return ErrorCode.ErrOk to updatedProfile
    }

    private fun updateCloseAt(activityData: BaseActivityData, closeAt: Instant?): BaseActivityData {
        val nextBasic = activityData.basic.copy(closeAt = closeAt)
        return when (activityData) {
            is ActivitySignData -> {
                activityData.copy(basic = nextBasic)
            }
            is ActivityTimeGiftData -> {
                activityData.copy(basic = nextBasic)
            }
        }
    }
}
