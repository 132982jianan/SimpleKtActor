package game.room.modules.ddz.model

import game.proto.DdzCardPlay
import game.proto.DdzPatternType

/**
 * 斗地主单手合法牌型识别结果。
 */
data class DdzPlayPattern(
    val patternType: DdzPatternType,
    val mainRank: Int,
    val chainLength: Int,
    val cards: List<Int>,
) {
    fun toProto(): DdzCardPlay {
        return DdzCardPlay.newBuilder()
            .setPatternType(patternType)
            .setMainRank(mainRank)
            .setChainLength(chainLength)
            .addAllCards(cards)
            .build()
    }
}
