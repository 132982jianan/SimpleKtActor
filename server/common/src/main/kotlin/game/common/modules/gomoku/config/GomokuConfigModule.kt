package game.common.modules.gomoku.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.Tables

/** 经典五子棋棋盘尺寸、匹配入场费与对局结算规则配置。 */
object GomokuConfigModule : IConfigModule {
    // 五子棋棋盘边长
    @Volatile
    var boardSize: Int = 0
        private set

    // 快速匹配入场费（豆子）
    @Volatile
    var matchEntryFee: Long = 0L
        private set

    // 对局获胜底池奖励（豆子）
    @Volatile
    var winRewardBeans: Long = 0L
        private set

    // 对局和棋双方退还（豆子）
    @Volatile
    var drawRefundBeans: Long = 0L
        private set

    // 对局获胜积分变动
    @Volatile
    var scoreWinDelta: Int = 0
        private set

    // 对局失败积分变动
    @Volatile
    var scoreLoseDelta: Int = 0
        private set

    // 对局和棋积分变动
    @Volatile
    var scoreDrawDelta: Int = 0
        private set

    // 认输或协议和棋计入任务所需的每方最少落子数
    @Volatile
    var taskMinMovesPerPlayer: Int = 0
        private set

    override fun loadConfig(tables: Tables) {
        val globalConfig = tables.tbGlobalConfig.data()
        val boardSizeTmp = globalConfig.boardSize
        val matchEntryFeeTmp = globalConfig.matchEntryFee
        val winRewardBeansTmp = globalConfig.winRewardBeans
        val drawRefundBeansTmp = globalConfig.drawRefundBeans
        val scoreWinDeltaTmp = globalConfig.scoreWinDelta
        val scoreLoseDeltaTmp = globalConfig.scoreLoseDelta
        val scoreDrawDeltaTmp = globalConfig.scoreDrawDelta
        require(boardSizeTmp > 0) { "棋盘边长必须大于零" }
        require(matchEntryFeeTmp >= 0) { "匹配入场费不能为负" }
        require(globalConfig.taskMinMovesPerPlayer in 0..112) { "有效对局的每方落子数超出棋盘范围" }
        boardSize = boardSizeTmp
        taskMinMovesPerPlayer = globalConfig.taskMinMovesPerPlayer
        matchEntryFee = matchEntryFeeTmp
        winRewardBeans = winRewardBeansTmp
        drawRefundBeans = drawRefundBeansTmp
        scoreWinDelta = scoreWinDeltaTmp
        scoreLoseDelta = scoreLoseDeltaTmp
        scoreDrawDelta = scoreDrawDeltaTmp
    }
}
