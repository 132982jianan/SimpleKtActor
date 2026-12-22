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

    /*
     功能：基于活动基础信息创建初始化的签到活动存档数据。
     */
    override fun newActivity(activityBasic: ActivityBasic): ActivitySignData {
        return ActivitySignData(basic = activityBasic)
    }

    /*
     功能：将签到活动的逐日状态与累签宝箱进度填充到活动视图构建器中。
     */
    override fun fillViewBuilder(
        activityViewBuilder: ActivityView.Builder,
        profile: DbPlayer,
        activitySignData: ActivitySignData,
        nowMillis: Long,
    ) {
        // 1. 读取活动配置与当前已开启天数，加载每日签到和累签宝箱配置
        val activityConfig = ActivityConfigModule.getActivityConfig(activitySignData.activityId) ?: return
        val groupId = activityConfig.groupId
        val currentDay = activityTimeManager.getActivityDayIndex(activitySignData.basic.openAt, nowMillis)
        val dayConfigList = ActivityConfigModule.getSignDayList(groupId)
        val milestoneConfigList = ActivityConfigModule.getSignMilestoneList(groupId)

        // 2. 组装每日签到条目与累签宝箱进度视图并写入构建器
        val signView = ActivitySignView.newBuilder()
            .setCurrentDay(currentDay)
            .setSignedCount(activitySignData.signedDays.size)
            .addAllDays(
                dayConfigList.map { dayConfig ->
                    ActivitySignDayItem.newBuilder()
                        .setDay(dayConfig.day)
                        .setRewardBeans(dayConfig.rewardBeans)
                        .setUnlocked(dayConfig.day <= currentDay)
                        .setClaimed(dayConfig.day in activitySignData.signedDays)
                        .build()
                },
            )
            .addAllMilestones(
                milestoneConfigList.map { milestoneConfig ->
                    ActivitySignMilestoneItem.newBuilder()
                        .setMilestoneId(milestoneConfig.id)
                        .setNeedDays(milestoneConfig.needDays)
                        .setRewardBeans(milestoneConfig.rewardBeans)
                        .setClaimed(milestoneConfig.id in activitySignData.claimedMilestones)
                        .build()
                },
            )
            .build()

        activityViewBuilder.setSign(signView)
    }

    /** 处理签到某日或领取累签宝箱请求，返回 (错误码, 新存档, 本次获得豆数)。 */
    fun handleSignAction(
        profile: DbPlayer,
        activitySignData: ActivitySignData,
        activitySignReq: ActivitySignReq,
        nowMillis: Long,
    ): Triple<ErrorCode, ActivitySignData, Long> {
        // 1. 校验活动配置并提取签到奖励分组 ID
        val activityConfig = ActivityConfigModule.getActivityConfig(activitySignData.activityId)
            ?: return Triple(ErrorCode.ActivityNotFound, activitySignData, 0L)
        val groupId = activityConfig.groupId

        // 2. 按请求操作类型分发至每日签到或累签宝箱领取
        return when (activitySignReq.kind) {
            ActivitySignKind.ActivitySignDay -> {
                claimSignDay(profile, activitySignData, groupId, activitySignReq.targetId, nowMillis)
            }
            ActivitySignKind.ActivitySignMilestone -> {
                claimSignMilestone(profile, activitySignData, groupId, activitySignReq.targetId)
            }
            else -> {
                Triple(ErrorCode.ErrInvalidParam, activitySignData, 0L)
            }
        }
    }

    private fun claimSignDay(
        profile: DbPlayer,
        activitySignData: ActivitySignData,
        groupId: Int,
        day: Int,
        nowMillis: Long,
    ): Triple<ErrorCode, ActivitySignData, Long> {
        // 1. 校验目标签到日配置是否存在以及是否已解锁且未重复领取
        val dayConfig = ActivityConfigModule.getSignDayConfig(groupId, day)
            ?: return Triple(ErrorCode.ErrInvalidParam, activitySignData, 0L)
        val currentDay = activityTimeManager.getActivityDayIndex(activitySignData.basic.openAt, nowMillis)
        if (day > currentDay || day in activitySignData.signedDays) {
            return Triple(ErrorCode.ActivityRewardUnavailable, activitySignData, 0L)
        }
        // 2. 校验豆子余额防溢出并返回新增签到日及奖励豆数
        val rewardBeans = dayConfig.rewardBeans.toLong()
        if (profile.beans > Long.MAX_VALUE - rewardBeans) {
            return Triple(ErrorCode.ErrInvalidParam, activitySignData, 0L)
        }
        return Triple(
            ErrorCode.ErrOk,
            activitySignData.copy(signedDays = activitySignData.signedDays + day),
            rewardBeans,
        )
    }

    private fun claimSignMilestone(
        profile: DbPlayer,
        activitySignData: ActivitySignData,
        groupId: Int,
        milestoneId: Int,
    ): Triple<ErrorCode, ActivitySignData, Long> {
        // 1. 校验累签宝箱配置、是否已领取及累计签到天数是否达标
        val milestoneConfig = ActivityConfigModule.getSignMilestoneConfig(groupId, milestoneId)
            ?: return Triple(ErrorCode.ErrInvalidParam, activitySignData, 0L)
        if (milestoneId in activitySignData.claimedMilestones || activitySignData.signedDays.size < milestoneConfig.needDays) {
            return Triple(ErrorCode.ActivityRewardUnavailable, activitySignData, 0L)
        }
        // 2. 校验豆子余额防溢出并记录已领取宝箱与奖励豆数
        val rewardBeans = milestoneConfig.rewardBeans.toLong()
        if (profile.beans > Long.MAX_VALUE - rewardBeans) {
            return Triple(ErrorCode.ErrInvalidParam, activitySignData, 0L)
        }
        return Triple(
            ErrorCode.ErrOk,
            activitySignData.copy(claimedMilestones = activitySignData.claimedMilestones + milestoneId),
            rewardBeans,
        )
    }
}
