package game.room.modules.mj.model

import game.proto.MjChiOption

/**
 * 单个玩家在响应窗口中的合法候选操作集合（含多种吃牌组合）。
 */
data class MjClaimOption(
    val seat: Int,
    val canHu: Boolean,
    val canPeng: Boolean,
    val canZhiGang: Boolean,
    val chiOptions: List<Pair<Int, Int>>,
) {
    val hasAnyOption: Boolean
        get() = canHu || canPeng || canZhiGang || chiOptions.isNotEmpty()

    val maxNonHuPriority: Int
        get() = when {
            canZhiGang || canPeng -> 2
            chiOptions.isNotEmpty() -> 1
            else -> 0
        }

    fun toChiOptionProtos(): List<MjChiOption> {
        return chiOptions.map { (tile1, tile2) ->
            MjChiOption.newBuilder()
                .setHandTile1(tile1)
                .setHandTile2(tile2)
                .build()
        }
    }
}
