package game.center.modules.mail.actor

import game.common.actor.ActorStateBase
import game.common.db.DbMail
import kotlinx.coroutines.Job

/*
 功能：单玩家个人邮箱 Actor 运行时状态，支持按需懒加载与空闲自动卸载。
 */
class MailActorState(
    val playerId: Long,
    val mailId2DocMap: LinkedHashMap<Long, DbMail> = linkedMapOf(),
    var loaded: Boolean = false,
    var lastActiveAtMs: Long = 0L,
    var idleTimerJob: Job? = null,
) : ActorStateBase<MailActorId>
