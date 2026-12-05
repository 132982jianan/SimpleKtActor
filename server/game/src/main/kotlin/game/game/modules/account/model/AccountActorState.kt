package game.game.modules.account.model

import game.common.actor.ActorStateBase
import game.common.db.DbAccount

/*
 功能：AccountActor 运行时状态数据模型。
 */
data class AccountActorState(
    var dbAccount: DbAccount,
    val sessionId: Long,
    var playerId: Long? = null,
) : ActorStateBase<AccountActorId>
