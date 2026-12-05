package game.game.modules.activity.interfaces

import game.common.db.DbPlayer
import game.common.db.model.activity.ActivityBasic
import game.common.db.model.activity.BaseActivityData
import game.common.service.IService
import game.game.modules.activity.enums.EnumActivityGenre
import game.proto.ActivityView
import kotlin.reflect.KClass

/**
 * 活动玩法模板契约（参考 SLM ActivityModule）：每种活动模板实现独立生命周期与视图组装。
 */
interface IActivityModule<Data : BaseActivityData> : IService {
    val genre: EnumActivityGenre
    val dataClass: KClass<Data>

    fun newActivity(basic: ActivityBasic): Data

    fun onOpenActivity(profile: DbPlayer, data: Data, nowMillis: Long): Data {
        return data
    }

    fun onCloseActivity(profile: DbPlayer, data: Data, nowMillis: Long) {
    }

    fun onRefresh(profile: DbPlayer, data: Data, nowMillis: Long): Data {
        return data
    }

    fun fillViewBuilder(
        builder: ActivityView.Builder,
        profile: DbPlayer,
        data: Data,
        nowMillis: Long,
    )
}
