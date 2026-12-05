package game.common.db.model.activity

import kotlinx.serialization.Serializable

/**
 * 玩家单个活动专有存档基类。所有活动模板子类必须标注 @SerialName 并与 EActivityGenre 名称对应。
 */
@Serializable
sealed class BaseActivityData {
    abstract val basic: ActivityBasic

    val activityId: Int
        get() = basic.activityId
}
