package game.center.modules.gomokuroommgr.actor

import game.common.actor.Actor

/*
 功能：五子棋房间路由管理单例 Actor 类型别名，维护玩家与五子棋房间映射关系。
 */
typealias GomokuRoomMgrActor = Actor<GomokuRoomMgrActorId, GomokuRoomMgrActorState>
