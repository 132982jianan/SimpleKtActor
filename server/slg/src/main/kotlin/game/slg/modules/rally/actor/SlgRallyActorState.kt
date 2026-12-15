package game.slg.modules.rally.actor

import game.common.actor.ActorStateBase
import game.slg.modules.rally.model.SlgRallyMemberEntry
import kotlinx.coroutines.Job

/*
 功能：单次联盟集结的串行仲裁状态。
 */
data class SlgRallyActorState(
    val rallyId: Long,
    val mapId: Int,
    val guildId: Long,
    val guildName: String,
    val leaderPlayerId: Long,
    val leaderName: String,
    val originX: Int,
    val originY: Int,
    val targetObjId: Long,
    val targetTroopId: Long,
    val targetName: String,
    val targetX: Int,
    val targetY: Int,
    val maxTroops: Int,
    val launchTimeMs: Long,
    // 1=集结等待 2=大军行军中 3=已结束/解散
    var state: Int = 1,
    val playerId2MemberMap: MutableMap<Long, SlgRallyMemberEntry> = linkedMapOf(),
    var launchJob: Job? = null,
) : ActorStateBase<SlgRallyActorId>
