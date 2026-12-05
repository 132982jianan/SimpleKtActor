package game.room.modules.room.model

import game.common.nacos.NodeId
import game.proto.PieceColor
import game.proto.PlayerBrief
import game.proto.RoomPlayerInfo

/*
 功能：房间内单方玩家运行时状态数据模型，支持断线重连后更新最新 Game 节点。
 */
data class RoomPlayerState(
    var brief: PlayerBrief,
    var gameNodeId: NodeId,
    val color: PieceColor,
    var online: Boolean = true,
) {
    val playerId: Long
        get() = brief.playerId

    /*
     功能：转换为协议层 RoomPlayerInfo 结构。
     */
    fun toProto(): RoomPlayerInfo {
        return RoomPlayerInfo.newBuilder()
            .setBrief(brief.toBuilder().setOnline(online).build())
            .setColor(color)
            .setOnline(online)
            .build()
    }
}
