package game.game.modules.activity.manager

import game.common.db.DbPlayer
import game.common.modules.activity.config.ActivityConfigModule
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.ActivityTabView
import game.proto.ActivityView

/**
 * 活动协议组装管理器：将玩家已开启活动按配置页签归组并排序输出。
 */
object ActivityProtoManager : IService {
    private val activityFactory: ActivityFactory
        get() = SingletonFactory.getInst(ActivityFactory::class.java)

    /*
     功能：按配置页签归组并排序构建玩家当前已开启活动的视图列表。
     */
    fun buildTabViews(profile: DbPlayer, nowMillis: Long): List<ActivityTabView> {
        // 1. 无进行中活动时直接返回空页签列表
        val openActivityMap = profile.activities.openActivityMap
        if (openActivityMap.isEmpty()) {
            return emptyList()
        }

        // 2. 遍历启用活动配置构建各子活动视图并按页签 ID 分组
        val tabId2ViewsMap = LinkedHashMap<Int, MutableList<ActivityView>>()
        for (activityConfig in ActivityConfigModule.enabledActivityConfigList) {
            val activityData = openActivityMap[activityConfig.activityId] ?: continue
            val viewBuilder = ActivityView.newBuilder()
                .setActivityId(activityConfig.activityId)
                .setName(activityConfig.name)
                .setGenreId(activityConfig.genreId)
                .setOpenTime(activityData.basic.openAt.toEpochMilliseconds())
                .setCloseTime(activityData.basic.closeAt?.toEpochMilliseconds() ?: 0L)

            activityFactory.fillViewBuilder(viewBuilder, profile, activityData, nowMillis)
            tabId2ViewsMap.computeIfAbsent(activityConfig.tabId) { ArrayList() }.add(viewBuilder.build())
        }

        // 3. 按配置的页签顺序过滤非空页签并组装最终视图列表
        val tabViews = ArrayList<ActivityTabView>()
        for (tabConfig in ActivityConfigModule.orderedTabConfigList) {
            val childActivities = tabId2ViewsMap[tabConfig.tabId]
            if (childActivities.isNullOrEmpty()) {
                continue
            }
            tabViews.add(
                ActivityTabView.newBuilder()
                    .setTabId(tabConfig.tabId)
                    .setName(tabConfig.name)
                    .setSubtitle(tabConfig.subtitle)
                    .addAllActivities(childActivities)
                    .build(),
            )
        }
        return tabViews
    }
}
