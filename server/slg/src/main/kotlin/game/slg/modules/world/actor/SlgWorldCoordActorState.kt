package game.slg.modules.world.actor

import game.common.actor.ActorStateBase
import game.common.db.DbSlgMapObj
import game.common.db.model.slg.SlgTilePoint

/*
 功能：SlgWorldCoordActor 单写者权威内存状态（仅允许在 SlgWorldCoordActor 邮箱单线程串行修改，写入后同步不可变快照至只读投影供高频 O(1) 无锁读取）。
 */
data class SlgWorldCoordActorState(
    val mapId: Int,
    var initialized: Boolean = false,
    var shuttingDown: Boolean = false,
    // playerId -> 主城坐标与实体 ID 权威索引
    val playerId2CityObjMap: MutableMap<Long, DbSlgMapObj> = linkedMapOf(),
    // objId -> (regionX, regionY) 静态实体分块路由权威索引
    val objId2RegionPairMap: MutableMap<Long, Pair<Int, Int>> = linkedMapOf(),
    // troopId -> (regionX, regionY) 活跃部队所在分块权威索引
    val troopId2RegionPairMap: MutableMap<Long, Pair<Int, Int>> = linkedMapOf(),
    // playerId -> 当前活跃部队 ID 集合权威索引
    val playerId2TroopIdSetMap: MutableMap<Long, MutableSet<Long>> = linkedMapOf(),
    // 战略据点（王座/关隘/圣坛）权威索引
    val objId2StrategicNodeMap: MutableMap<Long, DbSlgMapObj> = linkedMapOf(),
    // 联盟领地旗帜/要塞中心点权威索引
    val guildId2TerritoryCenterMap: MutableMap<Long, Pair<String, SlgTilePoint>> = linkedMapOf(),
    // 当前在线视口观察者集合权威索引
    val watcherPlayerIdSet: MutableSet<Long> = linkedSetOf(),
) : ActorStateBase<SlgWorldCoordActorId>
