package game.room.modules.mj.model

import game.common.nacos.NodeId
import game.proto.MjSeatInfo
import game.proto.PlayerBrief

/**
 * 麻将牌桌单座位运行时状态（暗手牌、刚摸牌、副露、牌河、过水不胡标记、在线与托管态）。
 */
data class MjRoomPlayerState(
    val seat: Int,
    var brief: PlayerBrief,
    var gameNodeId: NodeId,
    var online: Boolean = true,
    var trustee: Boolean = false,
    var isDealer: Boolean = false,
    val handCards: MutableList<Int> = ArrayList(14),
    var initialHandCards: List<Int> = emptyList(),
    var drawnTile: Int = -1,
    val melds: MutableList<MjMeldRecord> = ArrayList(4),
    val discards: MutableList<Int> = ArrayList(32),
    var passHuLocked: Boolean = false,
    var drawCount: Int = 0,
    var discardCount: Int = 0,
) {
    val playerId: Long
        get() = brief.playerId

    fun countTile(tile: Int): Int {
        var count = 0
        for (card in handCards) {
            if (card == tile) {
                count += 1
            }
        }
        return count
    }

    fun removeTiles(tilesToRemove: List<Int>): Boolean {
        val backup = handCards.toList()
        for (tile in tilesToRemove) {
            val tileIndex = handCards.indexOf(tile)
            if (tileIndex < 0) {
                handCards.clear()
                handCards.addAll(backup)
                return false
            }
            handCards.removeAt(tileIndex)
        }
        handCards.sort()
        return true
    }

    fun addTile(tile: Int, markAsDrawn: Boolean) {
        handCards.add(tile)
        handCards.sort()
        drawnTile = if (markAsDrawn) {
            tile
        } else {
            -1
        }
    }

    fun toSeatInfoProto(revealAnGang: Boolean): MjSeatInfo {
        return MjSeatInfo.newBuilder()
            .setSeat(seat)
            .setBrief(brief)
            .setHandCount(handCards.size)
            .addAllMelds(melds.map { it.toProto(revealAnGang) })
            .addAllDiscards(discards)
            .setIsDealer(isDealer)
            .setOnline(online)
            .setTrustee(trustee)
            .build()
    }
}
