package game.common.modules.id.model

import java.util.concurrent.atomic.AtomicLong

class IdGroup(
    val group: Int, //组号（区分不同 ID 域）
    val time: Long = System.currentTimeMillis(), //时间戳（毫秒级）
    val seq: Int = 0,   //序列号起始值
    private val groupBits: Int = 10,
    private val timeBits: Int = 41, //67年
    private val seqBits: Int = 12,
) {
    init {
        require(group in 0 until (1 shl groupBits)) { "节点编号超出 ID 分组范围: $group" }
    }

    private val groupMask get() = (1L shl groupBits) - 1      // 0x3FF (10个1)
    private val groupShift get() = timeBits + seqBits           // 41 + 12 = 53
    private val timeMask get() = (1L shl timeBits) - 1        // 41个1
    private val timeShift get() = seqBits                       // 12
    private val seqMask get() = (1L shl seqBits) - 1          // 0xFFF (12个1)
    private val seqShift get() = 0                              // 0


    /*
    将三个字段"拼接"成一个 64 位初始 ID：
    1. group 经过 mask 截取后左移 53 位 → 放到最高 10 位
    2. time 经过 mask 截取后左移 12 位 → 放到中间 41 位
    3. seq 经过 mask 截取后左移 0 位 → 放到最低 12 位
    4. 三部分通过 or 合并
     */
    private val initId get() = ((group.toLong() and groupMask) shl groupShift) or ((time and timeMask) shl timeShift) or ((seq.toLong() and seqMask) shl seqShift)

    /*
    用 AtomicLong 保证线程安全，每次调用 genId() 就在 initId 基础上自增 1。这意味着：

    - seq 段会自然递增 （因为它在最低位，+1 就是 seq + 1）
    - 当 seq 从 4095 溢出时，会进位到 time 段 → 这其实是一个"退化"行为（真正的 Snowflake 应该在 seq 溢出时等待下一毫秒，而这里是直接进位）
     */
    private val idCounter = AtomicLong(initId)

    fun genId(): Long = idCounter.incrementAndGet()
}