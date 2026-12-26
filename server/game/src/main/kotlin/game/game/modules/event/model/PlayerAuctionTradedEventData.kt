package game.game.modules.event.model

import game.game.modules.player.actor.PlayerActorState

/**
 * 玩家完成拍卖行交易事件（买家购入或卖家售出结算均触发一次），驱动拍卖相关日常/周常任务进度。
 */
data class PlayerAuctionTradedEventData(
    override val playerActorState: PlayerActorState,
    val tradeCount: Int,
    val tradedAtMillis: Long,
) : IPlayerEventData {
    override val eventTimeMillis: Long
        get() = tradedAtMillis
}
