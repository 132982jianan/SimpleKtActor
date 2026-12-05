package game.common.modules.id.model

@JvmInline
value class PlayerId(val long: Long) {
    companion object {
        const val HEADER = 10_123_456_789L
        const val ROBOT_MAX = 26_000
        const val SEQ_BITS = 28
        const val SEQ_MASK = (1L shl SEQ_BITS) - 1

        fun genPlayerId(seq: Long, area: Int): PlayerId {
            require(area >= 0 && seq in 1..(SEQ_MASK - ROBOT_MAX))
            return PlayerId(HEADER + (area.toLong() shl SEQ_BITS) + ROBOT_MAX + seq)
        }
    }
}
