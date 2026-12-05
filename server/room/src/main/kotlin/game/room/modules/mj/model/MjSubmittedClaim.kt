package game.room.modules.mj.model

import game.proto.MjClaimWindowKind

/**
 * 并发响应窗口中单个玩家已提交的表态动作。
 */
data class MjSubmittedClaim(
    val seat: Int,
    val actionType: Int,
    val handTile1: Int = -1,
    val handTile2: Int = -1,
    val autoTrustee: Boolean = false,
) {
    companion object {
        const val ACTION_PASS = 0
        const val ACTION_CHI = 1
        const val ACTION_PENG = 2
        const val ACTION_ZHI_GANG = 3
        const val ACTION_HU = 4
    }

    val priority: Int
        get() = when (actionType) {
            ACTION_HU -> 3
            ACTION_ZHI_GANG, ACTION_PENG -> 2
            ACTION_CHI -> 1
            else -> 0
        }
}
