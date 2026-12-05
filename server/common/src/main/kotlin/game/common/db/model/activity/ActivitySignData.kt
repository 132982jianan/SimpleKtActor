package game.common.db.model.activity

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** 签到活动存档：记录已签到的天数及已领取的累签宝箱档位。 */
@Serializable
@SerialName("sign")
data class ActivitySignData(
    override val basic: ActivityBasic,
    val signedDays: Set<Int> = emptySet(),
    val claimedMilestones: Set<Int> = emptySet(),
) : BaseActivityData()
