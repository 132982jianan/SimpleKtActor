package game.center.modules.guild.actor

import game.common.actor.Actor

/*
 功能：单个公会 Actor 类型别名，独占维护公会成员、审批申请、职级与公会聊天历史。
 */
typealias GuildActor = Actor<GuildActorId, GuildActorState>
