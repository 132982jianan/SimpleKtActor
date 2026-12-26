package game.game.modules.event.model

import game.game.modules.player.actor.PlayerActorState

/** Center 确认送出的实际份数，同一次一键送礼只发布一次。 */
data class PlayerSentGiftsEventData(
    override val playerActorState: PlayerActorState,
    val sentCount: Int,
    val sentAtMillis: Long,
) : IPlayerEventData {
    override val eventTimeMillis: Long
        get() = sentAtMillis
}
