package game.room.modules.ddz.model

import game.common.nacos.NodeId
import game.proto.DdzLastActionKind
import game.proto.DdzSeatInfo
import game.proto.DdzSeatLastAction
import game.proto.PlayerBrief

/**
 * 斗地主牌桌内单个座位的纯内存玩家状态。
 */
class DdzRoomPlayerState(
    val seat: Int,
    var brief: PlayerBrief,
    var gameNodeId: NodeId,
    var online: Boolean = true,
    var trustee: Boolean = false,
    var bidScore: Int = -1,
    var isLandlord: Boolean = false,
    var playCount: Int = 0,
    val handCards: MutableList<Int> = mutableListOf(),
    var initialHandCards: List<Int> = emptyList(),
    var lastActionKind: DdzLastActionKind = DdzLastActionKind.DdzActionNone,
    var lastActionBidScore: Int = 0,
    var lastActionPlay: DdzPlayPattern? = null,
) {
    val playerId: Long
        get() = brief.playerId

    fun resetForNewDeal(dealtCards: List<Int>) {
        bidScore = -1
        isLandlord = false
        playCount = 0
        handCards.clear()
        handCards.addAll(dealtCards)
        initialHandCards = dealtCards.toList()
        lastActionKind = DdzLastActionKind.DdzActionNone
        lastActionBidScore = 0
        lastActionPlay = null
    }

    fun toSeatInfoProto(): DdzSeatInfo {
        return DdzSeatInfo.newBuilder()
            .setSeat(seat)
            .setBrief(brief.toBuilder().setOnline(online).build())
            .setCardCount(handCards.size)
            .setBidScore(bidScore)
            .setIsLandlord(isLandlord)
            .setOnline(online)
            .setTrustee(trustee)
            .build()
    }

    fun toSeatLastActionProto(): DdzSeatLastAction {
        val builder = DdzSeatLastAction.newBuilder()
            .setSeat(seat)
            .setKind(lastActionKind)
            .setBidScore(lastActionBidScore)
        val play = lastActionPlay
        if (play != null) {
            builder.setPlay(play.toProto())
        }
        return builder.build()
    }
}
