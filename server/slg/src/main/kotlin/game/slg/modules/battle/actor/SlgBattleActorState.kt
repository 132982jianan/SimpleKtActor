package game.slg.modules.battle.actor

import game.common.actor.ActorStateBase
import game.slg.modules.battle.model.SlgBattleUnit
import kotlinx.coroutines.Job

/*
 功能：单场大地图持续实时战斗的权威状态。
 */
data class SlgBattleActorState(
    val battleId: Long,
    val mapId: Int,
    val regionX: Int,
    val regionY: Int,
    // 1=PVE打野 2=野外PVP/抢矿 3=攻城战 4=据点/关隘/王座战
    val battleKind: Int,
    val targetObjId: Long = 0L,
    val centerX: Int,
    val centerY: Int,
    val unitId2UnitMap: MutableMap<Long, SlgBattleUnit> = linkedMapOf(),
    val battleLogs: MutableList<String> = mutableListOf(),
    var subTickCount: Long = 0L,
    var round: Int = 0,
    var finished: Boolean = false,
    var tickJob: Job? = null,
) : ActorStateBase<SlgBattleActorId>
