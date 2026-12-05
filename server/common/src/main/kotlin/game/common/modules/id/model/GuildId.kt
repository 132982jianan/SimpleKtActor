package game.common.modules.id.model

/** SLM 公会编号。分区间隔为 2^28，低位预留 8192 个机器人编号。 */
@JvmInline
value class GuildId private constructor(val long: Long) {
    override fun toString(): String = long.toString()

    companion object {
        private const val HEADER = 10_987_654_321L
        private const val SEQ_BITS = 28
        private const val ROBOT_MAX = 8192L
        const val MAX_SEQUENCE = (1L shl SEQ_BITS) - 1 - ROBOT_MAX

        fun create(seq: Long, area: Int): GuildId {
            require(area >= 0) { "公会 ID 分区码不能为负数" }
            require(seq in 1..MAX_SEQUENCE) { "公会序号超出可用号段: $seq" }
            return GuildId((area.toLong() shl SEQ_BITS) + HEADER + seq + ROBOT_MAX)
        }
    }
}
