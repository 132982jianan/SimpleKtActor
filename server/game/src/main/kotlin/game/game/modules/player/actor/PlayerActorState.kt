package game.game.modules.player.actor

import game.common.actor.ActorStateBase
import game.common.db.DbPlayer
import game.common.nacos.NodeId
import game.proto.GameType

/*
 功能：PlayerActor 运行时状态封装，持有持久化主档、当前连接及跨玩法匹配和房间状态。
 */
class PlayerActorState(
    var dbPlayer: DbPlayer,
    var sessionId: Long,
    var matchingGameType: GameType = GameType.GameUnknown,
    var matchingTierId: Int = 0,
    var activeGameType: GameType = GameType.GameUnknown,
    var roomId: Long? = null,
    var roomNodeId: NodeId? = null,
    var fishSeat: Int = -1,
    var fishEscrowBullets: Long = 0L,
    var slgMigrating: Boolean = false,
) : ActorStateBase<PlayerActorId> {
    val playerId: Long
        get() = dbPlayer._id

    val isInAnyMatchQueue: Boolean
        get() = matchingGameType != GameType.GameUnknown

    private var lastSavedPlayer: DbPlayer? = null
    var nextMinuteHeartbeatMillis: Long = 0L

    /*
     功能：仅在主档与上次成功存盘的快照不同时执行写入。
     */
    suspend fun saveIfChanged(persist: suspend (DbPlayer) -> Boolean) {
        if (dbPlayer != lastSavedPlayer) {
            saveProfile(persist)
        }
    }

    /*
     功能：写入当前主档。只有数据库确认成功后才更新已保存的快照。
     */
    suspend fun saveProfile(persist: suspend (DbPlayer) -> Boolean) {
        val snapshot = dbPlayer
        check(persist(snapshot)) { "玩家档案未确认写入：playerId=${snapshot._id}" }
        lastSavedPlayer = snapshot
    }
}
