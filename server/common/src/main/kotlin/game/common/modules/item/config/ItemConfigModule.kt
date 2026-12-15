package game.common.modules.item.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.EItemQuality
import game.common.xls.EItemType
import game.common.xls.ItemConfig
import game.common.xls.Tables

/*
 功能：大厅通用道具背包配置模块（ItemConfig.xlsx），启动与热重载共用同一套加载校验。
 */
object ItemConfigModule : IConfigModule {
    const val ITEM_BEANS = 1
    const val ITEM_FISH_BULLETS = 2
    const val ITEM_SLG_FOOD = 1001
    const val ITEM_SLG_WOOD = 1002
    const val ITEM_SLG_STONE = 1003
    const val ITEM_SLG_GOLD = 1004
    const val MAX_ITEM_STACK = 999_999_999L

    private val validItemTypeSet = setOf(
        EItemType.currency,
        EItemType.bean_chest,
        EItemType.fish_bullet_pack,
        EItemType.ball_mass_boost,
        EItemType.composite_chest,
        EItemType.collectible,
        EItemType.slg_resource,
        EItemType.slg_speedup,
        EItemType.slg_shield,
        EItemType.slg_relocate,
        EItemType.slg_stamina,
        EItemType.slg_migrate,
        EItemType.slg_kvk_teleport,
        EItemType.slg_hero_token,
    )

    private val validQualitySet = setOf(
        EItemQuality.white,
        EItemQuality.green,
        EItemQuality.blue,
        EItemQuality.purple,
        EItemQuality.gold,
    )

    // 道具 ID -> 道具配置
    @Volatile
    var itemId2ItemConfigMap: Map<Int, ItemConfig> = emptyMap()
        private set

    // 按展示顺序排列的道具列表
    @Volatile
    var sortedItemList: List<ItemConfig> = emptyList()
        private set

    override fun loadConfig(tables: Tables) {
        val itemConfigList = tables.tbItemConfig.dataList
        require(itemConfigList.isNotEmpty()) { "道具配置表 ItemConfig 不能为空" }
        require(itemConfigList.map { it.itemId }.distinct().size == itemConfigList.size) {
            "道具配置表存在重复 itemId"
        }

        val itemId2ItemConfigMapTmp = LinkedHashMap<Int, ItemConfig>(itemConfigList.size)
        for (itemConfig in itemConfigList) {
            require(
                itemConfig.itemId > 0 &&
                    itemConfig.name.isNotBlank() &&
                    itemConfig.iconKey.isNotBlank() &&
                    itemConfig.itemType in validItemTypeSet &&
                    itemConfig.quality in validQualitySet &&
                    itemConfig.maxStack in 1L..MAX_ITEM_STACK &&
                    itemConfig.effectParam1 >= 0L &&
                    itemConfig.effectParam2 >= 0L &&
                    itemConfig.bonusItemId >= 0 &&
                    itemConfig.bonusItemCount >= 0L,
            ) {
                "道具配置无效: itemId=${itemConfig.itemId}"
            }
            if (itemConfig.itemType == EItemType.bean_chest) {
                require(itemConfig.effectParam1 > 0L && itemConfig.effectParam2 >= itemConfig.effectParam1) {
                    "豆子宝箱参数无效: itemId=${itemConfig.itemId}"
                }
            }
            if (itemConfig.itemType == EItemType.fish_bullet_pack) {
                require(itemConfig.effectParam1 > 0L) {
                    "捕鱼弹药箱子弹数必须大于 0: itemId=${itemConfig.itemId}"
                }
            }
            if (itemConfig.itemType == EItemType.ball_mass_boost) {
                require(itemConfig.effectParam1 in 1L..500L) {
                    "球球质量加成券加成值非法: itemId=${itemConfig.itemId}"
                }
            }
            itemId2ItemConfigMapTmp[itemConfig.itemId] = itemConfig
        }

        for (itemConfig in itemConfigList) {
            if (itemConfig.bonusItemId > 0) {
                require(itemId2ItemConfigMapTmp.containsKey(itemConfig.bonusItemId) && itemConfig.bonusItemCount > 0L) {
                    "综合宝箱附赠子道具配置非法: itemId=${itemConfig.itemId}, bonusItemId=${itemConfig.bonusItemId}"
                }
            }
        }

        itemId2ItemConfigMap = itemId2ItemConfigMapTmp
        sortedItemList = itemConfigList.sortedWith(compareBy({ it.sortOrder }, { it.itemId }))
    }

    /*
     功能：按道具 ID 获取道具配置。
     */
    fun getItemConfig(itemId: Int): ItemConfig? {
        return itemId2ItemConfigMap[itemId]
    }
}
