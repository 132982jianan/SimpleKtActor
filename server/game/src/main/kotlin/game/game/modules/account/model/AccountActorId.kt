package game.game.modules.account.model

import game.common.actor.ActorIdBase

/*
 功能：AccountActor 唯一标识数据模型。
 */
data class AccountActorId(
    val accountId: String,
) : ActorIdBase
