package game.center.modules.mail.actor

import game.common.actor.ActorStateBase
import game.common.db.DbGlobalMail
import kotlinx.coroutines.Job

/*
 功能：全局邮件管理器单例 Actor 运行时状态，缓存有效全服邮件模板与定时过期清理任务。
 */
class MailManagerActorState(
    val globalMailId2DocMap: LinkedHashMap<Long, DbGlobalMail> = linkedMapOf(),
    var initialized: Boolean = false,
    var cleanTimerJob: Job? = null,
) : ActorStateBase<MailManagerActorId>
