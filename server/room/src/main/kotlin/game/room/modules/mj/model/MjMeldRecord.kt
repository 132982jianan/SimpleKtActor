package game.room.modules.mj.model

import game.proto.MjMeld
import game.proto.MjMeldType

/**
 * 经典大众麻将单个副露记录（吃/碰/直杠/补杠/暗杠）。
 */
data class MjMeldRecord(
    val meldType: MjMeldType,
    val targetTile: Int,
    val tiles: List<Int>,
    val fromSeat: Int,
) {
    fun toProto(revealAnGang: Boolean): MjMeld {
        val builder = MjMeld.newBuilder()
            .setMeldType(meldType)
            .setFromSeat(fromSeat)
        if (meldType == MjMeldType.MjMeldAnGang && !revealAnGang) {
            builder.setTargetTile(-1)
        } else {
            builder.setTargetTile(targetTile)
            builder.addAllTiles(tiles)
        }
        return builder.build()
    }
}
