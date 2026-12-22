package game.game.modules.activity.manager

import game.common.db.DbPlayer
import game.common.db.model.activity.ActivityBasic
import game.common.db.model.activity.ActivityTimeGiftData
import game.common.modules.activity.config.ActivityConfigModule
import game.game.modules.activity.enums.EnumActivityGenre
import game.game.modules.activity.interfaces.IActivityModule
import game.proto.ActivityTimeGiftView
import game.proto.ActivityView
import game.proto.ErrorCode
import kotlin.reflect.KClass

/**
 * 定时吉时福利活动模板管理器：在每日固定时段开放窗口内领取固定豆子福利。
 */
object ActivityTimeGiftManager : IActivityModule<ActivityTimeGiftData> {
    override val genre: EnumActivityGenre = EnumActivityGenre.TIME_GIFT
    override val dataClass: KClass<ActivityTimeGiftData> = ActivityTimeGiftData::class

    /*
     功能：基于活动基础信息创建初始化的定时吉时福利存档数据。
     */
    override fun newActivity(basic: ActivityBasic): ActivityTimeGiftData {
        return ActivityTimeGiftData(basic = basic, claimed = false)
    }

    /*
     功能：将定时吉时福利的奖励说明与领取状态填充到活动视图构建器中。
     */
    override fun fillViewBuilder(
        builder: ActivityView.Builder,
        profile: DbPlayer,
        data: ActivityTimeGiftData,
        nowMillis: Long,
    ) {
        // 1. 查询活动及对应的定时吉时福利配置
        val activityConfig = ActivityConfigModule.getActivityConfig(data.activityId) ?: return
        val giftConfig = ActivityConfigModule.getTimeGiftConfig(activityConfig.groupId) ?: return
        // 2. 填充奖励标题、描述、豆数与领取状态至活动视图
        builder.setTimeGift(
            ActivityTimeGiftView.newBuilder()
                .setTitle(giftConfig.title)
                .setDesc(giftConfig.desc)
                .setRewardBeans(giftConfig.rewardBeans)
                .setClaimed(data.claimed)
                .build(),
        )
    }

    /** 领取本期定时吉时福利，返回 (错误码, 新存档, 本次获得豆数)。 */
    fun handleClaim(
        profile: DbPlayer,
        data: ActivityTimeGiftData,
    ): Triple<ErrorCode, ActivityTimeGiftData, Long> {
        // 1. 校验本期福利是否已领取以及活动与福利配置是否完整
        if (data.claimed) {
            return Triple(ErrorCode.ActivityRewardUnavailable, data, 0L)
        }
        val activityConfig = ActivityConfigModule.getActivityConfig(data.activityId)
            ?: return Triple(ErrorCode.ActivityNotFound, data, 0L)
        val giftConfig = ActivityConfigModule.getTimeGiftConfig(activityConfig.groupId)
            ?: return Triple(ErrorCode.ActivityNotFound, data, 0L)
        // 2. 校验豆子防溢出并返回已领取状态及奖励豆数
        val rewardBeans = giftConfig.rewardBeans.toLong()
        if (profile.beans > Long.MAX_VALUE - rewardBeans) {
            return Triple(ErrorCode.ErrInvalidParam, data, 0L)
        }
        return Triple(ErrorCode.ErrOk, data.copy(claimed = true), rewardBeans)
    }
}
