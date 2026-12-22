package game.robot.scenario

import game.proto.ErrorCode
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/*
 * 功能：线程安全的压测指标聚合与格式化报表输出器（在线数、登录 P99 耗时、AOI 帧数与错误分布）。
 */
class StressMetricsReporter {
    private val connectedCount = AtomicInteger(0)
    private val loggedInCount = AtomicInteger(0)
    private val inRoomCount = AtomicInteger(0)
    private val connectFailures = AtomicLong(0L)
    private val mailsClaimed = AtomicLong(0L)
    private val matchesJoined = AtomicLong(0L)
    private val aoiFramesReceived = AtomicLong(0L)
    private val rankSyncReceived = AtomicLong(0L)
    private val movesSent = AtomicLong(0L)
    private val splitsSent = AtomicLong(0L)
    private val ejectsSent = AtomicLong(0L)
    private val gamesFinished = AtomicLong(0L)
    private val loginLatenciesMs = ConcurrentLinkedQueue<Long>()
    private val errorCode2CountMap = ConcurrentHashMap<Int, AtomicLong>()

    fun onConnected() {
        connectedCount.incrementAndGet()
    }

    fun onDisconnected(wasLoggedIn: Boolean, wasInRoom: Boolean) {
        connectedCount.decrementAndGet()
        if (wasLoggedIn) {
            loggedInCount.decrementAndGet()
        }
        if (wasInRoom) {
            inRoomCount.decrementAndGet()
        }
    }

    fun onConnectFailure() {
        connectFailures.incrementAndGet()
    }

    fun onLoginSuccess(latencyMs: Long) {
        loggedInCount.incrementAndGet()
        loginLatenciesMs.add(latencyMs)
    }

    fun onEnterRoom() {
        inRoomCount.incrementAndGet()
        matchesJoined.incrementAndGet()
    }

    fun onLeaveRoom() {
        inRoomCount.decrementAndGet()
    }

    fun onMailClaimed(count: Int) {
        mailsClaimed.addAndGet(count.toLong())
    }

    fun onAoiFrame() {
        aoiFramesReceived.incrementAndGet()
    }

    fun onRankSync() {
        rankSyncReceived.incrementAndGet()
    }

    fun onMoveSent() {
        movesSent.incrementAndGet()
    }

    fun onSplitSent() {
        splitsSent.incrementAndGet()
    }

    fun onEjectSent() {
        ejectsSent.incrementAndGet()
    }

    fun onGameFinished() {
        gamesFinished.incrementAndGet()
    }

    fun recordError(errorCode: ErrorCode) {
        if (errorCode == ErrorCode.ErrOk) {
            return
        }
        errorCode2CountMap.computeIfAbsent(errorCode.number) { AtomicLong(0L) }.incrementAndGet()
    }

    /*
     * 功能：生成当前时间片的结构化压测统计摘要字符串。
     */
    fun formatSummary(tag: String): String {
        val sortedLatencies = loginLatenciesMs.toList().sorted()
        val p50 = percentile(sortedLatencies, 0.50)
        val p95 = percentile(sortedLatencies, 0.95)
        val p99 = percentile(sortedLatencies, 0.99)
        val errorSummary = if (errorCode2CountMap.isEmpty()) {
            "无"
        } else {
            errorCode2CountMap.entries
                .sortedBy { it.key }
                .joinToString(", ") { (errorCodeNumber, count) ->
                    val errorName = ErrorCode.forNumber(errorCodeNumber)?.name ?: "Code#$errorCodeNumber"
                    "$errorName=${count.get()}"
                }
        }
        return buildString {
            append("[$tag] ")
            append("在线=${connectedCount.get()}, 已登录=${loggedInCount.get()}, 房内=${inRoomCount.get()}, ")
            append("连接失败=${connectFailures.get()}, 登录耗时(ms) P50=$p50/P95=$p95/P99=$p99, ")
            append("领邮件=${mailsClaimed.get()}, 入房=${matchesJoined.get()}, 完赛=${gamesFinished.get()}, ")
            append("AOI帧=${aoiFramesReceived.get()}, 榜帧=${rankSyncReceived.get()}, ")
            append("移动=${movesSent.get()}, 分身=${splitsSent.get()}, 吐孢=${ejectsSent.get()}, ")
            append("错误分布=[$errorSummary]")
        }
    }

    private fun percentile(sortedLatencies: List<Long>, ratio: Double): Long {
        if (sortedLatencies.isEmpty()) {
            return 0L
        }
        val index = ((sortedLatencies.size - 1) * ratio).toInt().coerceIn(0, sortedLatencies.lastIndex)
        return sortedLatencies[index]
    }
}
