package game.slg.modules.battle

import game.common.actor.ActorManagerService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.SlgBattleCommandAsk
import game.rpc.proto.SlgBattleJoinAsk
import game.rpc.proto.SlgBattleShutdownAsk
import game.rpc.proto.SlgBattleTickAsk
import game.slg.modules.battle.actor.SlgBattleActor
import game.slg.modules.battle.actor.SlgBattleActorId
import game.slg.modules.battle.manager.SlgBattleTickManager
import game.slg.modules.battle.model.SlgBattleUnit
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/*
 功能：SLG 实时战斗域对外唯一门面服务，封装战斗创建、动态加入、战中操控、双频节拍与停服休战。
 */
class SlgBattleService : IService {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    private val battleTickManager: SlgBattleTickManager
        get() = SingletonFactory.getInst(SlgBattleTickManager::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    /*
     功能：返回当前本节点活跃进行中的大地图实时战斗场次。
     */
    fun getActiveBattleCount(): Int {
        return battleTickManager.getActiveBattleCount()
    }

    /*
     功能：创建并启动一场大地图持续实时战斗。
     */
    suspend fun startBattle(
        battleId: Long,
        mapId: Int,
        regionX: Int,
        regionY: Int,
        battleKind: Int,
        targetObjId: Long,
        centerX: Int,
        centerY: Int,
        initialUnits: List<SlgBattleUnit>,
    ) {
        // 1. 透传战场上下文与初始参战单位，委托战斗节拍管理器启动战斗 Actor
        battleTickManager.startBattle(
            battleId = battleId,
            mapId = mapId,
            regionX = regionX,
            regionY = regionY,
            battleKind = battleKind,
            targetObjId = targetObjId,
            centerX = centerX,
            centerY = centerY,
            initialUnits = initialUnits,
        )
    }

    /*
     功能：将一支新部队异步投递加入指定进行中的战斗（多队围殴/盟友增援）。
     */
    fun postJoinBattle(battleId: Long, unit: SlgBattleUnit) {
        actorManagerService.postProto(
            SlgBattleActorId(battleId),
            SlgBattleJoinAsk.newBuilder()
                .setBattleId(battleId)
                .setSide(unit.side)
                .setUnitJson(json.encodeToString(unit))
                .build(),
        )
    }

    /*
     功能：向进行中的战斗投递玩家实时操控指令（切换集火/风筝拉扯/脱战撤军）。
     */
    fun postBattleCommand(
        battleId: Long,
        unitEntityId: Long,
        commandType: Int,
        targetEntityId: Long = 0L,
        moveX100: Int = 0,
        moveY100: Int = 0,
    ) {
        // 1. 组装战中操控指令并异步投递至目标战斗 Actor 邮箱
        actorManagerService.postProto(
            SlgBattleActorId(battleId),
            SlgBattleCommandAsk.newBuilder()
                .setBattleId(battleId)
                .setUnitEntityId(unitEntityId)
                .setCommandType(commandType)
                .setTargetEntityId(targetEntityId)
                .setMoveX100(moveX100)
                .setMoveY100(moveY100)
                .build(),
        )
    }

    /*
     功能：处理 SlgBattleActor 内部 500ms 双频节拍。
     */
    suspend fun handleBattleTick(slgBattleActor: SlgBattleActor, slgBattleTickAsk: SlgBattleTickAsk) {
        battleTickManager.handleTick(slgBattleActor, slgBattleTickAsk)
    }

    /*
     功能：处理新单位动态入战请求。
     */
    fun handleBattleJoin(slgBattleActor: SlgBattleActor, slgBattleJoinAsk: SlgBattleJoinAsk) {
        battleTickManager.handleJoin(slgBattleActor, slgBattleJoinAsk)
    }

    /*
     功能：处理战中实时操控请求。
     */
    fun handleBattleCommand(slgBattleActor: SlgBattleActor, slgBattleCommandAsk: SlgBattleCommandAsk) {
        battleTickManager.handleCommand(slgBattleActor, slgBattleCommandAsk)
    }

    /*
     功能：处理单场战斗停服休战请求。
     */
    suspend fun handleBattleShutdown(slgBattleActor: SlgBattleActor, slgBattleShutdownAsk: SlgBattleShutdownAsk) {
        battleTickManager.handleShutdown(slgBattleActor, slgBattleShutdownAsk)
    }

    /*
     功能：停服时通知所有活跃 SlgBattleActor 执行安全休战并回写残兵。
     */
    suspend fun callAllBattleActorsShutdown(reason: String) {
        battleTickManager.callAllBattleActorsShutdown(reason)
    }
}
