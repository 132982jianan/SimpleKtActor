package game.game.modules.slg.manager

import game.common.context.NodeContext
import game.common.db.DbPlayer
import game.common.modules.item.config.ItemConfigModule
import game.common.modules.slg.config.SlgBuildingConfigModule
import game.common.modules.slg.config.SlgConfigModule
import game.common.modules.slg.config.SlgMapConfigModule
import game.common.mongo.Db
import game.common.nacos.NacosServiceDiscovery
import game.common.nacos.NodeId
import game.common.nacos.NodeKind
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.game.modules.item.ItemService
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
import game.game.modules.player.actor.PlayerActorState
import game.game.modules.rank.RankService
import game.proto.ErrorCode
import game.proto.SlgCityRelocateReq
import game.proto.SlgCityRelocateResp
import game.proto.SlgCityUpdatePush
import game.proto.SlgGuildFlagBuildReq
import game.proto.SlgGuildFlagBuildResp
import game.proto.SlgGuildHelpClickReq
import game.proto.SlgGuildHelpClickResp
import game.proto.SlgGuildHelpListResp
import game.proto.SlgGuildTechDonateReq
import game.proto.SlgGuildTechDonateResp
import game.proto.SlgMapObjType
import game.proto.SlgMapSearchReq
import game.proto.SlgMapSearchResp
import game.proto.SlgMarchCreateReq
import game.proto.SlgMarchCreateResp
import game.proto.SlgMarchRecallReq
import game.proto.SlgMarchRecallResp
import game.proto.SlgMarchRedirectReq
import game.proto.SlgMarchRedirectResp
import game.proto.SlgMarchSpeedupReq
import game.proto.SlgMarchSpeedupResp
import game.proto.SlgMarchType
import game.proto.SlgObjDetailReq
import game.proto.SlgObjDetailResp
import game.proto.SlgRallyCreateReq
import game.proto.SlgRallyCreateResp
import game.proto.SlgRallyJoinReq
import game.proto.SlgRallyJoinResp
import game.proto.SlgRallyListResp
import game.proto.SlgScoutReq
import game.proto.SlgScoutResp
import game.proto.SlgViewportSubscribeReq
import game.proto.SlgViewportSubscribeResp
import game.proto.SlgWonderInfoReq
import game.proto.SlgWonderInfoResp
import game.rpc.proto.CenterSlgGuildHelpOpAsk
import game.rpc.proto.CenterSlgGuildTechDonateAsk
import game.rpc.proto.CenterSlgResolveMapNodeAsk
import game.rpc.proto.GameSlgBattleSettleAnswer
import game.rpc.proto.GameSlgBattleSettleAsk
import game.rpc.proto.GameSlgCityPlunderedAnswer
import game.rpc.proto.GameSlgCityPlunderedAsk
import game.rpc.proto.GameSlgTroopReturnAnswer
import game.rpc.proto.GameSlgTroopReturnAsk
import game.rpc.proto.SlgBuildGuildFlagAsk
import game.rpc.proto.SlgCheckPlayerBusyAsk
import game.rpc.proto.SlgCreateMarchAsk
import game.rpc.proto.SlgCreateRallyAsk
import game.rpc.proto.SlgCreateScoutAsk
import game.rpc.proto.SlgGetObjDetailAsk
import game.rpc.proto.SlgGetWonderInfoAsk
import game.rpc.proto.SlgHeroBattleProto
import game.rpc.proto.SlgJoinRallyAsk
import game.rpc.proto.SlgListRalliesAsk
import game.rpc.proto.SlgRecallMarchAsk
import game.rpc.proto.SlgRedirectMarchAsk
import game.rpc.proto.SlgRelocateCityAsk
import game.rpc.proto.SlgSearchMapObjAsk
import game.rpc.proto.SlgSpawnCityAsk
import game.rpc.proto.SlgSpeedupMarchAsk
import game.rpc.proto.SlgSubscribeViewportAsk
import game.rpc.proto.SlgSyncCityStateAsk
import game.rpc.proto.SlgUnsubscribeViewportAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：Game 侧大地图代理与串行资产预扣管理器，负责解析 mapId -> slgNodeId、幂等建城自愈、出征预扣与失败回滚、联盟战争协同及 slg 回城/战损/掠夺回调处理。
 */
object SlgMapProxyManager : IService {
    private val itemService: ItemService
        get() = SingletonFactory.getInst(ItemService::class.java)

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private val rankService: RankService
        get() = SingletonFactory.getInst(RankService::class.java)

    private val slgCityManager: SlgCityManager
        get() = SingletonFactory.getInst(SlgCityManager::class.java)

    private val slgHeroManager: SlgHeroManager
        get() = SingletonFactory.getInst(SlgHeroManager::class.java)

    private val slgAttrTableManager: SlgAttrTableManager
        get() = SingletonFactory.getInst(SlgAttrTableManager::class.java)

    private val logger = KotlinLogging.logger {}

    /*
     功能：解析指定 mapId 对应的 NodeKind.slg 节点 ID（优先查询 Center 权威路由表，兜底按节点编号直连）。
     */
    suspend fun resolveSlgNodeId(mapId: Int): NodeId? {
        // 1. 优先查询 Center 权威地图路由表解析目标 SLG 节点
        val centerSlgResolveMapNodeAnswer = Cluster.callCenter { stub ->
            stub.slgResolveMapNode(
                CenterSlgResolveMapNodeAsk.newBuilder()
                    .setMapId(mapId)
                    .build(),
            )
        }
        if (centerSlgResolveMapNodeAnswer != null && centerSlgResolveMapNodeAnswer.found && centerSlgResolveMapNodeAnswer.slgNodeId > 0) {
            return NodeId(centerSlgResolveMapNodeAnswer.slgNodeId)
        }
        // 2. 路由未命中时从 Nacos 存活 SLG 节点中按 mapId 直连或兜底选取最大编号节点
        val allSlgNodes = NacosServiceDiscovery.getNodes(NodeKind.slg)
        if (allSlgNodes.isEmpty()) {
            return null
        }
        // 常规服默认 mapId == nodeId，跨服 KvK 地图 10001 默认路由到编号最大的 slg 节点
        val directNode = allSlgNodes[NodeId(mapId)]
        if (directNode != null) {
            return directNode.nodeId
        }
        return allSlgNodes.keys.maxByOrNull { it.id }
    }

    /*
     功能：确保玩家在当前所属大地图拥有主城（含永久迁服孤儿城 slgCityObjId==0 登录自愈与新角首登建城）。
     */
    suspend fun ensureCitySpawned(playerActorState: PlayerActorState): Boolean {
        // 1. 初始化内城档案并判断当前地图是否缺失主城实体
        slgCityManager.ensureInitialized(playerActorState)
        val dbPlayer = playerActorState.dbPlayer
        val mapId = dbPlayer.effectiveMapId
        val needSpawn = if (mapId == dbPlayer.sectorId) {
            dbPlayer.slgCityObjId <= 0L
        } else {
            dbPlayer.crossCityObjId <= 0L
        }
        if (!needSpawn) {
            return true
        }
        // 2. 向对应 SLG 节点发起建城 RPC 请求分配安全区落点
        val slgNodeId = resolveSlgNodeId(mapId) ?: return false
        val wallLevel = dbPlayer.slgData.buildings[13]?.level ?: 1
        val maxWallHp = SlgBuildingConfigModule.getConfig(13, wallLevel)?.wallHp ?: 5000
        val slgSpawnCityAnswer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.spawnCity(
                SlgSpawnCityAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(dbPlayer._id)
                    .setNickname(dbPlayer.nickname)
                    .setCastleLevel(dbPlayer.slgData.castleLevel)
                    .setPower(dbPlayer.slgData.totalPower)
                    .setGuildId(dbPlayer.guildId)
                    .setGuildName(dbPlayer.guildName)
                    .setHomeSectorId(dbPlayer.sectorId)
                    .setSpawnZoneMode(if (mapId == dbPlayer.sectorId) 0 else 1)
                    .setShieldEndTimeMs(dbPlayer.slgData.shieldEndTimeMs)
                    .setWallHp(dbPlayer.slgData.wallHp)
                    .setMaxWallHp(maxWallHp)
                    .build(),
            )
        } ?: return false
        if (slgSpawnCityAnswer.code != ErrorCode.ErrOk || slgSpawnCityAnswer.cityObjId <= 0L) {
            return false
        }
        // 3. 回写主城实体 ID 与最新大地图坐标至玩家主档
        playerActorState.dbPlayer = if (mapId == dbPlayer.sectorId) {
            playerActorState.dbPlayer.copy(
                slgCityObjId = slgSpawnCityAnswer.cityObjId,
                slgData = playerActorState.dbPlayer.slgData.copy(cityX = slgSpawnCityAnswer.x, cityY = slgSpawnCityAnswer.y),
            )
        } else {
            playerActorState.dbPlayer.copy(
                crossCityObjId = slgSpawnCityAnswer.cityObjId,
                slgData = playerActorState.dbPlayer.slgData.copy(cityX = slgSpawnCityAnswer.x, cityY = slgSpawnCityAnswer.y),
            )
        }
        return true
    }

    /*
     功能：将内城最新等级、护盾、战力与联盟归属异步同步至当前所在 SLG 节点的主城实体。
     */
    suspend fun syncCityStateToSlg(playerActorState: PlayerActorState) {
        // 1. 解析玩家当前地图所在 SLG 节点与城墙上限配置
        val dbPlayer = playerActorState.dbPlayer
        val mapId = dbPlayer.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId) ?: return
        val wallLevel = dbPlayer.slgData.buildings[13]?.level ?: 1
        val maxWallHp = SlgBuildingConfigModule.getConfig(13, wallLevel)?.wallHp ?: 5000
        // 2. 异步推送城堡等级、战力、联盟、护盾与城墙耐久至 SLG 节点
        Cluster.postSlgMap(slgNodeId) { stub ->
            stub.syncCityState(
                SlgSyncCityStateAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(dbPlayer._id)
                    .setCastleLevel(dbPlayer.slgData.castleLevel)
                    .setPower(dbPlayer.slgData.totalPower)
                    .setGuildId(dbPlayer.guildId)
                    .setGuildName(dbPlayer.guildName)
                    .setShieldEndTimeMs(dbPlayer.slgData.shieldEndTimeMs)
                    .setWallHp(dbPlayer.slgData.wallHp)
                    .setMaxWallHp(maxWallHp)
                    .build(),
            )
        }
    }

    /*
     功能：登录时核对玩家在 SLG 节点的活跃部队，修复极端异常断电残留的幽灵英雄锁定。
     */
    suspend fun reconcilePlayerTroopsOnLogin(playerActorState: PlayerActorState) {
        // 1. 仅当本地残留活跃部队记录或英雄锁定态时向 SLG 节点发起对账
        val dbPlayer = playerActorState.dbPlayer
        if (dbPlayer.slgData.activeTroopIds.isEmpty() && dbPlayer.slgData.heroes.values.none { it.deployedTroopId > 0L }) {
            return
        }
        val mapId = dbPlayer.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId) ?: return
        val slgCheckPlayerBusyAnswer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.checkPlayerBusy(
                SlgCheckPlayerBusyAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(dbPlayer._id)
                    .build(),
            )
        } ?: return
        // 2. 若远端确认已无活跃行军或集结，则自动解锁全部残留的英雄锁定与队列记录
        if (slgCheckPlayerBusyAnswer.activeTroopCount == 0 && slgCheckPlayerBusyAnswer.activeRallyCount == 0) {
            val releasedHeroes = dbPlayer.slgData.heroes.mapValues { (_, heroData) ->
                if (heroData.deployedTroopId != 0L) heroData.copy(deployedTroopId = 0L) else heroData
            }
            playerActorState.dbPlayer = dbPlayer.copy(
                slgData = dbPlayer.slgData.copy(
                    activeTroopIds = emptyList(),
                    heroes = releasedHeroes,
                ),
            )
            logger.info { "登录对账自动释放无对应在外部队的英雄锁定: playerId=${dbPlayer._id}" }
        }
    }

    /*
     功能：处理客户端订阅或更新大地图视口（含无极缩放 LOD 切换），并立即推送初始全量快照或远景战略摘要。
     */
    suspend fun handleViewportSubscribe(playerActor: PlayerActor, slgViewportSubscribeReq: SlgViewportSubscribeReq): SlgViewportSubscribeResp {
        val playerActorState = playerActor.state
        // 1. 确保主城已落地并解析目标大地图所在 SLG 节点
        ensureCitySpawned(playerActorState)
        val mapId = if (slgViewportSubscribeReq.mapId > 0) slgViewportSubscribeReq.mapId else playerActorState.dbPlayer.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
            ?: return SlgViewportSubscribeResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        // 2. 向 SLG 节点注册或刷新视口边界与 LOD 缩放层级
        val slgSubscribeViewportAnswer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.subscribeViewport(
                SlgSubscribeViewportAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(playerActorState.playerId)
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .setMinX(slgViewportSubscribeReq.minX)
                    .setMinY(slgViewportSubscribeReq.minY)
                    .setMaxX(slgViewportSubscribeReq.maxX)
                    .setMaxY(slgViewportSubscribeReq.maxY)
                    .setZoomLod(slgViewportSubscribeReq.zoomLod)
                    .build(),
            )
        } ?: return SlgViewportSubscribeResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        // 3. 推送返回的初始视口快照或宏观战略摘要，并回复订阅结果
        if (slgSubscribeViewportAnswer.code == ErrorCode.ErrOk) {
            if (slgSubscribeViewportAnswer.hasSnapshot()) {
                playerService.postToClient(playerActorState, slgSubscribeViewportAnswer.snapshot)
            }
            if (slgSubscribeViewportAnswer.hasMacro() && slgViewportSubscribeReq.zoomLod >= 2) {
                playerService.postToClient(playerActorState, slgSubscribeViewportAnswer.macro)
            }
        }
        return SlgViewportSubscribeResp.newBuilder()
            .setCode(slgSubscribeViewportAnswer.code)
            .setMapId(mapId)
            .build()
    }

    /*
     功能：玩家下线或迁服离开地图时注销视口订阅。
     */
    suspend fun unsubscribeViewport(playerActorState: PlayerActorState, mapId: Int = playerActorState.dbPlayer.effectiveMapId) {
        val slgNodeId = resolveSlgNodeId(mapId) ?: return
        Cluster.postSlgMap(slgNodeId) { stub ->
            stub.unsubscribeViewport(
                SlgUnsubscribeViewportAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(playerActorState.playerId)
                    .build(),
            )
        }
    }

    /*
     功能：按需查询大地图单个实体详情。
     */
    suspend fun handleObjDetail(playerActor: PlayerActor, slgObjDetailReq: SlgObjDetailReq): SlgObjDetailResp {
        val playerActorState = playerActor.state
        // 1. 解析目标地图对应的 SLG 节点并拉取实体详情
        val mapId = if (slgObjDetailReq.mapId > 0) slgObjDetailReq.mapId else playerActorState.dbPlayer.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
            ?: return SlgObjDetailResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        val slgGetObjDetailAnswer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.getObjDetail(
                SlgGetObjDetailAsk.newBuilder()
                    .setMapId(mapId)
                    .setObjId(slgObjDetailReq.objId)
                    .build(),
            )
        } ?: return SlgObjDetailResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        // 2. 组装实体详情响应返回给客户端
        val slgObjDetailRespBuilder = SlgObjDetailResp.newBuilder().setCode(slgGetObjDetailAnswer.code)
        if (slgGetObjDetailAnswer.hasDetail()) {
            slgObjDetailRespBuilder.setDetail(slgGetObjDetailAnswer.detail)
        }
        return slgObjDetailRespBuilder.build()
    }

    /*
     功能：雷达一键搜索最近野怪/矿点/精英Boss/遗迹。
     */
    suspend fun handleMapSearch(playerActor: PlayerActor, slgMapSearchReq: SlgMapSearchReq): SlgMapSearchResp {
        val playerActorState = playerActor.state
        // 1. 确保主城已落点并解析所在大地图的 SLG 节点
        ensureCitySpawned(playerActorState)
        val mapId = playerActorState.dbPlayer.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
            ?: return SlgMapSearchResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        // 2. 以主城坐标为圆心向 SLG 节点搜索最近符合条件的地图目标并返回
        val slgPlayerData = playerActorState.dbPlayer.slgData
        val slgSearchMapObjAnswer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.searchMapObj(
                SlgSearchMapObjAsk.newBuilder()
                    .setMapId(mapId)
                    .setOriginX(slgPlayerData.cityX)
                    .setOriginY(slgPlayerData.cityY)
                    .setObjType(slgMapSearchReq.objType)
                    .setLevel(slgMapSearchReq.level)
                    .setPlayerId(playerActorState.playerId)
                    .build(),
            )
        } ?: return SlgMapSearchResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        val slgMapSearchRespBuilder = SlgMapSearchResp.newBuilder()
            .setCode(slgSearchMapObjAnswer.code)
            .setFound(slgSearchMapObjAnswer.found)
        if (slgSearchMapObjAnswer.hasTarget()) {
            slgMapSearchRespBuilder.setTarget(slgSearchMapObjAnswer.target)
        }
        return slgMapSearchRespBuilder.build()
    }

    /*
     功能：英雄带兵编队出征（PlayerActor 串行校验与预扣兵力/体力/锁英雄 -> RPC slg 建队 -> 失败原地回滚）。
     */
    suspend fun handleMarchCreate(playerActor: PlayerActor, slgMarchCreateReq: SlgMarchCreateReq): SlgMarchCreateResp {
        val playerActorState = playerActor.state
        // 1. 校验非迁服冻结态、结算队列体力，并校验行军队列上限、英雄空闲度、带兵容量与空闲兵力
        if (playerActorState.slgMigrating) {
            return SlgMarchCreateResp.newBuilder().setCode(ErrorCode.SlgMigrateBusy).build()
        }
        slgCityManager.settleCompletedQueuesAndStamina(playerActorState)
        ensureCitySpawned(playerActorState)

        val dbPlayer = playerActorState.dbPlayer
        val slgPlayerData = dbPlayer.slgData
        val attrPanel = slgAttrTableManager.buildAttrPanel(dbPlayer)
        if (slgPlayerData.activeTroopIds.size >= attrPanel.marchQueueLimit) {
            return SlgMarchCreateResp.newBuilder().setCode(ErrorCode.SlgMarchQueueFull).build()
        }

        val heroIds = slgMarchCreateReq.heroIdsList.distinct()
        if (heroIds.isEmpty() || heroIds.size > 3) {
            return SlgMarchCreateResp.newBuilder().setCode(ErrorCode.SlgHeroRequired).build()
        }
        for (heroId in heroIds) {
            val heroData = slgPlayerData.heroes[heroId]
                ?: return SlgMarchCreateResp.newBuilder().setCode(ErrorCode.SlgHeroNotFound).build()
            if (heroData.deployedTroopId > 0L) {
                return SlgMarchCreateResp.newBuilder().setCode(ErrorCode.SlgHeroDeployed).build()
            }
        }

        val unitMap = slgMarchCreateReq.unitId2CountMapMap.filterValues { it > 0 }
        val totalTroops = unitMap.values.sum()
        val leadCapacity = slgHeroManager.calculateSquadLeadCapacity(playerActorState, heroIds)
        if (totalTroops <= 0 || totalTroops > leadCapacity) {
            return SlgMarchCreateResp.newBuilder().setCode(ErrorCode.SlgTroopNotEnough).build()
        }
        for ((unitId, needCount) in unitMap) {
            val idleCount = slgPlayerData.idleTroops[unitId] ?: 0
            if (idleCount < needCount) {
                return SlgMarchCreateResp.newBuilder().setCode(ErrorCode.SlgTroopNotEnough).build()
            }
        }

        // 2. 校验并预扣打野/探索体力、联盟商队资源、空闲兵力，并冻结出征战斗属性快照
        // 打野怪或探索奇遇消耗体力
        val staminaCost = when (slgMarchCreateReq.marchType) {
            SlgMarchType.SlgMarchAttackMonster -> 10
            SlgMarchType.SlgMarchExploreDiscovery -> 5
            else -> 0
        }
        if (staminaCost > 0 && slgPlayerData.stamina < staminaCost) {
            return SlgMarchCreateResp.newBuilder().setCode(ErrorCode.SlgStaminaNotEnough).build()
        }

        // 联盟商队预扣运输资源
        val tradeItems = if (slgMarchCreateReq.marchType == SlgMarchType.SlgMarchAllianceTrade) {
            slgMarchCreateReq.tradeResMapMap.filterValues { it > 0L }
        } else {
            emptyMap()
        }
        if (tradeItems.isNotEmpty() && !itemService.costItems(playerActorState, tradeItems)) {
            return SlgMarchCreateResp.newBuilder().setCode(ErrorCode.SlgResourceNotEnough).build()
        }

        val mapId = dbPlayer.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
        if (slgNodeId == null) {
            if (tradeItems.isNotEmpty()) {
                itemService.addItems(playerActorState, tradeItems)
            }
            return SlgMarchCreateResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        }

        // 串行预扣空闲兵力与体力（破盾延后到远端校验建队成功后再执行并同步大地图，避免目标开盾/友方被拒时误破盾）
        val previousSlgData = playerActorState.dbPlayer.slgData
        val nextIdleTroops = previousSlgData.idleTroops.toMutableMap()
        for ((unitId, needCount) in unitMap) {
            val remainingCount = (nextIdleTroops[unitId] ?: 0) - needCount
            if (remainingCount <= 0) {
                nextIdleTroops.remove(unitId)
            } else {
                nextIdleTroops[unitId] = remainingCount
            }
        }
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            slgData = previousSlgData.copy(
                idleTroops = nextIdleTroops,
                stamina = previousSlgData.stamina - staminaCost,
                staminaUpdatedAtMs = GameClock.nowMillis(),
            ),
        )

        val attrSnapshot = slgAttrTableManager.buildBattleAttrSnapshot(playerActorState.dbPlayer, heroIds, unitMap)
        val heroProtos = heroIds.mapNotNull { heroId ->
            previousSlgData.heroes[heroId]?.let { heroData ->
                SlgHeroBattleProto.newBuilder()
                    .setHeroId(heroData.heroId)
                    .setLevel(heroData.level)
                    .setStar(heroData.star)
                    .setActiveSkillLv(heroData.activeSkillLv)
                    .setPassiveSkillLv(heroData.passiveSkillLv)
                    .build()
            }
        }

        // 3. RPC 请求 SLG 节点创建行军部队，失败则原地全量回滚兵力、体力与商队资源
        val slgCreateMarchAnswer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.createMarch(
                SlgCreateMarchAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(dbPlayer._id)
                    .setNickname(dbPlayer.nickname)
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .setGuildId(dbPlayer.guildId)
                    .setGuildName(dbPlayer.guildName)
                    .setHomeSectorId(dbPlayer.sectorId)
                    .setFromX(previousSlgData.cityX)
                    .setFromY(previousSlgData.cityY)
                    .setRequest(slgMarchCreateReq)
                    .setAttrSnapshot(slgAttrTableManager.toProto(attrSnapshot))
                    .addAllHeroes(heroProtos)
                    .build(),
            )
        }

        if (slgCreateMarchAnswer == null || slgCreateMarchAnswer.code != ErrorCode.ErrOk || !slgCreateMarchAnswer.hasTroop()) {
            // 远端建队失败，原地 100% 回滚预扣兵力、体力与运输资源
            playerActorState.dbPlayer = playerActorState.dbPlayer.copy(slgData = previousSlgData)
            if (tradeItems.isNotEmpty()) {
                itemService.addItems(playerActorState, tradeItems)
            }
            return SlgMarchCreateResp.newBuilder()
                .setCode(slgCreateMarchAnswer?.code ?: ErrorCode.SlgMapNodeUnavailable)
                .build()
        }

        // 4. 锁定出征英雄、记录活跃部队 ID，若为主动 PvP 则破除和平护盾并推送最新内城快照
        val troopId = slgCreateMarchAnswer.troop.troopId
        val lockedHeroes = playerActorState.dbPlayer.slgData.heroes.toMutableMap()
        for (heroId in heroIds) {
            val heroData = lockedHeroes[heroId]
            if (heroData != null) {
                lockedHeroes[heroId] = heroData.copy(deployedTroopId = troopId)
            }
        }
        val nowMs = GameClock.nowMillis()
        // 主动对其他玩家发起 PvP（攻城/截击部队/集结攻城）立即破除自身和平护盾；打野怪/采矿/探索绝不破盾
        val isPvpMarch = slgMarchCreateReq.marchType == SlgMarchType.SlgMarchAttackCity ||
            slgMarchCreateReq.marchType == SlgMarchType.SlgMarchAttackTroop ||
            slgMarchCreateReq.marchType == SlgMarchType.SlgMarchRallyStart
        val shieldBroken = isPvpMarch && playerActorState.dbPlayer.slgData.shieldEndTimeMs > nowMs
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            slgData = playerActorState.dbPlayer.slgData.copy(
                heroes = lockedHeroes,
                activeTroopIds = playerActorState.dbPlayer.slgData.activeTroopIds + troopId,
                shieldEndTimeMs = if (shieldBroken) 0L else playerActorState.dbPlayer.slgData.shieldEndTimeMs,
            ),
        )
        if (shieldBroken) {
            syncCityStateToSlg(playerActorState)
        }
        playerService.postToClient(
            playerActorState,
            SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(playerActorState)).build(),
        )
        return SlgMarchCreateResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setTroop(slgCreateMarchAnswer.troop)
            .build()
    }

    /*
     功能：转发自由行军中途改道、战中走位拉扯、切集火目标或野外扎营指令至 SLG 节点。
     */
    suspend fun handleMarchRedirect(playerActor: PlayerActor, slgMarchRedirectReq: SlgMarchRedirectReq): SlgMarchRedirectResp {
        val playerActorState = playerActor.state
        // 1. 解析当前大地图 SLG 节点并转发自由行军改道指令
        val mapId = playerActorState.dbPlayer.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
            ?: return SlgMarchRedirectResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        val slgRedirectMarchAnswer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.redirectMarch(
                SlgRedirectMarchAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(slgMarchRedirectReq)
                    .build(),
            )
        } ?: return SlgMarchRedirectResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        // 2. 组装改道后的最新部队状态并返回
        val slgMarchRedirectRespBuilder = SlgMarchRedirectResp.newBuilder().setCode(slgRedirectMarchAnswer.code)
        if (slgRedirectMarchAnswer.hasTroop()) {
            slgMarchRedirectRespBuilder.setTroop(slgRedirectMarchAnswer.troop)
        }
        return slgMarchRedirectRespBuilder.build()
    }

    /*
     功能：消耗行军加速卷轴缩短目标在外部队剩余行军时间。
     */
    suspend fun handleMarchSpeedup(playerActor: PlayerActor, slgMarchSpeedupReq: SlgMarchSpeedupReq): SlgMarchSpeedupResp {
        val playerActorState = playerActor.state
        // 1. 预扣行军加速道具并解析目标大地图所在 SLG 节点
        val itemId = if (slgMarchSpeedupReq.itemId > 0) slgMarchSpeedupReq.itemId else SlgConfigModule.ITEM_MARCH_SPEEDUP
        if (!itemService.costItems(playerActorState, mapOf(itemId to 1L))) {
            return SlgMarchSpeedupResp.newBuilder().setCode(ErrorCode.ItemNotEnough).build()
        }
        val mapId = playerActorState.dbPlayer.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
        if (slgNodeId == null) {
            itemService.addItems(playerActorState, mapOf(itemId to 1L))
            return SlgMarchSpeedupResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        }
        // 2. 请求 SLG 节点缩减行军时间，失败则原地退还预扣道具
        val slgSpeedupMarchAnswer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.speedupMarch(
                SlgSpeedupMarchAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(playerActorState.playerId)
                    .setTroopId(slgMarchSpeedupReq.troopId)
                    .setReduceRatioBp(2500)
                    .build(),
            )
        }
        if (slgSpeedupMarchAnswer == null || slgSpeedupMarchAnswer.code != ErrorCode.ErrOk) {
            itemService.addItems(playerActorState, mapOf(itemId to 1L))
            return SlgMarchSpeedupResp.newBuilder()
                .setCode(slgSpeedupMarchAnswer?.code ?: ErrorCode.SlgMapNodeUnavailable)
                .build()
        }
        // 3. 组装加速后的最新部队信息并返回
        val slgMarchSpeedupRespBuilder = SlgMarchSpeedupResp.newBuilder().setCode(ErrorCode.ErrOk)
        if (slgSpeedupMarchAnswer.hasTroop()) {
            slgMarchSpeedupRespBuilder.setTroop(slgSpeedupMarchAnswer.troop)
        }
        return slgMarchSpeedupRespBuilder.build()
    }

    /*
     功能：召回指定在外部队或令交战中部队脱战撤离返城。
     */
    suspend fun handleMarchRecall(playerActor: PlayerActor, slgMarchRecallReq: SlgMarchRecallReq): SlgMarchRecallResp {
        val playerActorState = playerActor.state
        // 1. 解析当前大地图 SLG 节点并转发部队召回请求
        val mapId = playerActorState.dbPlayer.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
            ?: return SlgMarchRecallResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        val slgRecallMarchAnswer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.recallMarch(
                SlgRecallMarchAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(playerActorState.playerId)
                    .setTroopId(slgMarchRecallReq.troopId)
                    .build(),
            )
        } ?: return SlgMarchRecallResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        // 2. 组装返城部队响应并返回
        val slgMarchRecallRespBuilder = SlgMarchRecallResp.newBuilder().setCode(slgRecallMarchAnswer.code)
        if (slgRecallMarchAnswer.hasTroop()) {
            slgMarchRecallRespBuilder.setTroop(slgRecallMarchAnswer.troop)
        }
        return slgMarchRecallRespBuilder.build()
    }

    /*
     功能：派出高速斥候侦查大地图目标（不占主战队列与英雄）。
     */
    suspend fun handleScout(playerActor: PlayerActor, slgScoutReq: SlgScoutReq): SlgScoutResp {
        val playerActorState = playerActor.state
        // 1. 确保主城已落地并请求 SLG 节点派出高速斥候
        ensureCitySpawned(playerActorState)
        val dbPlayer = playerActorState.dbPlayer
        val mapId = dbPlayer.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
            ?: return SlgScoutResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        val slgCreateScoutAnswer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.createScout(
                SlgCreateScoutAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(dbPlayer._id)
                    .setNickname(dbPlayer.nickname)
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .setGuildId(dbPlayer.guildId)
                    .setFromX(dbPlayer.slgData.cityX)
                    .setFromY(dbPlayer.slgData.cityY)
                    .setRequest(slgScoutReq)
                    .build(),
            )
        } ?: return SlgScoutResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        val slgScoutRespBuilder = SlgScoutResp.newBuilder().setCode(slgCreateScoutAnswer.code)
        if (slgCreateScoutAnswer.hasTroop()) {
            slgScoutRespBuilder.setTroop(slgCreateScoutAnswer.troop)
        }
        // 2. 若侦查目标为其他玩家主城且自身有护盾，则主动破盾并同步大地图与客户端
        // 侦查其他玩家主城也会主动破除自身和平护盾（侦查野怪/矿点不破盾）
        if (slgCreateScoutAnswer.code == ErrorCode.ErrOk && slgScoutReq.targetObjId > 0L && playerActorState.dbPlayer.slgData.shieldEndTimeMs > GameClock.nowMillis()) {
            val slgGetObjDetailAnswer = runCatching {
                Cluster.callSlgMap(slgNodeId) { stub ->
                    stub.getObjDetail(
                        SlgGetObjDetailAsk.newBuilder()
                            .setMapId(mapId)
                            .setObjId(slgScoutReq.targetObjId)
                            .build(),
                    )
                }
            }.getOrNull()
            val targetBrief = if (slgGetObjDetailAnswer != null && slgGetObjDetailAnswer.hasDetail()) slgGetObjDetailAnswer.detail.brief else null
            if (targetBrief != null &&
                targetBrief.objType == SlgMapObjType.SlgMapObjCity &&
                targetBrief.ownerPlayerId != dbPlayer._id
            ) {
                playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
                    slgData = playerActorState.dbPlayer.slgData.copy(shieldEndTimeMs = 0L),
                )
                syncCityStateToSlg(playerActorState)
                playerService.postToClient(
                    playerActorState,
                    SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(playerActorState)).build(),
                )
            }
        }
        return slgScoutRespBuilder.build()
    }

    /*
     功能：执行主城随机/定点/新手迁城（校验无在外部队并预扣对应迁城令，失败回滚）。
     */
    suspend fun handleCityRelocate(playerActor: PlayerActor, slgCityRelocateReq: SlgCityRelocateReq): SlgCityRelocateResp {
        val playerActorState = playerActor.state
        // 1. 校验非迁服冻结态、无在外部队并按迁城模式预扣对应迁城令
        if (playerActorState.slgMigrating) {
            return SlgCityRelocateResp.newBuilder().setCode(ErrorCode.SlgMigrateBusy).build()
        }
        if (playerActorState.dbPlayer.slgData.activeTroopIds.isNotEmpty()) {
            return SlgCityRelocateResp.newBuilder().setCode(ErrorCode.SlgRelocateHasMarch).build()
        }
        val itemId = when (slgCityRelocateReq.relocateMode) {
            1 -> SlgConfigModule.ITEM_RELOCATE_RANDOM
            2 -> SlgConfigModule.ITEM_RELOCATE_TARGET
            3 -> SlgConfigModule.ITEM_RELOCATE_NOVICE
            else -> return SlgCityRelocateResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }
        if (!itemService.costItems(playerActorState, mapOf(itemId to 1L))) {
            return SlgCityRelocateResp.newBuilder().setCode(ErrorCode.SlgRelocateItemNotEnough).build()
        }
        // 2. 请求 SLG 节点执行大地图迁城，失败则全额退还预扣道具
        val mapId = playerActorState.dbPlayer.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
        if (slgNodeId == null) {
            itemService.addItems(playerActorState, mapOf(itemId to 1L))
            return SlgCityRelocateResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        }
        val slgRelocateCityAnswer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.relocateCity(
                SlgRelocateCityAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(playerActorState.playerId)
                    .setRelocateMode(slgCityRelocateReq.relocateMode)
                    .setTargetX(slgCityRelocateReq.targetX)
                    .setTargetY(slgCityRelocateReq.targetY)
                    .build(),
            )
        }
        if (slgRelocateCityAnswer == null || slgRelocateCityAnswer.code != ErrorCode.ErrOk) {
            itemService.addItems(playerActorState, mapOf(itemId to 1L))
            return SlgCityRelocateResp.newBuilder()
                .setCode(slgRelocateCityAnswer?.code ?: ErrorCode.SlgMapNodeUnavailable)
                .build()
        }
        // 3. 回写新主城坐标、推送内城更新并返回迁城结果
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            slgData = playerActorState.dbPlayer.slgData.copy(cityX = slgRelocateCityAnswer.newX, cityY = slgRelocateCityAnswer.newY),
        )
        playerService.postToClient(
            playerActorState,
            SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(playerActorState)).build(),
        )
        return SlgCityRelocateResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setNewX(slgRelocateCityAnswer.newX)
            .setNewY(slgRelocateCityAnswer.newY)
            .build()
    }

    /*
     功能：查询联盟待帮助队列列表。
     */
    suspend fun handleGuildHelpList(playerActor: PlayerActor): SlgGuildHelpListResp {
        val playerActorState = playerActor.state
        // 1. 校验玩家已加入联盟
        if (playerActorState.dbPlayer.guildId <= 0L) {
            return SlgGuildHelpListResp.newBuilder().setCode(ErrorCode.SlgGuildRequired).build()
        }
        // 2. 向 Center 查询联盟待帮助队列列表并返回
        val centerSlgGuildHelpOpAnswer = Cluster.callCenter { stub ->
            stub.slgGuildHelpOp(
                CenterSlgGuildHelpOpAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setNickname(playerActorState.dbPlayer.nickname)
                    .setOpType(0)
                    .build(),
            )
        } ?: return SlgGuildHelpListResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        return SlgGuildHelpListResp.newBuilder()
            .setCode(centerSlgGuildHelpOpAnswer.code)
            .addAllItems(centerSlgGuildHelpOpAnswer.itemsList)
            .build()
    }

    /*
     功能：向联盟发起己方队列求助或一键帮助全部盟友。
     */
    suspend fun handleGuildHelpClick(playerActor: PlayerActor, slgGuildHelpClickReq: SlgGuildHelpClickReq): SlgGuildHelpClickResp {
        val playerActorState = playerActor.state
        // 1. 校验联盟归属；若为发起求助则校验目标队列存在并提取队列信息
        if (playerActorState.dbPlayer.guildId <= 0L) {
            return SlgGuildHelpClickResp.newBuilder().setCode(ErrorCode.SlgGuildRequired).build()
        }
        val opType = if (slgGuildHelpClickReq.requestHelp) 1 else 2
        var queueType = 0
        var maxHelpCount = 5
        if (slgGuildHelpClickReq.requestHelp) {
            val targetQueue = playerActorState.dbPlayer.slgData.queues.firstOrNull { it.queueId == slgGuildHelpClickReq.queueId }
                ?: return SlgGuildHelpClickResp.newBuilder().setCode(ErrorCode.SlgQueueNotFound).build()
            queueType = targetQueue.queueType
            maxHelpCount = targetQueue.maxHelpCount
        }
        // 2. 调用 Center 执行发布求助或一键帮助盟友
        val centerSlgGuildHelpOpAnswer = Cluster.callCenter { stub ->
            stub.slgGuildHelpOp(
                CenterSlgGuildHelpOpAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setNickname(playerActorState.dbPlayer.nickname)
                    .setOpType(opType)
                    .setQueueId(slgGuildHelpClickReq.queueId)
                    .setQueueType(queueType)
                    .setMaxHelpCount(maxHelpCount)
                    .build(),
            )
        } ?: return SlgGuildHelpClickResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        // 3. 若发起求助成功则标记本地队列已求助并返回帮助计数
        if (centerSlgGuildHelpOpAnswer.code == ErrorCode.ErrOk && slgGuildHelpClickReq.requestHelp) {
            val updatedQueues = playerActorState.dbPlayer.slgData.queues.map { queue ->
                if (queue.queueId == slgGuildHelpClickReq.queueId) queue.copy(helpRequested = true) else queue
            }
            playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
                slgData = playerActorState.dbPlayer.slgData.copy(queues = updatedQueues),
            )
        }
        return SlgGuildHelpClickResp.newBuilder()
            .setCode(centerSlgGuildHelpOpAnswer.code)
            .setHelpedCount(centerSlgGuildHelpOpAnswer.helpedCount)
            .build()
    }

    /*
     功能：捐献资源提升联盟科技经验与等级。
     */
    suspend fun handleGuildTechDonate(playerActor: PlayerActor, slgGuildTechDonateReq: SlgGuildTechDonateReq): SlgGuildTechDonateResp {
        val playerActorState = playerActor.state
        // 1. 校验联盟归属并预扣本次捐献所需的基础资源
        if (playerActorState.dbPlayer.guildId <= 0L) {
            return SlgGuildTechDonateResp.newBuilder().setCode(ErrorCode.SlgGuildRequired).build()
        }
        val resourceItemId = if (slgGuildTechDonateReq.resType in 1001..1004) slgGuildTechDonateReq.resType else ItemConfigModule.ITEM_SLG_FOOD
        if (!itemService.costItems(playerActorState, mapOf(resourceItemId to 1000L))) {
            return SlgGuildTechDonateResp.newBuilder().setCode(ErrorCode.SlgResourceNotEnough).build()
        }
        // 2. 请求 Center 增加联盟科技经验，失败则退还预扣资源，成功则返回最新科技进度
        val centerSlgGuildTechDonateAnswer = Cluster.callCenter { stub ->
            stub.slgGuildTechDonate(
                CenterSlgGuildTechDonateAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setTechId(slgGuildTechDonateReq.techId)
                    .setExpGain(200L)
                    .build(),
            )
        }
        if (centerSlgGuildTechDonateAnswer == null || centerSlgGuildTechDonateAnswer.code != ErrorCode.ErrOk) {
            itemService.addItems(playerActorState, mapOf(resourceItemId to 1000L))
            return SlgGuildTechDonateResp.newBuilder()
                .setCode(centerSlgGuildTechDonateAnswer?.code ?: ErrorCode.ErrServerBusy)
                .build()
        }
        return SlgGuildTechDonateResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .putAllGuildTechLevels(centerSlgGuildTechDonateAnswer.guildTechLevelsMap)
            .putAllGuildTechExp(centerSlgGuildTechDonateAnswer.guildTechExpMap)
            .build()
    }

    /*
     功能：在当前大地图放置联盟领地旗帜或联盟要塞。
     */
    suspend fun handleGuildFlagBuild(playerActor: PlayerActor, slgGuildFlagBuildReq: SlgGuildFlagBuildReq): SlgGuildFlagBuildResp {
        val playerActorState = playerActor.state
        // 1. 校验联盟归属并解析当前大地图所在 SLG 节点
        val dbPlayer = playerActorState.dbPlayer
        if (dbPlayer.guildId <= 0L) {
            return SlgGuildFlagBuildResp.newBuilder().setCode(ErrorCode.SlgGuildRequired).build()
        }
        val mapId = dbPlayer.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
            ?: return SlgGuildFlagBuildResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        // 2. 请求 SLG 节点在指定坐标建造联盟旗帜或要塞并返回实体 ID
        val slgBuildGuildFlagAnswer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.buildGuildFlag(
                SlgBuildGuildFlagAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(dbPlayer._id)
                    .setGuildId(dbPlayer.guildId)
                    .setGuildName(dbPlayer.guildName)
                    .setObjType(
                        if (slgGuildFlagBuildReq.objType == SlgMapObjType.SlgMapObjAllianceFort) {
                            SlgMapObjType.SlgMapObjAllianceFort
                        } else {
                            SlgMapObjType.SlgMapObjAllianceFlag
                        },
                    )
                    .setX(slgGuildFlagBuildReq.x)
                    .setY(slgGuildFlagBuildReq.y)
                    .build(),
            )
        } ?: return SlgGuildFlagBuildResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        return SlgGuildFlagBuildResp.newBuilder()
            .setCode(slgBuildGuildFlagAnswer.code)
            .setObjId(slgBuildGuildFlagAnswer.objId)
            .build()
    }

    /*
     功能：查询本联盟在当前大地图的活跃集结列表。
     */
    suspend fun handleRallyList(playerActor: PlayerActor): SlgRallyListResp {
        val playerActorState = playerActor.state
        // 1. 校验联盟归属并解析当前大地图所在 SLG 节点
        val dbPlayer = playerActorState.dbPlayer
        if (dbPlayer.guildId <= 0L) {
            return SlgRallyListResp.newBuilder().setCode(ErrorCode.SlgGuildRequired).build()
        }
        val mapId = dbPlayer.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
            ?: return SlgRallyListResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        // 2. 向 SLG 节点查询本联盟当前活跃集结列表并返回
        val slgListRalliesAnswer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.listRallies(
                SlgListRalliesAsk.newBuilder()
                    .setMapId(mapId)
                    .setGuildId(dbPlayer.guildId)
                    .build(),
            )
        } ?: return SlgRallyListResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        return SlgRallyListResp.newBuilder()
            .setCode(slgListRalliesAnswer.code)
            .addAllRallies(slgListRalliesAnswer.ralliesList)
            .build()
    }

    /*
     功能：发起联盟集结（校验联盟归属、串行预扣队长兵力与锁将 -> RPC slg 创建 SlgRallyActor -> 失败原地回滚）。
     */
    suspend fun handleRallyCreate(playerActor: PlayerActor, slgRallyCreateReq: SlgRallyCreateReq): SlgRallyCreateResp {
        val playerActorState = playerActor.state
        // 1. 校验联盟归属、出战英雄空闲态与城内空闲兵力充足
        val dbPlayer = playerActorState.dbPlayer
        if (dbPlayer.guildId <= 0L) {
            return SlgRallyCreateResp.newBuilder().setCode(ErrorCode.SlgGuildRequired).build()
        }
        ensureCitySpawned(playerActorState)
        val heroIds = slgRallyCreateReq.heroIdsList.distinct()
        val unitMap = slgRallyCreateReq.unitId2CountMapMap.filterValues { it > 0 }
        val slgPlayerData = dbPlayer.slgData
        if (heroIds.isEmpty() || unitMap.values.sum() <= 0) {
            return SlgRallyCreateResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }
        for (heroId in heroIds) {
            val heroData = slgPlayerData.heroes[heroId] ?: return SlgRallyCreateResp.newBuilder().setCode(ErrorCode.SlgHeroNotFound).build()
            if (heroData.deployedTroopId > 0L) {
                return SlgRallyCreateResp.newBuilder().setCode(ErrorCode.SlgHeroDeployed).build()
            }
        }
        for ((unitId, count) in unitMap) {
            if ((slgPlayerData.idleTroops[unitId] ?: 0) < count) {
                return SlgRallyCreateResp.newBuilder().setCode(ErrorCode.SlgTroopNotEnough).build()
            }
        }
        // 2. 串行预扣队长兵力、计算集结容量上限并冻结战斗属性快照
        val mapId = dbPlayer.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
            ?: return SlgRallyCreateResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()

        val previousSlgData = playerActorState.dbPlayer.slgData
        val nextIdleTroops = previousSlgData.idleTroops.toMutableMap()
        for ((unitId, count) in unitMap) {
            val remainingCount = (nextIdleTroops[unitId] ?: 0) - count
            if (remainingCount <= 0) nextIdleTroops.remove(unitId) else nextIdleTroops[unitId] = remainingCount
        }
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(slgData = previousSlgData.copy(idleTroops = nextIdleTroops))
        val attrSnapshot = slgAttrTableManager.buildBattleAttrSnapshot(playerActorState.dbPlayer, heroIds, unitMap)
        val heroProtos = heroIds.mapNotNull { heroId ->
            previousSlgData.heroes[heroId]?.let { heroData ->
                SlgHeroBattleProto.newBuilder()
                    .setHeroId(heroData.heroId)
                    .setLevel(heroData.level)
                    .setStar(heroData.star)
                    .setActiveSkillLv(heroData.activeSkillLv)
                    .setPassiveSkillLv(heroData.passiveSkillLv)
                    .build()
            }
        }
        val warHallLevel = previousSlgData.buildings[14]?.level ?: 1
        val maxRallyTroops = 20000 + warHallLevel * 15000

        // 3. 请求 SLG 节点创建联盟集结，失败则原地回滚，成功则锁定英雄并登记活跃集结
        val slgCreateRallyAnswer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.createRally(
                SlgCreateRallyAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(dbPlayer._id)
                    .setNickname(dbPlayer.nickname)
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .setGuildId(dbPlayer.guildId)
                    .setGuildName(dbPlayer.guildName)
                    .setHomeSectorId(dbPlayer.sectorId)
                    .setFromX(previousSlgData.cityX)
                    .setFromY(previousSlgData.cityY)
                    .setMaxTroops(maxRallyTroops)
                    .setRequest(slgRallyCreateReq)
                    .setAttrSnapshot(slgAttrTableManager.toProto(attrSnapshot))
                    .addAllHeroes(heroProtos)
                    .build(),
            )
        }
        if (slgCreateRallyAnswer == null || slgCreateRallyAnswer.code != ErrorCode.ErrOk || !slgCreateRallyAnswer.hasRally()) {
            playerActorState.dbPlayer = playerActorState.dbPlayer.copy(slgData = previousSlgData)
            return SlgRallyCreateResp.newBuilder()
                .setCode(slgCreateRallyAnswer?.code ?: ErrorCode.SlgMapNodeUnavailable)
                .build()
        }
        val rallyId = slgCreateRallyAnswer.rally.rallyId
        val lockedHeroes = playerActorState.dbPlayer.slgData.heroes.toMutableMap()
        for (heroId in heroIds) {
            lockedHeroes[heroId]?.let { lockedHeroes[heroId] = it.copy(deployedTroopId = rallyId) }
        }
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            slgData = playerActorState.dbPlayer.slgData.copy(
                heroes = lockedHeroes,
                activeTroopIds = playerActorState.dbPlayer.slgData.activeTroopIds + rallyId,
            ),
        )
        return SlgRallyCreateResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setRally(slgCreateRallyAnswer.rally)
            .build()
    }

    /*
     功能：派兵加入指定联盟集结（串行预扣兵力与锁将 -> RPC slg -> 失败回滚）。
     */
    suspend fun handleRallyJoin(playerActor: PlayerActor, slgRallyJoinReq: SlgRallyJoinReq): SlgRallyJoinResp {
        val playerActorState = playerActor.state
        // 1. 校验联盟归属、出战英雄空闲态与城内空闲兵力充足
        val dbPlayer = playerActorState.dbPlayer
        if (dbPlayer.guildId <= 0L) {
            return SlgRallyJoinResp.newBuilder().setCode(ErrorCode.SlgGuildRequired).build()
        }
        ensureCitySpawned(playerActorState)
        val heroIds = slgRallyJoinReq.heroIdsList.distinct()
        val unitMap = slgRallyJoinReq.unitId2CountMapMap.filterValues { it > 0 }
        val slgPlayerData = dbPlayer.slgData
        if (heroIds.isEmpty() || unitMap.values.sum() <= 0) {
            return SlgRallyJoinResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }
        for (heroId in heroIds) {
            val heroData = slgPlayerData.heroes[heroId] ?: return SlgRallyJoinResp.newBuilder().setCode(ErrorCode.SlgHeroNotFound).build()
            if (heroData.deployedTroopId > 0L) {
                return SlgRallyJoinResp.newBuilder().setCode(ErrorCode.SlgHeroDeployed).build()
            }
        }
        for ((unitId, count) in unitMap) {
            if ((slgPlayerData.idleTroops[unitId] ?: 0) < count) {
                return SlgRallyJoinResp.newBuilder().setCode(ErrorCode.SlgTroopNotEnough).build()
            }
        }
        // 2. 串行预扣支援兵力并冻结本队战斗属性快照
        val mapId = dbPlayer.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
            ?: return SlgRallyJoinResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()

        val previousSlgData = playerActorState.dbPlayer.slgData
        val nextIdleTroops = previousSlgData.idleTroops.toMutableMap()
        for ((unitId, count) in unitMap) {
            val remainingCount = (nextIdleTroops[unitId] ?: 0) - count
            if (remainingCount <= 0) nextIdleTroops.remove(unitId) else nextIdleTroops[unitId] = remainingCount
        }
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(slgData = previousSlgData.copy(idleTroops = nextIdleTroops))
        val attrSnapshot = slgAttrTableManager.buildBattleAttrSnapshot(playerActorState.dbPlayer, heroIds, unitMap)
        val heroProtos = heroIds.mapNotNull { heroId ->
            previousSlgData.heroes[heroId]?.let { heroData ->
                SlgHeroBattleProto.newBuilder()
                    .setHeroId(heroData.heroId)
                    .setLevel(heroData.level)
                    .setStar(heroData.star)
                    .setActiveSkillLv(heroData.activeSkillLv)
                    .setPassiveSkillLv(heroData.passiveSkillLv)
                    .build()
            }
        }
        // 3. 请求 SLG 节点加入集结，失败则原地回滚，成功则锁定英雄并登记活跃集结
        val slgJoinRallyAnswer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.joinRally(
                SlgJoinRallyAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(dbPlayer._id)
                    .setNickname(dbPlayer.nickname)
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .setGuildId(dbPlayer.guildId)
                    .setHomeSectorId(dbPlayer.sectorId)
                    .setFromX(previousSlgData.cityX)
                    .setFromY(previousSlgData.cityY)
                    .setRequest(slgRallyJoinReq)
                    .setAttrSnapshot(slgAttrTableManager.toProto(attrSnapshot))
                    .addAllHeroes(heroProtos)
                    .build(),
            )
        }
        if (slgJoinRallyAnswer == null || slgJoinRallyAnswer.code != ErrorCode.ErrOk || !slgJoinRallyAnswer.hasRally()) {
            playerActorState.dbPlayer = playerActorState.dbPlayer.copy(slgData = previousSlgData)
            return SlgRallyJoinResp.newBuilder()
                .setCode(slgJoinRallyAnswer?.code ?: ErrorCode.SlgMapNodeUnavailable)
                .build()
        }
        val rallyId = slgJoinRallyAnswer.rally.rallyId
        val lockedHeroes = playerActorState.dbPlayer.slgData.heroes.toMutableMap()
        for (heroId in heroIds) {
            lockedHeroes[heroId]?.let { lockedHeroes[heroId] = it.copy(deployedTroopId = rallyId) }
        }
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            slgData = playerActorState.dbPlayer.slgData.copy(
                heroes = lockedHeroes,
                activeTroopIds = playerActorState.dbPlayer.slgData.activeTroopIds + rallyId,
            ),
        )
        return SlgRallyJoinResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setRally(slgJoinRallyAnswer.rally)
            .build()
    }

    /*
     功能：查询本服或跨服大地图王座奇观、关隘与圣坛归属信息。
     */
    suspend fun handleWonderInfo(playerActor: PlayerActor, slgWonderInfoReq: SlgWonderInfoReq): SlgWonderInfoResp {
        val playerActorState = playerActor.state
        val mapId = if (slgWonderInfoReq.mapId > 0) slgWonderInfoReq.mapId else playerActorState.dbPlayer.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
            ?: return SlgWonderInfoResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        val slgGetWonderInfoAnswer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.getWonderInfo(SlgGetWonderInfoAsk.newBuilder().setMapId(mapId).build())
        } ?: return SlgWonderInfoResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        return slgGetWonderInfoAnswer.response
    }

    /*
     功能：在线处理 SLG 部队归城回写（返还存活兵力、释放英雄锁定、入账采集资源/战利品与英雄实战经验）。
     */
    suspend fun applyOnlineTroopReturn(playerActorState: PlayerActorState, gameSlgTroopReturnAsk: GameSlgTroopReturnAsk): GameSlgTroopReturnAnswer {
        // 1. 返还存活兵力、释放出征英雄锁定并移出活跃部队列表
        slgCityManager.ensureInitialized(playerActorState)
        val slgPlayerData = playerActorState.dbPlayer.slgData
        val nextIdleTroops = slgPlayerData.idleTroops.toMutableMap()
        for ((unitId, count) in gameSlgTroopReturnAsk.remainTroopsMap) {
            if (count > 0) {
                nextIdleTroops[unitId] = (nextIdleTroops[unitId] ?: 0) + count
            }
        }
        val releasedSet = gameSlgTroopReturnAsk.heroIdsList.toSet()
        val nextHeroes = slgPlayerData.heroes.mapValues { (heroId, heroData) ->
            if (heroId in releasedSet || heroData.deployedTroopId == gameSlgTroopReturnAsk.troopId) {
                heroData.copy(deployedTroopId = 0L)
            } else {
                heroData
            }
        }
        val nextActiveTroops = slgPlayerData.activeTroopIds.filter { it != gameSlgTroopReturnAsk.troopId }
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            slgData = slgPlayerData.copy(
                idleTroops = nextIdleTroops,
                heroes = nextHeroes,
                activeTroopIds = nextActiveTroops,
            ),
        )
        // 2. 发放采集资源或战利品道具，并结算参战英雄实战经验
        if (gameSlgTroopReturnAsk.gainedItemsCount > 0) {
            itemService.addItems(playerActorState, gameSlgTroopReturnAsk.gainedItemsMap)
        }
        if (gameSlgTroopReturnAsk.heroExpGain > 0) {
            slgHeroManager.grantBattleExp(playerActorState, gameSlgTroopReturnAsk.heroIdsList, gameSlgTroopReturnAsk.heroExpGain)
        }
        // 3. 重算战力、刷新排行榜并向客户端推送最新内城快照
        slgCityManager.recalculatePower(playerActorState)
        rankService.syncPlayerRank(playerActorState.dbPlayer)
        playerService.postToClient(
            playerActorState,
            SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(playerActorState)).build(),
        )
        return GameSlgTroopReturnAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：离线兜底处理 SLG 部队归城（停服重启或玩家离线期间部队回到主城时直接安全写回 MongoDB）。
     */
    suspend fun applyOfflineTroopReturn(gameSlgTroopReturnAsk: GameSlgTroopReturnAsk): GameSlgTroopReturnAnswer {
        // 1. 加载离线玩家档案并合并归城存活兵力、解锁英雄
        val dbPlayer = Db.dbPlayer.findOne(gameSlgTroopReturnAsk.playerId)
            ?: return GameSlgTroopReturnAnswer.newBuilder().setOk(false).build()
        val slgPlayerData = dbPlayer.slgData
        val nextIdleTroops = slgPlayerData.idleTroops.toMutableMap()
        for ((unitId, count) in gameSlgTroopReturnAsk.remainTroopsMap) {
            if (count > 0) {
                nextIdleTroops[unitId] = (nextIdleTroops[unitId] ?: 0) + count
            }
        }
        val releasedSet = gameSlgTroopReturnAsk.heroIdsList.toSet()
        val nextHeroes = slgPlayerData.heroes.mapValues { (heroId, heroData) ->
            if (heroId in releasedSet || heroData.deployedTroopId == gameSlgTroopReturnAsk.troopId) {
                heroData.copy(deployedTroopId = 0L)
            } else {
                heroData
            }
        }
        // 2. 合并采集或战利品物品并持久化写回 MongoDB
        val nextItems = dbPlayer.items.toMutableMap()
        for ((itemId, count) in gameSlgTroopReturnAsk.gainedItemsMap) {
            if (count > 0L) {
                nextItems[itemId] = (nextItems[itemId] ?: 0L) + count
            }
        }
        val updatedDbPlayer = dbPlayer.copy(
            items = nextItems,
            slgData = slgPlayerData.copy(
                idleTroops = nextIdleTroops,
                heroes = nextHeroes,
                activeTroopIds = slgPlayerData.activeTroopIds.filter { it != gameSlgTroopReturnAsk.troopId },
            ),
        )
        Db.dbPlayer.replace(updatedDbPlayer)
        return GameSlgTroopReturnAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：在线处理 SLG 实时战斗结算（重伤兵按医院容量入库、超容转阵亡、累加击杀与战利品）。
     */
    suspend fun applyOnlineBattleSettle(playerActorState: PlayerActorState, gameSlgBattleSettleAsk: GameSlgBattleSettleAsk): GameSlgBattleSettleAnswer {
        // 1. 按医院剩余容量收容重伤兵，超出部分计入溢出阵亡
        slgCityManager.ensureInitialized(playerActorState)
        val slgPlayerData = playerActorState.dbPlayer.slgData
        val hospitalCapacity = slgAttrTableManager.buildAttrPanel(playerActorState.dbPlayer).hospitalCap
        val nextWoundedTroops = slgPlayerData.woundedTroops.toMutableMap()
        var currentWoundedTotal = nextWoundedTroops.values.sum()
        var overflowDead = 0

        for ((unitId, addWounded) in gameSlgBattleSettleAsk.woundedTroopsMap) {
            if (addWounded <= 0) {
                continue
            }
            val freeCapacity = (hospitalCapacity - currentWoundedTotal).coerceAtLeast(0)
            val admittedCount = minOf(freeCapacity, addWounded)
            val deadCount = addWounded - admittedCount
            if (admittedCount > 0) {
                nextWoundedTroops[unitId] = (nextWoundedTroops[unitId] ?: 0) + admittedCount
                currentWoundedTotal += admittedCount
            }
            overflowDead += deadCount
        }

        // 2. 更新伤兵与累计击杀，发放战利品并结算英雄实战经验
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            slgData = slgPlayerData.copy(
                woundedTroops = nextWoundedTroops,
                totalKills = slgPlayerData.totalKills + gameSlgBattleSettleAsk.killsDelta.coerceAtLeast(0L),
            ),
        )
        if (gameSlgBattleSettleAsk.rewardItemsCount > 0) {
            itemService.addItems(playerActorState, gameSlgBattleSettleAsk.rewardItemsMap)
        }
        if (gameSlgBattleSettleAsk.heroExpGain > 0) {
            slgHeroManager.grantBattleExp(playerActorState, gameSlgBattleSettleAsk.heroIdsList, gameSlgBattleSettleAsk.heroExpGain)
        }
        // 3. 刷新战力榜、推送内城更新并返回超容阵亡数
        slgCityManager.recalculatePower(playerActorState)
        rankService.syncPlayerRank(playerActorState.dbPlayer)
        playerService.postToClient(
            playerActorState,
            SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(playerActorState)).build(),
        )
        return GameSlgBattleSettleAnswer.newBuilder()
            .setOk(true)
            .setOverflowDead(overflowDead)
            .build()
    }

    /*
     功能：离线兜底处理 SLG 实时战斗结算（伤兵入医院与击杀统计持久化）。
     */
    suspend fun applyOfflineBattleSettle(gameSlgBattleSettleAsk: GameSlgBattleSettleAsk): GameSlgBattleSettleAnswer {
        // 1. 加载离线玩家档案并按医院容量计算伤兵入库与超容阵亡
        val dbPlayer = Db.dbPlayer.findOne(gameSlgBattleSettleAsk.playerId)
            ?: return GameSlgBattleSettleAnswer.newBuilder().setOk(false).build()
        val hospitalCapacity = slgAttrTableManager.buildAttrPanel(dbPlayer).hospitalCap
        val nextWoundedTroops = dbPlayer.slgData.woundedTroops.toMutableMap()
        var currentWoundedTotal = nextWoundedTroops.values.sum()
        var overflowDead = 0
        for ((unitId, addWounded) in gameSlgBattleSettleAsk.woundedTroopsMap) {
            if (addWounded <= 0) continue
            val admittedCount = minOf((hospitalCapacity - currentWoundedTotal).coerceAtLeast(0), addWounded)
            if (admittedCount > 0) {
                nextWoundedTroops[unitId] = (nextWoundedTroops[unitId] ?: 0) + admittedCount
                currentWoundedTotal += admittedCount
            }
            overflowDead += (addWounded - admittedCount)
        }
        // 2. 合并战利品奖励、累加击杀并持久化写回 MongoDB
        val nextItems = dbPlayer.items.toMutableMap()
        for ((itemId, count) in gameSlgBattleSettleAsk.rewardItemsMap) {
            if (count > 0L) {
                nextItems[itemId] = (nextItems[itemId] ?: 0L) + count
            }
        }
        val updatedDbPlayer = dbPlayer.copy(
            items = nextItems,
            slgData = dbPlayer.slgData.copy(
                woundedTroops = nextWoundedTroops,
                totalKills = dbPlayer.slgData.totalKills + gameSlgBattleSettleAsk.killsDelta.coerceAtLeast(0L),
            ),
        )
        Db.dbPlayer.replace(updatedDbPlayer)
        return GameSlgBattleSettleAnswer.newBuilder()
            .setOk(true)
            .setOverflowDead(overflowDead)
            .build()
    }

    /*
     功能：处理主城被敌军攻破时的非保护资源掠夺、城墙燃烧与城破随机飞城同步（在线玩家）。
     */
    fun applyCityPlundered(playerActorState: PlayerActorState, gameSlgCityPlunderedAsk: GameSlgCityPlunderedAsk): GameSlgCityPlunderedAnswer {
        // 1. 若属于城破强制随机飞城，则直接重置主城坐标、城墙耐久与燃烧状态并推送快照
        if (gameSlgCityPlunderedAsk.forcedRelocated) {
            val resetWallHp = gameSlgCityPlunderedAsk.resetWallHp.coerceAtLeast(1000)
            playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
                slgData = playerActorState.dbPlayer.slgData.copy(
                    cityX = gameSlgCityPlunderedAsk.newCityX,
                    cityY = gameSlgCityPlunderedAsk.newCityY,
                    wallHp = resetWallHp,
                    burnEndTimeMs = 0L,
                    shieldEndTimeMs = 0L,
                ),
            )
            playerService.postToClient(
                playerActorState,
                SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(playerActorState)).build(),
            )
            return GameSlgCityPlunderedAnswer.newBuilder()
                .setOk(true)
                .setWallZeroed(true)
                .build()
        }
        // 2. 按仓库保护上限与掠夺负重扣除可掠夺的非保护资源
        val dbPlayer = playerActorState.dbPlayer
        val protectCapacity = slgAttrTableManager.buildAttrPanel(dbPlayer).warehouseProtectCap
        var remainingCapacity = gameSlgCityPlunderedAsk.plunderCap.coerceAtLeast(0L)
        val plunderMap = LinkedHashMap<Int, Long>()
        for (resourceItemId in listOf(
            ItemConfigModule.ITEM_SLG_FOOD,
            ItemConfigModule.ITEM_SLG_WOOD,
            ItemConfigModule.ITEM_SLG_STONE,
            ItemConfigModule.ITEM_SLG_GOLD,
        )) {
            if (remainingCapacity <= 0L) break
            val ownedCount = itemService.getItemCount(playerActorState, resourceItemId)
            val lootableCount = (ownedCount - protectCapacity).coerceAtLeast(0L)
            val plunderAmount = minOf(lootableCount, remainingCapacity)
            if (plunderAmount > 0L) {
                plunderMap[resourceItemId] = plunderAmount
                remainingCapacity -= plunderAmount
            }
        }
        if (plunderMap.isNotEmpty()) {
            itemService.costItems(playerActorState, plunderMap)
        }
        // 3. 扣减城墙耐久、刷新燃烧截止时间并推送主城快照与实际掠夺清单
        val nextWallHp = (playerActorState.dbPlayer.slgData.wallHp - gameSlgCityPlunderedAsk.wallDamage).coerceAtLeast(0)
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            slgData = playerActorState.dbPlayer.slgData.copy(
                wallHp = nextWallHp,
                burnEndTimeMs = maxOf(playerActorState.dbPlayer.slgData.burnEndTimeMs, gameSlgCityPlunderedAsk.burnEndTimeMs),
            ),
        )
        playerService.postToClient(
            playerActorState,
            SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(playerActorState)).build(),
        )
        return GameSlgCityPlunderedAnswer.newBuilder()
            .setOk(true)
            .putAllPlundered(plunderMap)
            .setWallZeroed(nextWallHp <= 0)
            .build()
    }

    /*
     功能：守城玩家离线时直接更新 MongoDB 的被掠夺资源、城墙燃烧耐久与城破飞城坐标兜底。
     */
    suspend fun applyOfflineCityPlundered(gameSlgCityPlunderedAsk: GameSlgCityPlunderedAsk): GameSlgCityPlunderedAnswer {
        // 1. 加载离线守城玩家主档，若属于城破飞城则直接重置坐标与城墙并落库
        val dbPlayer = Db.dbPlayer.findOne(gameSlgCityPlunderedAsk.defenderPlayerId)
            ?: return GameSlgCityPlunderedAnswer.newBuilder().setOk(false).build()
        if (gameSlgCityPlunderedAsk.forcedRelocated) {
            val resetWallHp = gameSlgCityPlunderedAsk.resetWallHp.coerceAtLeast(1000)
            val updatedDbPlayer = dbPlayer.copy(
                slgData = dbPlayer.slgData.copy(
                    cityX = gameSlgCityPlunderedAsk.newCityX,
                    cityY = gameSlgCityPlunderedAsk.newCityY,
                    wallHp = resetWallHp,
                    burnEndTimeMs = 0L,
                    shieldEndTimeMs = 0L,
                ),
            )
            Db.dbPlayer.replace(updatedDbPlayer)
            return GameSlgCityPlunderedAnswer.newBuilder()
                .setOk(true)
                .setWallZeroed(true)
                .build()
        }
        // 2. 按仓库保护上限与掠夺负重扣减离线玩家的非保护资源
        val protectCapacity = slgAttrTableManager.buildAttrPanel(dbPlayer).warehouseProtectCap
        var remainingCapacity = gameSlgCityPlunderedAsk.plunderCap.coerceAtLeast(0L)
        val plunderMap = LinkedHashMap<Int, Long>()
        val nextItems = dbPlayer.items.toMutableMap()
        for (resourceItemId in listOf(
            ItemConfigModule.ITEM_SLG_FOOD,
            ItemConfigModule.ITEM_SLG_WOOD,
            ItemConfigModule.ITEM_SLG_STONE,
            ItemConfigModule.ITEM_SLG_GOLD,
        )) {
            if (remainingCapacity <= 0L) {
                break
            }
            val ownedCount = nextItems[resourceItemId] ?: 0L
            val lootableCount = (ownedCount - protectCapacity).coerceAtLeast(0L)
            val plunderAmount = minOf(lootableCount, remainingCapacity)
            if (plunderAmount > 0L) {
                plunderMap[resourceItemId] = plunderAmount
                nextItems[resourceItemId] = (ownedCount - plunderAmount).coerceAtLeast(0L)
                remainingCapacity -= plunderAmount
            }
        }
        // 3. 更新城墙耐久与燃烧状态并持久化写回 MongoDB
        val nextWallHp = (dbPlayer.slgData.wallHp - gameSlgCityPlunderedAsk.wallDamage).coerceAtLeast(0)
        val updatedDbPlayer = dbPlayer.copy(
            items = nextItems,
            slgData = dbPlayer.slgData.copy(
                wallHp = nextWallHp,
                burnEndTimeMs = maxOf(dbPlayer.slgData.burnEndTimeMs, gameSlgCityPlunderedAsk.burnEndTimeMs),
            ),
        )
        Db.dbPlayer.replace(updatedDbPlayer)
        return GameSlgCityPlunderedAnswer.newBuilder()
            .setOk(true)
            .putAllPlundered(plunderMap)
            .setWallZeroed(nextWallHp <= 0)
            .build()
    }
}
