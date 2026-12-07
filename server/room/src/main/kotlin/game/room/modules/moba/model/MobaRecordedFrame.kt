package game.room.modules.moba.model

import game.proto.MobaFrameCmd
import game.proto.MobaFrameData

/**
 * 稀疏存储的单帧非空指令记录（空帧不进入历史集合，追帧与回放时自动视为无操作帧）。
 */
data class MobaRecordedFrame(
    val frameIndex: Int,
    val cmds: List<MobaFrameCmd>,
) {
    fun toProto(): MobaFrameData {
        return MobaFrameData.newBuilder()
            .setFrameIndex(frameIndex)
            .addAllCmds(cmds)
            .build()
    }
}
