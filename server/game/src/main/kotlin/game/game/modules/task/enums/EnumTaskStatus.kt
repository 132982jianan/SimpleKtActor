package game.game.modules.task.enums

/** 单条任务运行时状态枚举。 */
enum class EnumTaskStatus(val value: Int) {
    // 进行中
    IN_PROGRESS(1),

    // 已完成待领取
    CLAIMABLE(2),

    // 已领取奖励
    DONE(3);

    companion object {
        private val value2StatusMap: Map<Int, EnumTaskStatus> = entries.associateBy { it.value }

        fun fromValue(statusValue: Int): EnumTaskStatus? {
            return value2StatusMap[statusValue]
        }
    }
}
