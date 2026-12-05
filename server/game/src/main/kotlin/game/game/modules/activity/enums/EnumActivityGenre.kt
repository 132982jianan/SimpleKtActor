package game.game.modules.activity.enums

import game.common.xls.EActivityGenre

/** 活动玩法模板枚举，映射配置表 EActivityGenre 与多态存档 @SerialName。 */
enum class EnumActivityGenre(
    val genreId: Int,
    val serialName: String,
) {
    SIGN(EActivityGenre.sign, "sign"),
    TIME_GIFT(EActivityGenre.time_gift, "time_gift");

    companion object {
        private val genreId2EnumMap: Map<Int, EnumActivityGenre> = entries.associateBy { it.genreId }

        fun fromGenreId(genreId: Int): EnumActivityGenre? {
            return genreId2EnumMap[genreId]
        }
    }
}
