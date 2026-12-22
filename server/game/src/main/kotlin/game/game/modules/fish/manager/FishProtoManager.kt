package game.game.modules.fish.manager

import game.common.modules.fish.config.FishConfigModule
import game.common.service.IService
import game.proto.FishShopPackInfo
import game.proto.FishTierInfo

/*
 功能：捕鱼客户端协议视图组装管理器（场次概览与弹药商店货架）。
 */
object FishProtoManager : IService {
    /*
     功能：结合配置表与 Center 实时房间/人数统计组装捕鱼场次列表。
     */
    fun buildTierList(
        tierId2RoomCountMap: Map<Int, Int>,
        tierId2PlayerCountMap: Map<Int, Int>,
    ): List<FishTierInfo> {
        // 1. 遍历启用场次配置并结合 Center 实时房间数与人数构建场次视图列表
        return FishConfigModule.enabledTierList.map { tierConfig ->
            FishTierInfo.newBuilder()
                .setTierId(tierConfig.tierId)
                .setName(tierConfig.name)
                .setHint(tierConfig.hint)
                .setMinCannonLevel(tierConfig.minCannonLevel)
                .setMaxCannonLevel(tierConfig.maxCannonLevel)
                .setHpScalePct(tierConfig.hpScalePct)
                .setRewardScalePct(tierConfig.rewardScalePct)
                .setMaxSeats(tierConfig.maxSeats)
                .setMaxSpectators(tierConfig.maxSpectators)
                .setActiveRoomCount(tierId2RoomCountMap[tierConfig.tierId] ?: 0)
                .setTotalPlayers(tierId2PlayerCountMap[tierConfig.tierId] ?: 0)
                .build()
        }
    }

    /*
     功能：根据捕鱼弹药商店配置表组装已启用商品货架列表。
     */
    fun buildShopPackList(): List<FishShopPackInfo> {
        return FishConfigModule.enabledShopList.map { packConfig ->
            FishShopPackInfo.newBuilder()
                .setPackId(packConfig.packId)
                .setName(packConfig.name)
                .setCostBeans(packConfig.costBeans)
                .setBullets(packConfig.bullets)
                .setBonusTag(packConfig.bonusTag)
                .setIconKey(packConfig.iconKey)
                .build()
        }
    }
}
