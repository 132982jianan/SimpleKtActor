package game.room.modules.fish.model

import game.common.nacos.NodeId
import game.proto.PlayerBrief

/**
 * 捕鱼房间观战玩家状态。
 */
data class FishSpectatorState(
    val playerId: Long,
    var gameNodeId: NodeId,
    var brief: PlayerBrief,
    val joinedAtSceneTimeMs: Long,
)
