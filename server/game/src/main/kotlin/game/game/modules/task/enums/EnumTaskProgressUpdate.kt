package game.game.modules.task.enums

/** 任务进度更新规则；与完成比较分离，累加前先检查 long 溢出。 */
enum class EnumTaskProgressUpdate {
    // 累加：将本次增量加到旧进度，溢出时抛出异常。
    ADD {
        override fun apply(oldProgress: Long, value: Long): Long {
            return Math.addExact(oldProgress, value)
        }
    },

    // 覆盖：直接以本次状态值替换旧进度，允许进度增减。
    REPLACE {
        override fun apply(oldProgress: Long, value: Long): Long {
            return value
        }
    },

    // 保留最大值：取旧进度与新值中的较大值，进度只增不减。
    MAX {
        override fun apply(oldProgress: Long, value: Long): Long {
            return maxOf(oldProgress, value)
        }
    },

    // 保留最小值：取旧进度与新值中的较小值，进度只减不增。
    MIN {
        override fun apply(oldProgress: Long, value: Long): Long {
            return minOf(oldProgress, value)
        }
    };

    abstract fun apply(oldProgress: Long, value: Long): Long
}
