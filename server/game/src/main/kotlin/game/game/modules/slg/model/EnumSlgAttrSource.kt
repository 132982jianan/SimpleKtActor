package game.game.modules.slg.model

/**
 * SLG 六大属性来源枚举（参考 AgeOfSea AbsAttributeTable 分来源聚合）。
 */
enum class EnumSlgAttrSource(val code: Int) {
    BUILDING(1),
    TECH(2),
    HERO(3),
    ALLIANCE_TECH(4),
    ITEM_BUFF(5),
    KINGDOM_BUFF(6),
}
