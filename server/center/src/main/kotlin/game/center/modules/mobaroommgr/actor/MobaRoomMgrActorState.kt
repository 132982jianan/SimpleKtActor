package game.center.modules.mobaroommgr.actor
import game.center.modules.mobaroommgr.model.MobaCustomLobbyState
import game.center.modules.mobaroommgr.model.MobaRoomRouteInfo
import game.common.actor.ActorStateBase

/**
 * Center MobaRoomMgrActor 内存状态：统一维护进行中的 MOBA 对局路由与好友约战备战厅索引。
 */
class MobaRoomMgrActorState : ActorStateBase<MobaRoomMgrActorId> {
    val activeRoomId2RouteMap: MutableMap<Long, MobaRoomRouteInfo> = LinkedHashMap()
    val playerId2ActiveRoomIdMap: MutableMap<Long, Long> = LinkedHashMap()

    val customLobbyId2StateMap: MutableMap<Long, MobaCustomLobbyState> = LinkedHashMap()
    val playerId2CustomLobbyIdMap: MutableMap<Long, Long> = LinkedHashMap()
}
