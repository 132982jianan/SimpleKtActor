package game.common.modules.ball.model

/**
 * 球球大作战单条名次区间奖励解析模型（由 BallConfigModule 从 BallTierConfig.rankRewards 解析缓存）。
 */
data class BallRankRewardRule(
    val minRank: Int,
    val maxRank: Int,
    val rewardBeans: Long,
    val scoreDelta: Int,
    val rewardItemId: Int,
    val rewardItemCount: Long,
)
