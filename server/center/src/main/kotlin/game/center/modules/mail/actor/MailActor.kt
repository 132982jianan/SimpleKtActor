package game.center.modules.mail.actor

import game.common.actor.Actor

/*
 功能：单玩家个人邮箱 Actor 类型别名，按 playerId 串行仲裁收件箱读写、全服合并、100封上限淘汰与防重领奖。
 */
typealias MailActor = Actor<MailActorId, MailActorState>
