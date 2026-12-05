package game.common.db.model.activity

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** 定时福利活动存档：记录本期开放窗口内是否已领取豆子。 */
@Serializable
@SerialName("time_gift")
data class ActivityTimeGiftData(
    override val basic: ActivityBasic,
    val claimed: Boolean = false,
) : BaseActivityData()
