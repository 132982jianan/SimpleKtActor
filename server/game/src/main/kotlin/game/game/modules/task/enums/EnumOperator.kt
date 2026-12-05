package game.game.modules.task.enums

/** 任务完成比较运算符：仅比较实际进度与目标，不决定进度如何更新。 */
enum class EnumOperator {
    // 大于等于：实际进度 progress >= 目标 targetNum 时完成。
    GE {
        override fun isFinish(progress: Long, targetNum: Long): Boolean {
            return progress >= targetNum
        }
    },

    // 大于：实际进度 progress > 目标 targetNum 时完成。
    GT {
        override fun isFinish(progress: Long, targetNum: Long): Boolean {
            return progress > targetNum
        }
    },

    // 等于：实际进度 progress == 目标 targetNum 时完成。
    EQ {
        override fun isFinish(progress: Long, targetNum: Long): Boolean {
            return progress == targetNum
        }
    },

    // 小于等于：实际进度 progress <= 目标 targetNum 时完成。
    LE {
        override fun isFinish(progress: Long, targetNum: Long): Boolean {
            return progress <= targetNum
        }
    },

    // 小于：实际进度 progress < 目标 targetNum 时完成。
    LT {
        override fun isFinish(progress: Long, targetNum: Long): Boolean {
            return progress < targetNum
        }
    };

    abstract fun isFinish(progress: Long, targetNum: Long): Boolean
}
