package game.center.modules.guild.actor

import game.common.actor.Actor

/*
 功能：全局公会管理器单例 Actor 类型别名，串行仲裁公会创建、重名校验与原子入会。
 */
typealias GuildManagerActor = Actor<GuildManagerActorId, GuildManagerActorState>
