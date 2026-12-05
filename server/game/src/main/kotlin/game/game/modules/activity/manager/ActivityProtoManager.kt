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

    fun buildTabViews(profile: DbPlayer, nowMillis: Long): List<ActivityTabView> {
        val openActivityMap = profile.activities.openActivityMap
        if (openActivityMap.isEmpty()) {
            return emptyList()
        }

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
