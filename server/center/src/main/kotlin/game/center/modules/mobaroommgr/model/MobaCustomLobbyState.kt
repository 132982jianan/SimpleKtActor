package game.center.modules.mobaroommgr.model

import game.proto.ChatMessage
import game.proto.HeadProfile
import game.proto.MobaAiDifficulty
import game.proto.MobaCustomLobbyInfo
import game.proto.MobaCustomSeatInfo

/**
 * 好友约战备战厅纯内存状态（支持 2~10 人自由切蓝/红阵营、邀在线好友与备战厅聊天）。
 */
class MobaCustomLobbyState(
    val lobbyId: Long,
    var ownerPlayerId: Long,
    var aiDifficulty: MobaAiDifficulty,
) {
    // 席位编号(0~4蓝方，5~9红方) -> 真人席位项
    val seatIndex2EntryMap: MutableMap<Int, MobaCustomSeatEntry> = LinkedHashMap()

    // 备战厅近期聊天缓存
    val chatList: ArrayDeque<ChatMessage> = ArrayDeque()

    fun findSeatByPlayerId(playerId: Long): Int? {
        return seatIndex2EntryMap.entries.firstOrNull { it.value.playerId == playerId }?.key
    }

    fun findFirstEmptySeat(): Int? {
        // 优先交替分配蓝方与红方，便于 2 人开房直接蓝红或自由换边
        for (seatIndex in 0..9) {
            if (!seatIndex2EntryMap.containsKey(seatIndex)) {
                return seatIndex
            }
        }
        return null
    }

    fun toProto(): MobaCustomLobbyInfo {
        val seatProtos = ArrayList<MobaCustomSeatInfo>(10)
        for (seatIndex in 0..9) {
            val team = if (seatIndex < 5) 1 else 2
            val roleSlot = (seatIndex % 5) + 1
            val entry = seatIndex2EntryMap[seatIndex]
            if (entry != null) {
                val head = if (entry.brief.hasHead()) {
                    entry.brief.head
                } else {
                    HeadProfile.newBuilder().setAvatarId(1).setFrameId(1).build()
                }
                seatProtos.add(
                    MobaCustomSeatInfo.newBuilder()
                        .setSeat(seatIndex)
                        .setTeam(team)
                        .setRoleSlot(roleSlot)
                        .setOccupied(true)
                        .setPlayerId(entry.playerId)
                        .setNickname(entry.brief.nickname)
                        .setHead(head)
                        .setIsOwner(entry.playerId == ownerPlayerId)
                        .build(),
                )
            } else {
                seatProtos.add(
                    MobaCustomSeatInfo.newBuilder()
                        .setSeat(seatIndex)
                        .setTeam(team)
                        .setRoleSlot(roleSlot)
                        .setOccupied(false)
                        .build(),
                )
            }
        }
        return MobaCustomLobbyInfo.newBuilder()
            .setLobbyId(lobbyId)
            .setOwnerPlayerId(ownerPlayerId)
            .setAiDifficulty(aiDifficulty)
            .addAllSeats(seatProtos)
            .addAllChats(chatList)
            .build()
    }
}
