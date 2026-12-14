package game.game.modules.player.actor

import game.common.actor.Actor

/*
 功能：玩家业务 Actor 类型别名，独占玩家内存状态并串行处理协议、定时存盘与跨节点结算回调。
 */
typealias PlayerActor = Actor<PlayerActorId, PlayerActorState>
