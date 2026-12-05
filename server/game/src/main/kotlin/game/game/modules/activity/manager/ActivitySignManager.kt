package game.game.modules.activity.manager

import game.common.db.DbPlayer
import game.common.db.model.activity.ActivityBasic
import game.common.db.model.activity.ActivitySignData
import game.common.modules.activity.config.ActivityConfigModule
import game.common.service.SingletonFactory
import game.game.modules.activity.enums.EnumActivityGenre
import game.game.modules.activity.interfaces.IActivityModule
import game.proto.ActivitySignDayItem
import game.proto.ActivitySignKind
import game.proto.ActivitySignMilestoneItem
import game.proto.ActivitySignReq
import game.proto.ActivitySignView
import game.proto.ActivityView
import game.proto.ErrorCode
import kotlin.reflect.KClass

/**
 * 签到活动模板管理器（参考 SLM ActivitySign）：负责逐日签到与累计签到宝箱领取。
 */
object ActivitySignManager : IActivityModule<ActivitySignData> {
    private val activityTimeManager: ActivityTimeManager
        get() = SingletonFactory.getInst(ActivityTimeManager::class.java)

    override val genre: EnumActivityGenre = EnumActivityGenre.SIGN
    override val dataClass: KClass<ActivitySignData> = ActivitySignData::class

    override fun newActivity(basic: ActivityBasic): ActivitySignData {
        return ActivitySignData(basic = basic)
    }

    override fun fillViewBuilder(
        builder: ActivityView.Builder,
        profile: DbPlayer,
        data: ActivitySignData,
        nowMillis: Long,
    ) {
        val activityConfig = ActivityConfigModule.getActivityConfig(data.activityId) ?: return
        val groupId = activityConfig.groupId
        val currentDay = activityTimeManager.getActivityDayIndex(data.basic.openAt, nowMillis)
        val dayConfigList = ActivityConfigModule.getSignDayList(groupId)
        val milestoneConfigList = ActivityConfigModule.getSignMilestoneList(groupId)

        val signView = ActivitySignView.newBuilder()
            .setCurrentDay(currentDay)
            .setSignedCount(data.signedDays.size)
            .addAllDays(
                dayConfigList.map { dayConfig ->
                    ActivitySignDayItem.newBuilder()
                        .setDay(dayConfig.day)
                        .setRewardBeans(dayConfig.rewardBeans)
                        .setUnlocked(dayConfig.day <= currentDay)
                        .setClaimed(dayConfig.day in data.signedDays)
                        .build()
                },
            )
            .addAllMilestones(
                milestoneConfigList.map { milestoneConfig ->
                    ActivitySignMilestoneItem.newBuilder()
                        .setMilestoneId(milestoneConfig.id)
                        .setNeedDays(milestoneConfig.needDays)
                        .setRewardBeans(milestoneConfig.rewardBeans)
                        .setClaimed(milestoneConfig.id in data.claimedMilestones)
                        .build()
                },
            )
            .build()

        builder.setSign(signView)
    }

    /** 处理签到某日或领取累签宝箱请求，返回 (错误码, 新存档, 本次获得豆数)。 */
    fun handleSignAction(
        profile: DbPlayer,
        data: ActivitySignData,
        request: ActivitySignReq,
        nowMillis: Long,
    ): Triple<ErrorCode, ActivitySignData, Long> {
        val activityConfig = ActivityConfigModule.getActivityConfig(data.activityId)
            ?: return Triple(ErrorCode.ActivityNotFound, data, 0L)
        val groupId = activityConfig.groupId

        return when (request.kind) {
            ActivitySignKind.ActivitySignDay -> {
                claimSignDay(profile, data, groupId, request.targetId, nowMillis)
            }
            ActivitySignKind.ActivitySignMilestone -> {
                claimSignMilestone(profile, data, groupId, request.targetId)
            }
            else -> {
                Triple(ErrorCode.ErrInvalidParam, data, 0L)
            }
        }
    }

    private fun claimSignDay(
        profile: DbPlayer,
        data: ActivitySignData,
        groupId: Int,
        day: Int,
        nowMillis: Long,
    ): Triple<ErrorCode, ActivitySignData, Long> {
        val dayConfig = ActivityConfigModule.getSignDayConfig(groupId, day)
            ?: return Triple(ErrorCode.ErrInvalidParam, data, 0L)
        val currentDay = activityTimeManager.getActivityDayIndex(data.basic.openAt, nowMillis)
        if (day > currentDay || day in data.signedDays) {
            return Triple(ErrorCode.ActivityRewardUnavailable, data, 0L)
        }
        val rewardBeans = dayConfig.rewardBeans.toLong()
        if (profile.beans > Long.MAX_VALUE - rewardBeans) {
            return Triple(ErrorCode.ErrInvalidParam, data, 0L)
        }
        return Triple(
            ErrorCode.ErrOk,
            data.copy(signedDays = data.signedDays + day),
            rewardBeans,
        )
    }

    private fun claimSignMilestone(
        profile: DbPlayer,
        data: ActivitySignData,
        groupId: Int,
        milestoneId: Int,
    ): Triple<ErrorCode, ActivitySignData, Long> {
        val milestoneConfig = ActivityConfigModule.getSignMilestoneConfig(groupId, milestoneId)
            ?: return Triple(ErrorCode.ErrInvalidParam, data, 0L)
        if (milestoneId in data.claimedMilestones || data.signedDays.size < milestoneConfig.needDays) {
            return Triple(ErrorCode.ActivityRewardUnavailable, data, 0L)
        }
        val rewardBeans = milestoneConfig.rewardBeans.toLong()
        if (profile.beans > Long.MAX_VALUE - rewardBeans) {
            return Triple(ErrorCode.ErrInvalidParam, data, 0L)
        }
        return Triple(
            ErrorCode.ErrOk,
            data.copy(claimedMilestones = data.claimedMilestones + milestoneId),
            rewardBeans,
        )
    }
}
