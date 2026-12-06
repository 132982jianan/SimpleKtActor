package game.room.modules.gomoku.model

import game.common.nacos.NodeId
import game.proto.GomokuPieceColor
import game.proto.GomokuRoomPlayerInfo
import game.proto.PlayerBrief

/*
 功能：五子棋房间内单方玩家运行时状态数据模型，支持断线重连后更新最新 Game 节点。
 */
data class GomokuRoomPlayerState(
    var brief: PlayerBrief,
    var gameNodeId: NodeId,
    val color: GomokuPieceColor,
    var online: Boolean = true,
) {
    val playerId: Long
        get() = brief.playerId

    /*
     功能：转换为协议层 GomokuRoomPlayerInfo 结构。
     */
    fun toProto(): GomokuRoomPlayerInfo {
        return GomokuRoomPlayerInfo.newBuilder()
            .setBrief(brief.toBuilder().setOnline(online).build())
            .setColor(color)
            .setOnline(online)
            .build()
    }
}
