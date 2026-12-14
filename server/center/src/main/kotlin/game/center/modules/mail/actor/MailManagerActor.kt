package game.center.modules.mail.actor

import game.common.actor.Actor

/*
 功能：全局邮件管理器单例 Actor 类型别名，维护全服邮件模板池、过期清理与按玩家路由投递。
 */
typealias MailManagerActor = Actor<MailManagerActorId, MailManagerActorState>
