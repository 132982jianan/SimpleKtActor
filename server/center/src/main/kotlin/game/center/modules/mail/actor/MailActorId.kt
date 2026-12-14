package game.center.modules.mail.actor

import game.common.actor.ActorIdBase

/*
 功能：单玩家个人邮箱 Actor 唯一标识。
 */
data class MailActorId(
    val playerId: Long,
) : ActorIdBase
