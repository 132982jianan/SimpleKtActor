package game.slg.modules.world.actor

import game.common.actor.ActorStateBase
import game.common.db.DbSlgMapObj
import game.common.db.model.slg.SlgTilePoint

/*
 功能：SlgWorldCoordActor 内存全局路由索引状态（仅存轻量索引，不含高频地块/AOI/战斗循环）。
 */
data class SlgWorldCoordActorState(
    val mapId: Int,
    var initialized: Boolean = false,
    var shuttingDown: Boolean = false,
    // playerId -> 主城坐标与实体 ID 索引
    val playerId2CityObjMap: MutableMap<Long, DbSlgMapObj> = linkedMapOf(),
    // objId -> (regionX, regionY) 静态实体分块路由索引
    val objId2RegionPairMap: MutableMap<Long, Pair<Int, Int>> = linkedMapOf(),
    // troopId -> (regionX, regionY) 活跃部队所在分块路由索引（供中途改道/加速/撤军精准寻址）
    val troopId2RegionPairMap: MutableMap<Long, Pair<Int, Int>> = linkedMapOf(),
    // playerId -> 当前活跃部队 ID 集合
    val playerId2TroopIdSetMap: MutableMap<Long, MutableSet<Long>> = linkedMapOf(),
    // 战略据点（王座/关隘/圣坛）索引
    val objId2StrategicNodeMap: MutableMap<Long, DbSlgMapObj> = linkedMapOf(),
    // 联盟领地旗帜/要塞中心点（用于远景战略沙盘宏观摘要）
    val guildId2TerritoryCenterMap: MutableMap<Long, Pair<String, SlgTilePoint>> = linkedMapOf(),
    // 活跃集结 ID -> 联盟 ID 索引
    val rallyId2GuildIdMap: MutableMap<Long, Long> = linkedMapOf(),
    // 当前玩家远景视口订阅（playerId -> gameNodeId）
    val macroWatcherId2GameNodeIdMap: MutableMap<Long, Int> = linkedMapOf(),
) : ActorStateBase<SlgWorldCoordActorId>
