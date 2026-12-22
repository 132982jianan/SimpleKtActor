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
import game.game.modules.player.model.Player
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
        val routeAnswer = Cluster.callCenter { stub ->
            stub.slgResolveMapNode(
                CenterSlgResolveMapNodeAsk.newBuilder()
                    .setMapId(mapId)
                    .build(),
            )
        }
        if (routeAnswer != null && routeAnswer.found && routeAnswer.slgNodeId > 0) {
            return NodeId(routeAnswer.slgNodeId)
        }
        // 2. 路由未命中时从 Nacos 存活 SLG 节点中按 mapId 直连或兜底选取最大编号节点
        val allSlgNodes = NacosServiceDiscovery.getNodes(NodeKind.slg)
        if (allSlgNodes.isEmpty()) {
            return null
        }
        // 常规服默认 mapId == nodeId，跨服 KvK 地图 10001 默认路由到编号最大的 slg 节点
        val direct = allSlgNodes[NodeId(mapId)]
        if (direct != null) {
            return direct.nodeId
        }
        return allSlgNodes.keys.maxByOrNull { it.id }
    }

    /*
     功能：确保玩家在当前所属大地图拥有主城（含永久迁服孤儿城 slgCityObjId==0 登录自愈与新角首登建城）。
     */
    suspend fun ensureCitySpawned(player: Player): Boolean {
        // 1. 初始化内城档案并判断当前地图是否缺失主城实体
        slgCityManager.ensureInitialized(player)
        val db = player.dbPlayer
        val mapId = db.effectiveMapId
        val needSpawn = if (mapId == db.sectorId) {
            db.slgCityObjId <= 0L
        } else {
            db.crossCityObjId <= 0L
        }
        if (!needSpawn) {
            return true
        }
        // 2. 向对应 SLG 节点发起建城 RPC 请求分配安全区落点
        val slgNodeId = resolveSlgNodeId(mapId) ?: return false
        val wallLevel = db.slgData.buildings[13]?.level ?: 1
        val maxWallHp = SlgBuildingConfigModule.getConfig(13, wallLevel)?.wallHp ?: 5000
        val answer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.spawnCity(
                SlgSpawnCityAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(db._id)
                    .setNickname(db.nickname)
                    .setCastleLevel(db.slgData.castleLevel)
                    .setPower(db.slgData.totalPower)
                    .setGuildId(db.guildId)
                    .setGuildName(db.guildName)
                    .setHomeSectorId(db.sectorId)
                    .setSpawnZoneMode(if (mapId == db.sectorId) 0 else 1)
                    .setShieldEndTimeMs(db.slgData.shieldEndTimeMs)
                    .setWallHp(db.slgData.wallHp)
                    .setMaxWallHp(maxWallHp)
                    .build(),
            )
        } ?: return false
        if (answer.code != ErrorCode.ErrOk || answer.cityObjId <= 0L) {
            return false
        }
        // 3. 回写主城实体 ID 与最新大地图坐标至玩家主档
        player.dbPlayer = if (mapId == db.sectorId) {
            player.dbPlayer.copy(
                slgCityObjId = answer.cityObjId,
                slgData = player.dbPlayer.slgData.copy(cityX = answer.x, cityY = answer.y),
            )
        } else {
            player.dbPlayer.copy(
                crossCityObjId = answer.cityObjId,
                slgData = player.dbPlayer.slgData.copy(cityX = answer.x, cityY = answer.y),
            )
        }
        return true
    }

    /*
     功能：将内城最新等级、护盾、战力与联盟归属异步同步至当前所在 SLG 节点的主城实体。
     */
    suspend fun syncCityStateToSlg(player: Player) {
        // 1. 解析玩家当前地图所在 SLG 节点与城墙上限配置
        val db = player.dbPlayer
        val mapId = db.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId) ?: return
        val wallLevel = db.slgData.buildings[13]?.level ?: 1
        val maxWallHp = SlgBuildingConfigModule.getConfig(13, wallLevel)?.wallHp ?: 5000
        // 2. 异步推送城堡等级、战力、联盟、护盾与城墙耐久至 SLG 节点
        Cluster.postSlgMap(slgNodeId) { stub ->
            stub.syncCityState(
                SlgSyncCityStateAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(db._id)
                    .setCastleLevel(db.slgData.castleLevel)
                    .setPower(db.slgData.totalPower)
                    .setGuildId(db.guildId)
                    .setGuildName(db.guildName)
                    .setShieldEndTimeMs(db.slgData.shieldEndTimeMs)
                    .setWallHp(db.slgData.wallHp)
                    .setMaxWallHp(maxWallHp)
                    .build(),
            )
        }
    }

    /*
     功能：登录时核对玩家在 SLG 节点的活跃部队，修复极端异常断电残留的幽灵英雄锁定。
     */
    suspend fun reconcilePlayerTroopsOnLogin(player: Player) {
        // 1. 仅当本地残留活跃部队记录或英雄锁定态时向 SLG 节点发起对账
        val db = player.dbPlayer
        if (db.slgData.activeTroopIds.isEmpty() && db.slgData.heroes.values.none { it.deployedTroopId > 0L }) {
            return
        }
        val mapId = db.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId) ?: return
        val busy = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.checkPlayerBusy(
                SlgCheckPlayerBusyAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(db._id)
                    .build(),
            )
        } ?: return
        // 2. 若远端确认已无活跃行军或集结，则自动解锁全部残留的英雄锁定与队列记录
        if (busy.activeTroopCount == 0 && busy.activeRallyCount == 0) {
            val releasedHeroes = db.slgData.heroes.mapValues { (_, hero) ->
                if (hero.deployedTroopId != 0L) hero.copy(deployedTroopId = 0L) else hero
            }
            player.dbPlayer = db.copy(
                slgData = db.slgData.copy(
                    activeTroopIds = emptyList(),
                    heroes = releasedHeroes,
                ),
            )
            logger.info { "登录对账自动释放无对应在外部队的英雄锁定: playerId=${db._id}" }
        }
    }

    /*
     功能：处理客户端订阅或更新大地图视口（含无极缩放 LOD 切换），并立即推送初始全量快照或远景战略摘要。
     */
    suspend fun handleViewportSubscribe(player: Player, request: SlgViewportSubscribeReq): SlgViewportSubscribeResp {
        // 1. 确保主城已落地并解析目标大地图所在 SLG 节点
        ensureCitySpawned(player)
        val mapId = if (request.mapId > 0) request.mapId else player.dbPlayer.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
            ?: return SlgViewportSubscribeResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        // 2. 向 SLG 节点注册或刷新视口边界与 LOD 缩放层级
        val answer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.subscribeViewport(
                SlgSubscribeViewportAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(player.playerId)
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .setMinX(request.minX)
                    .setMinY(request.minY)
                    .setMaxX(request.maxX)
                    .setMaxY(request.maxY)
                    .setZoomLod(request.zoomLod)
                    .build(),
            )
        } ?: return SlgViewportSubscribeResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        // 3. 推送返回的初始视口快照或宏观战略摘要，并回复订阅结果
        if (answer.code == ErrorCode.ErrOk) {
            if (answer.hasSnapshot()) {
                playerService.postToClient(player, answer.snapshot)
            }
            if (answer.hasMacro() && request.zoomLod >= 2) {
                playerService.postToClient(player, answer.macro)
            }
        }
        return SlgViewportSubscribeResp.newBuilder()
            .setCode(answer.code)
            .setMapId(mapId)
            .build()
    }

    /*
     功能：玩家下线或迁服离开地图时注销视口订阅。
     */
    suspend fun unsubscribeViewport(player: Player, mapId: Int = player.dbPlayer.effectiveMapId) {
        val slgNodeId = resolveSlgNodeId(mapId) ?: return
        Cluster.postSlgMap(slgNodeId) { stub ->
            stub.unsubscribeViewport(
                SlgUnsubscribeViewportAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(player.playerId)
                    .build(),
            )
        }
    }

    /*
     功能：按需查询大地图单个实体详情。
     */
    suspend fun handleObjDetail(player: Player, request: SlgObjDetailReq): SlgObjDetailResp {
        // 1. 解析目标地图对应的 SLG 节点并拉取实体详情
        val mapId = if (request.mapId > 0) request.mapId else player.dbPlayer.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
            ?: return SlgObjDetailResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        val answer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.getObjDetail(
                SlgGetObjDetailAsk.newBuilder()
                    .setMapId(mapId)
                    .setObjId(request.objId)
                    .build(),
            )
        } ?: return SlgObjDetailResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        // 2. 组装实体详情响应返回给客户端
        val builder = SlgObjDetailResp.newBuilder().setCode(answer.code)
        if (answer.hasDetail()) {
            builder.setDetail(answer.detail)
        }
        return builder.build()
    }

    /*
     功能：雷达一键搜索最近野怪/矿点/精英Boss/遗迹。
     */
    suspend fun handleMapSearch(player: Player, request: SlgMapSearchReq): SlgMapSearchResp {
        // 1. 确保主城已落点并解析所在大地图的 SLG 节点
        ensureCitySpawned(player)
        val mapId = player.dbPlayer.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
            ?: return SlgMapSearchResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        // 2. 以主城坐标为圆心向 SLG 节点搜索最近符合条件的地图目标并返回
        val slg = player.dbPlayer.slgData
        val answer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.searchMapObj(
                SlgSearchMapObjAsk.newBuilder()
                    .setMapId(mapId)
                    .setOriginX(slg.cityX)
                    .setOriginY(slg.cityY)
                    .setObjType(request.objType)
                    .setLevel(request.level)
                    .setPlayerId(player.playerId)
                    .build(),
            )
        } ?: return SlgMapSearchResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        val builder = SlgMapSearchResp.newBuilder()
            .setCode(answer.code)
            .setFound(answer.found)
        if (answer.hasTarget()) {
            builder.setTarget(answer.target)
        }
        return builder.build()
    }

    /*
     功能：英雄带兵编队出征（PlayerActor 串行校验与预扣兵力/体力/锁英雄 -> RPC slg 建队 -> 失败原地回滚）。
     */
    suspend fun handleMarchCreate(player: Player, request: SlgMarchCreateReq): SlgMarchCreateResp {
        // 1. 校验非迁服冻结态、结算队列体力，并校验行军队列上限、英雄空闲度、带兵容量与空闲兵力
        if (player.slgMigrating) {
            return SlgMarchCreateResp.newBuilder().setCode(ErrorCode.SlgMigrateBusy).build()
        }
        slgCityManager.settleCompletedQueuesAndStamina(player)
        ensureCitySpawned(player)

        val db = player.dbPlayer
        val slg = db.slgData
        val attrPanel = slgAttrTableManager.buildAttrPanel(db)
        if (slg.activeTroopIds.size >= attrPanel.marchQueueLimit) {
            return SlgMarchCreateResp.newBuilder().setCode(ErrorCode.SlgMarchQueueFull).build()
        }

        val heroIds = request.heroIdsList.distinct()
        if (heroIds.isEmpty() || heroIds.size > 3) {
            return SlgMarchCreateResp.newBuilder().setCode(ErrorCode.SlgHeroRequired).build()
        }
        for (heroId in heroIds) {
            val hero = slg.heroes[heroId]
                ?: return SlgMarchCreateResp.newBuilder().setCode(ErrorCode.SlgHeroNotFound).build()
            if (hero.deployedTroopId > 0L) {
                return SlgMarchCreateResp.newBuilder().setCode(ErrorCode.SlgHeroDeployed).build()
            }
        }

        val unitMap = request.unitId2CountMapMap.filterValues { it > 0 }
        val totalTroops = unitMap.values.sum()
        val leadCap = slgHeroManager.calculateSquadLeadCapacity(player, heroIds)
        if (totalTroops <= 0 || totalTroops > leadCap) {
            return SlgMarchCreateResp.newBuilder().setCode(ErrorCode.SlgTroopNotEnough).build()
        }
        for ((unitId, needCount) in unitMap) {
            val idleCount = slg.idleTroops[unitId] ?: 0
            if (idleCount < needCount) {
                return SlgMarchCreateResp.newBuilder().setCode(ErrorCode.SlgTroopNotEnough).build()
            }
        }

        // 2. 校验并预扣打野/探索体力、联盟商队资源、空闲兵力，并冻结出征战斗属性快照
        // 打野怪或探索奇遇消耗体力
        val staminaCost = when (request.marchType) {
            SlgMarchType.SlgMarchAttackMonster -> 10
            SlgMarchType.SlgMarchExploreDiscovery -> 5
            else -> 0
        }
        if (staminaCost > 0 && slg.stamina < staminaCost) {
            return SlgMarchCreateResp.newBuilder().setCode(ErrorCode.SlgStaminaNotEnough).build()
        }

        // 联盟商队预扣运输资源
        val tradeItems = if (request.marchType == SlgMarchType.SlgMarchAllianceTrade) {
            request.tradeResMapMap.filterValues { it > 0L }
        } else {
            emptyMap()
        }
        if (tradeItems.isNotEmpty() && !itemService.costItems(player, tradeItems)) {
            return SlgMarchCreateResp.newBuilder().setCode(ErrorCode.SlgResourceNotEnough).build()
        }

        val mapId = db.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
        if (slgNodeId == null) {
            if (tradeItems.isNotEmpty()) {
                itemService.addItems(player, tradeItems)
            }
            return SlgMarchCreateResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        }

        // 串行预扣空闲兵力与体力（破盾延后到远端校验建队成功后再执行并同步大地图，避免目标开盾/友方被拒时误破盾）
        val prevSlgData = player.dbPlayer.slgData
        val nextIdle = prevSlgData.idleTroops.toMutableMap()
        for ((unitId, needCount) in unitMap) {
            val left = (nextIdle[unitId] ?: 0) - needCount
            if (left <= 0) {
                nextIdle.remove(unitId)
            } else {
                nextIdle[unitId] = left
            }
        }
        player.dbPlayer = player.dbPlayer.copy(
            slgData = prevSlgData.copy(
                idleTroops = nextIdle,
                stamina = prevSlgData.stamina - staminaCost,
                staminaUpdatedAtMs = GameClock.nowMillis(),
            ),
        )

        val attrSnapshot = slgAttrTableManager.buildBattleAttrSnapshot(player.dbPlayer, heroIds, unitMap)
        val heroProtos = heroIds.mapNotNull { hid ->
            prevSlgData.heroes[hid]?.let { h ->
                SlgHeroBattleProto.newBuilder()
                    .setHeroId(h.heroId)
                    .setLevel(h.level)
                    .setStar(h.star)
                    .setActiveSkillLv(h.activeSkillLv)
                    .setPassiveSkillLv(h.passiveSkillLv)
                    .build()
            }
        }

        // 3. RPC 请求 SLG 节点创建行军部队，失败则原地全量回滚兵力、体力与商队资源
        val answer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.createMarch(
                SlgCreateMarchAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(db._id)
                    .setNickname(db.nickname)
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .setGuildId(db.guildId)
                    .setGuildName(db.guildName)
                    .setHomeSectorId(db.sectorId)
                    .setFromX(prevSlgData.cityX)
                    .setFromY(prevSlgData.cityY)
                    .setRequest(request)
                    .setAttrSnapshot(slgAttrTableManager.toProto(attrSnapshot))
                    .addAllHeroes(heroProtos)
                    .build(),
            )
        }

        if (answer == null || answer.code != ErrorCode.ErrOk || !answer.hasTroop()) {
            // 远端建队失败，原地 100% 回滚预扣兵力、体力与运输资源
            player.dbPlayer = player.dbPlayer.copy(slgData = prevSlgData)
            if (tradeItems.isNotEmpty()) {
                itemService.addItems(player, tradeItems)
            }
            return SlgMarchCreateResp.newBuilder()
                .setCode(answer?.code ?: ErrorCode.SlgMapNodeUnavailable)
                .build()
        }

        // 4. 锁定出征英雄、记录活跃部队 ID，若为主动 PvP 则破除和平护盾并推送最新内城快照
        val troopId = answer.troop.troopId
        val lockedHeroes = player.dbPlayer.slgData.heroes.toMutableMap()
        for (heroId in heroIds) {
            val h = lockedHeroes[heroId]
            if (h != null) {
                lockedHeroes[heroId] = h.copy(deployedTroopId = troopId)
            }
        }
        val nowMs = GameClock.nowMillis()
        // 主动对其他玩家发起 PvP（攻城/截击部队/集结攻城）立即破除自身和平护盾；打野怪/采矿/探索绝不破盾
        val isPvpMarch = request.marchType == SlgMarchType.SlgMarchAttackCity ||
            request.marchType == SlgMarchType.SlgMarchAttackTroop ||
            request.marchType == SlgMarchType.SlgMarchRallyStart
        val shieldBroken = isPvpMarch && player.dbPlayer.slgData.shieldEndTimeMs > nowMs
        player.dbPlayer = player.dbPlayer.copy(
            slgData = player.dbPlayer.slgData.copy(
                heroes = lockedHeroes,
                activeTroopIds = player.dbPlayer.slgData.activeTroopIds + troopId,
                shieldEndTimeMs = if (shieldBroken) 0L else player.dbPlayer.slgData.shieldEndTimeMs,
            ),
        )
        if (shieldBroken) {
            syncCityStateToSlg(player)
        }
        playerService.postToClient(
            player,
            SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(player)).build(),
        )
        return SlgMarchCreateResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setTroop(answer.troop)
            .build()
    }

    /*
     功能：转发自由行军中途改道、战中走位拉扯、切集火目标或野外扎营指令至 SLG 节点。
     */
    suspend fun handleMarchRedirect(player: Player, request: SlgMarchRedirectReq): SlgMarchRedirectResp {
        // 1. 解析当前大地图 SLG 节点并转发自由行军改道指令
        val mapId = player.dbPlayer.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
            ?: return SlgMarchRedirectResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        val answer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.redirectMarch(
                SlgRedirectMarchAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(player.playerId)
                    .setRequest(request)
                    .build(),
            )
        } ?: return SlgMarchRedirectResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        // 2. 组装改道后的最新部队状态并返回
        val builder = SlgMarchRedirectResp.newBuilder().setCode(answer.code)
        if (answer.hasTroop()) {
            builder.setTroop(answer.troop)
        }
        return builder.build()
    }

    /*
     功能：消耗行军加速卷轴缩短目标在外部队剩余行军时间。
     */
    suspend fun handleMarchSpeedup(player: Player, request: SlgMarchSpeedupReq): SlgMarchSpeedupResp {
        // 1. 预扣行军加速道具并解析目标大地图所在 SLG 节点
        val itemId = if (request.itemId > 0) request.itemId else SlgConfigModule.ITEM_MARCH_SPEEDUP
        if (!itemService.costItems(player, mapOf(itemId to 1L))) {
            return SlgMarchSpeedupResp.newBuilder().setCode(ErrorCode.ItemNotEnough).build()
        }
        val mapId = player.dbPlayer.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
        if (slgNodeId == null) {
            itemService.addItems(player, mapOf(itemId to 1L))
            return SlgMarchSpeedupResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        }
        // 2. 请求 SLG 节点缩减行军时间，失败则原地退还预扣道具
        val answer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.speedupMarch(
                SlgSpeedupMarchAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(player.playerId)
                    .setTroopId(request.troopId)
                    .setReduceRatioBp(2500)
                    .build(),
            )
        }
        if (answer == null || answer.code != ErrorCode.ErrOk) {
            itemService.addItems(player, mapOf(itemId to 1L))
            return SlgMarchSpeedupResp.newBuilder()
                .setCode(answer?.code ?: ErrorCode.SlgMapNodeUnavailable)
                .build()
        }
        // 3. 组装加速后的最新部队信息并返回
        val builder = SlgMarchSpeedupResp.newBuilder().setCode(ErrorCode.ErrOk)
        if (answer.hasTroop()) {
            builder.setTroop(answer.troop)
        }
        return builder.build()
    }

    /*
     功能：召回指定在外部队或令交战中部队脱战撤离返城。
     */
    suspend fun handleMarchRecall(player: Player, request: SlgMarchRecallReq): SlgMarchRecallResp {
        // 1. 解析当前大地图 SLG 节点并转发部队召回请求
        val mapId = player.dbPlayer.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
            ?: return SlgMarchRecallResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        val answer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.recallMarch(
                SlgRecallMarchAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(player.playerId)
                    .setTroopId(request.troopId)
                    .build(),
            )
        } ?: return SlgMarchRecallResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        // 2. 组装返城部队响应并返回
        val builder = SlgMarchRecallResp.newBuilder().setCode(answer.code)
        if (answer.hasTroop()) {
            builder.setTroop(answer.troop)
        }
        return builder.build()
    }

    /*
     功能：派出高速斥候侦查大地图目标（不占主战队列与英雄）。
     */
    suspend fun handleScout(player: Player, request: SlgScoutReq): SlgScoutResp {
        // 1. 确保主城已落地并请求 SLG 节点派出高速斥候
        ensureCitySpawned(player)
        val db = player.dbPlayer
        val mapId = db.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
            ?: return SlgScoutResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        val answer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.createScout(
                SlgCreateScoutAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(db._id)
                    .setNickname(db.nickname)
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .setGuildId(db.guildId)
                    .setFromX(db.slgData.cityX)
                    .setFromY(db.slgData.cityY)
                    .setRequest(request)
                    .build(),
            )
        } ?: return SlgScoutResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        val builder = SlgScoutResp.newBuilder().setCode(answer.code)
        if (answer.hasTroop()) {
            builder.setTroop(answer.troop)
        }
        // 2. 若侦查目标为其他玩家主城且自身有护盾，则主动破盾并同步大地图与客户端
        // 侦查其他玩家主城也会主动破除自身和平护盾（侦查野怪/矿点不破盾）
        if (answer.code == ErrorCode.ErrOk && request.targetObjId > 0L && player.dbPlayer.slgData.shieldEndTimeMs > GameClock.nowMillis()) {
            val detailResp = runCatching {
                Cluster.callSlgMap(slgNodeId) { stub ->
                    stub.getObjDetail(
                        SlgGetObjDetailAsk.newBuilder()
                            .setMapId(mapId)
                            .setObjId(request.targetObjId)
                            .build(),
                    )
                }
            }.getOrNull()
            val targetBrief = if (detailResp != null && detailResp.hasDetail()) detailResp.detail.brief else null
            if (targetBrief != null &&
                targetBrief.objType == SlgMapObjType.SlgMapObjCity &&
                targetBrief.ownerPlayerId != db._id
            ) {
                player.dbPlayer = player.dbPlayer.copy(
                    slgData = player.dbPlayer.slgData.copy(shieldEndTimeMs = 0L),
                )
                syncCityStateToSlg(player)
                playerService.postToClient(
                    player,
                    SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(player)).build(),
                )
            }
        }
        return builder.build()
    }

    /*
     功能：执行主城随机/定点/新手迁城（校验无在外部队并预扣对应迁城令，失败回滚）。
     */
    suspend fun handleCityRelocate(player: Player, request: SlgCityRelocateReq): SlgCityRelocateResp {
        // 1. 校验非迁服冻结态、无在外部队并按迁城模式预扣对应迁城令
        if (player.slgMigrating) {
            return SlgCityRelocateResp.newBuilder().setCode(ErrorCode.SlgMigrateBusy).build()
        }
        if (player.dbPlayer.slgData.activeTroopIds.isNotEmpty()) {
            return SlgCityRelocateResp.newBuilder().setCode(ErrorCode.SlgRelocateHasMarch).build()
        }
        val itemId = when (request.relocateMode) {
            1 -> SlgConfigModule.ITEM_RELOCATE_RANDOM
            2 -> SlgConfigModule.ITEM_RELOCATE_TARGET
            3 -> SlgConfigModule.ITEM_RELOCATE_NOVICE
            else -> return SlgCityRelocateResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }
        if (!itemService.costItems(player, mapOf(itemId to 1L))) {
            return SlgCityRelocateResp.newBuilder().setCode(ErrorCode.SlgRelocateItemNotEnough).build()
        }
        // 2. 请求 SLG 节点执行大地图迁城，失败则全额退还预扣道具
        val mapId = player.dbPlayer.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
        if (slgNodeId == null) {
            itemService.addItems(player, mapOf(itemId to 1L))
            return SlgCityRelocateResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        }
        val answer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.relocateCity(
                SlgRelocateCityAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(player.playerId)
                    .setRelocateMode(request.relocateMode)
                    .setTargetX(request.targetX)
                    .setTargetY(request.targetY)
                    .build(),
            )
        }
        if (answer == null || answer.code != ErrorCode.ErrOk) {
            itemService.addItems(player, mapOf(itemId to 1L))
            return SlgCityRelocateResp.newBuilder()
                .setCode(answer?.code ?: ErrorCode.SlgMapNodeUnavailable)
                .build()
        }
        // 3. 回写新主城坐标、推送内城更新并返回迁城结果
        player.dbPlayer = player.dbPlayer.copy(
            slgData = player.dbPlayer.slgData.copy(cityX = answer.newX, cityY = answer.newY),
        )
        playerService.postToClient(
            player,
            SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(player)).build(),
        )
        return SlgCityRelocateResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setNewX(answer.newX)
            .setNewY(answer.newY)
            .build()
    }

    /*
     功能：查询联盟待帮助队列列表。
     */
    suspend fun handleGuildHelpList(player: Player): SlgGuildHelpListResp {
        // 1. 校验玩家已加入联盟
        if (player.dbPlayer.guildId <= 0L) {
            return SlgGuildHelpListResp.newBuilder().setCode(ErrorCode.SlgGuildRequired).build()
        }
        // 2. 向 Center 查询联盟待帮助队列列表并返回
        val answer = Cluster.callCenter { stub ->
            stub.slgGuildHelpOp(
                CenterSlgGuildHelpOpAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setNickname(player.dbPlayer.nickname)
                    .setOpType(0)
                    .build(),
            )
        } ?: return SlgGuildHelpListResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        return SlgGuildHelpListResp.newBuilder()
            .setCode(answer.code)
            .addAllItems(answer.itemsList)
            .build()
    }

    /*
     功能：向联盟发起己方队列求助或一键帮助全部盟友。
     */
    suspend fun handleGuildHelpClick(player: Player, request: SlgGuildHelpClickReq): SlgGuildHelpClickResp {
        // 1. 校验联盟归属；若为发起求助则校验目标队列存在并提取队列信息
        if (player.dbPlayer.guildId <= 0L) {
            return SlgGuildHelpClickResp.newBuilder().setCode(ErrorCode.SlgGuildRequired).build()
        }
        val opType = if (request.requestHelp) 1 else 2
        var queueType = 0
        var maxHelpCount = 5
        if (request.requestHelp) {
            val targetQueue = player.dbPlayer.slgData.queues.firstOrNull { it.queueId == request.queueId }
                ?: return SlgGuildHelpClickResp.newBuilder().setCode(ErrorCode.SlgQueueNotFound).build()
            queueType = targetQueue.queueType
            maxHelpCount = targetQueue.maxHelpCount
        }
        // 2. 调用 Center 执行发布求助或一键帮助盟友
        val answer = Cluster.callCenter { stub ->
            stub.slgGuildHelpOp(
                CenterSlgGuildHelpOpAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setNickname(player.dbPlayer.nickname)
                    .setOpType(opType)
                    .setQueueId(request.queueId)
                    .setQueueType(queueType)
                    .setMaxHelpCount(maxHelpCount)
                    .build(),
            )
        } ?: return SlgGuildHelpClickResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        // 3. 若发起求助成功则标记本地队列已求助并返回帮助计数
        if (answer.code == ErrorCode.ErrOk && request.requestHelp) {
            val updatedQueues = player.dbPlayer.slgData.queues.map { q ->
                if (q.queueId == request.queueId) q.copy(helpRequested = true) else q
            }
            player.dbPlayer = player.dbPlayer.copy(
                slgData = player.dbPlayer.slgData.copy(queues = updatedQueues),
            )
        }
        return SlgGuildHelpClickResp.newBuilder()
            .setCode(answer.code)
            .setHelpedCount(answer.helpedCount)
            .build()
    }

    /*
     功能：捐献资源提升联盟科技经验与等级。
     */
    suspend fun handleGuildTechDonate(player: Player, request: SlgGuildTechDonateReq): SlgGuildTechDonateResp {
        // 1. 校验联盟归属并预扣本次捐献所需的基础资源
        if (player.dbPlayer.guildId <= 0L) {
            return SlgGuildTechDonateResp.newBuilder().setCode(ErrorCode.SlgGuildRequired).build()
        }
        val resItemId = if (request.resType in 1001..1004) request.resType else ItemConfigModule.ITEM_SLG_FOOD
        if (!itemService.costItems(player, mapOf(resItemId to 1000L))) {
            return SlgGuildTechDonateResp.newBuilder().setCode(ErrorCode.SlgResourceNotEnough).build()
        }
        // 2. 请求 Center 增加联盟科技经验，失败则退还预扣资源，成功则返回最新科技进度
        val answer = Cluster.callCenter { stub ->
            stub.slgGuildTechDonate(
                CenterSlgGuildTechDonateAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setTechId(request.techId)
                    .setExpGain(200L)
                    .build(),
            )
        }
        if (answer == null || answer.code != ErrorCode.ErrOk) {
            itemService.addItems(player, mapOf(resItemId to 1000L))
            return SlgGuildTechDonateResp.newBuilder()
                .setCode(answer?.code ?: ErrorCode.ErrServerBusy)
                .build()
        }
        return SlgGuildTechDonateResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .putAllGuildTechLevels(answer.guildTechLevelsMap)
            .putAllGuildTechExp(answer.guildTechExpMap)
            .build()
    }

    /*
     功能：在当前大地图放置联盟领地旗帜或联盟要塞。
     */
    suspend fun handleGuildFlagBuild(player: Player, request: SlgGuildFlagBuildReq): SlgGuildFlagBuildResp {
        // 1. 校验联盟归属并解析当前大地图所在 SLG 节点
        val db = player.dbPlayer
        if (db.guildId <= 0L) {
            return SlgGuildFlagBuildResp.newBuilder().setCode(ErrorCode.SlgGuildRequired).build()
        }
        val mapId = db.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
            ?: return SlgGuildFlagBuildResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        // 2. 请求 SLG 节点在指定坐标建造联盟旗帜或要塞并返回实体 ID
        val answer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.buildGuildFlag(
                SlgBuildGuildFlagAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(db._id)
                    .setGuildId(db.guildId)
                    .setGuildName(db.guildName)
                    .setObjType(
                        if (request.objType == SlgMapObjType.SlgMapObjAllianceFort) {
                            SlgMapObjType.SlgMapObjAllianceFort
                        } else {
                            SlgMapObjType.SlgMapObjAllianceFlag
                        },
                    )
                    .setX(request.x)
                    .setY(request.y)
                    .build(),
            )
        } ?: return SlgGuildFlagBuildResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        return SlgGuildFlagBuildResp.newBuilder()
            .setCode(answer.code)
            .setObjId(answer.objId)
            .build()
    }

    /*
     功能：查询本联盟在当前大地图的活跃集结列表。
     */
    suspend fun handleRallyList(player: Player): SlgRallyListResp {
        // 1. 校验联盟归属并解析当前大地图所在 SLG 节点
        val db = player.dbPlayer
        if (db.guildId <= 0L) {
            return SlgRallyListResp.newBuilder().setCode(ErrorCode.SlgGuildRequired).build()
        }
        val mapId = db.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
            ?: return SlgRallyListResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        // 2. 向 SLG 节点查询本联盟当前活跃集结列表并返回
        val answer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.listRallies(
                SlgListRalliesAsk.newBuilder()
                    .setMapId(mapId)
                    .setGuildId(db.guildId)
                    .build(),
            )
        } ?: return SlgRallyListResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        return SlgRallyListResp.newBuilder()
            .setCode(answer.code)
            .addAllRallies(answer.ralliesList)
            .build()
    }

    /*
     功能：发起联盟集结（校验联盟归属、串行预扣队长兵力与锁将 -> RPC slg 创建 SlgRallyActor -> 失败原地回滚）。
     */
    suspend fun handleRallyCreate(player: Player, request: SlgRallyCreateReq): SlgRallyCreateResp {
        // 1. 校验联盟归属、出战英雄空闲态与城内空闲兵力充足
        val db = player.dbPlayer
        if (db.guildId <= 0L) {
            return SlgRallyCreateResp.newBuilder().setCode(ErrorCode.SlgGuildRequired).build()
        }
        ensureCitySpawned(player)
        val heroIds = request.heroIdsList.distinct()
        val unitMap = request.unitId2CountMapMap.filterValues { it > 0 }
        val slg = db.slgData
        if (heroIds.isEmpty() || unitMap.values.sum() <= 0) {
            return SlgRallyCreateResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }
        for (hid in heroIds) {
            val h = slg.heroes[hid] ?: return SlgRallyCreateResp.newBuilder().setCode(ErrorCode.SlgHeroNotFound).build()
            if (h.deployedTroopId > 0L) {
                return SlgRallyCreateResp.newBuilder().setCode(ErrorCode.SlgHeroDeployed).build()
            }
        }
        for ((uid, cnt) in unitMap) {
            if ((slg.idleTroops[uid] ?: 0) < cnt) {
                return SlgRallyCreateResp.newBuilder().setCode(ErrorCode.SlgTroopNotEnough).build()
            }
        }
        // 2. 串行预扣队长兵力、计算集结容量上限并冻结战斗属性快照
        val mapId = db.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
            ?: return SlgRallyCreateResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()

        val prevSlg = player.dbPlayer.slgData
        val nextIdle = prevSlg.idleTroops.toMutableMap()
        for ((uid, cnt) in unitMap) {
            val left = (nextIdle[uid] ?: 0) - cnt
            if (left <= 0) nextIdle.remove(uid) else nextIdle[uid] = left
        }
        player.dbPlayer = player.dbPlayer.copy(slgData = prevSlg.copy(idleTroops = nextIdle))
        val attrSnapshot = slgAttrTableManager.buildBattleAttrSnapshot(player.dbPlayer, heroIds, unitMap)
        val heroProtos = heroIds.mapNotNull { hid ->
            prevSlg.heroes[hid]?.let { h ->
                SlgHeroBattleProto.newBuilder()
                    .setHeroId(h.heroId)
                    .setLevel(h.level)
                    .setStar(h.star)
                    .setActiveSkillLv(h.activeSkillLv)
                    .setPassiveSkillLv(h.passiveSkillLv)
                    .build()
            }
        }
        val warHallLv = prevSlg.buildings[14]?.level ?: 1
        val maxRallyTroops = 20000 + warHallLv * 15000

        // 3. 请求 SLG 节点创建联盟集结，失败则原地回滚，成功则锁定英雄并登记活跃集结
        val answer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.createRally(
                SlgCreateRallyAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(db._id)
                    .setNickname(db.nickname)
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .setGuildId(db.guildId)
                    .setGuildName(db.guildName)
                    .setHomeSectorId(db.sectorId)
                    .setFromX(prevSlg.cityX)
                    .setFromY(prevSlg.cityY)
                    .setMaxTroops(maxRallyTroops)
                    .setRequest(request)
                    .setAttrSnapshot(slgAttrTableManager.toProto(attrSnapshot))
                    .addAllHeroes(heroProtos)
                    .build(),
            )
        }
        if (answer == null || answer.code != ErrorCode.ErrOk || !answer.hasRally()) {
            player.dbPlayer = player.dbPlayer.copy(slgData = prevSlg)
            return SlgRallyCreateResp.newBuilder()
                .setCode(answer?.code ?: ErrorCode.SlgMapNodeUnavailable)
                .build()
        }
        val rallyId = answer.rally.rallyId
        val lockedHeroes = player.dbPlayer.slgData.heroes.toMutableMap()
        for (hid in heroIds) {
            lockedHeroes[hid]?.let { lockedHeroes[hid] = it.copy(deployedTroopId = rallyId) }
        }
        player.dbPlayer = player.dbPlayer.copy(
            slgData = player.dbPlayer.slgData.copy(
                heroes = lockedHeroes,
                activeTroopIds = player.dbPlayer.slgData.activeTroopIds + rallyId,
            ),
        )
        return SlgRallyCreateResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setRally(answer.rally)
            .build()
    }

    /*
     功能：派兵加入指定联盟集结（串行预扣兵力与锁将 -> RPC slg -> 失败回滚）。
     */
    suspend fun handleRallyJoin(player: Player, request: SlgRallyJoinReq): SlgRallyJoinResp {
        // 1. 校验联盟归属、出战英雄空闲态与城内空闲兵力充足
        val db = player.dbPlayer
        if (db.guildId <= 0L) {
            return SlgRallyJoinResp.newBuilder().setCode(ErrorCode.SlgGuildRequired).build()
        }
        ensureCitySpawned(player)
        val heroIds = request.heroIdsList.distinct()
        val unitMap = request.unitId2CountMapMap.filterValues { it > 0 }
        val slg = db.slgData
        if (heroIds.isEmpty() || unitMap.values.sum() <= 0) {
            return SlgRallyJoinResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }
        for (hid in heroIds) {
            val h = slg.heroes[hid] ?: return SlgRallyJoinResp.newBuilder().setCode(ErrorCode.SlgHeroNotFound).build()
            if (h.deployedTroopId > 0L) {
                return SlgRallyJoinResp.newBuilder().setCode(ErrorCode.SlgHeroDeployed).build()
            }
        }
        for ((uid, cnt) in unitMap) {
            if ((slg.idleTroops[uid] ?: 0) < cnt) {
                return SlgRallyJoinResp.newBuilder().setCode(ErrorCode.SlgTroopNotEnough).build()
            }
        }
        // 2. 串行预扣支援兵力并冻结本队战斗属性快照
        val mapId = db.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
            ?: return SlgRallyJoinResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()

        val prevSlg = player.dbPlayer.slgData
        val nextIdle = prevSlg.idleTroops.toMutableMap()
        for ((uid, cnt) in unitMap) {
            val left = (nextIdle[uid] ?: 0) - cnt
            if (left <= 0) nextIdle.remove(uid) else nextIdle[uid] = left
        }
        player.dbPlayer = player.dbPlayer.copy(slgData = prevSlg.copy(idleTroops = nextIdle))
        val attrSnapshot = slgAttrTableManager.buildBattleAttrSnapshot(player.dbPlayer, heroIds, unitMap)
        val heroProtos = heroIds.mapNotNull { hid ->
            prevSlg.heroes[hid]?.let { h ->
                SlgHeroBattleProto.newBuilder()
                    .setHeroId(h.heroId)
                    .setLevel(h.level)
                    .setStar(h.star)
                    .setActiveSkillLv(h.activeSkillLv)
                    .setPassiveSkillLv(h.passiveSkillLv)
                    .build()
            }
        }
        // 3. 请求 SLG 节点加入集结，失败则原地回滚，成功则锁定英雄并登记活跃集结
        val answer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.joinRally(
                SlgJoinRallyAsk.newBuilder()
                    .setMapId(mapId)
                    .setPlayerId(db._id)
                    .setNickname(db.nickname)
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .setGuildId(db.guildId)
                    .setHomeSectorId(db.sectorId)
                    .setFromX(prevSlg.cityX)
                    .setFromY(prevSlg.cityY)
                    .setRequest(request)
                    .setAttrSnapshot(slgAttrTableManager.toProto(attrSnapshot))
                    .addAllHeroes(heroProtos)
                    .build(),
            )
        }
        if (answer == null || answer.code != ErrorCode.ErrOk || !answer.hasRally()) {
            player.dbPlayer = player.dbPlayer.copy(slgData = prevSlg)
            return SlgRallyJoinResp.newBuilder()
                .setCode(answer?.code ?: ErrorCode.SlgMapNodeUnavailable)
                .build()
        }
        val rallyId = answer.rally.rallyId
        val lockedHeroes = player.dbPlayer.slgData.heroes.toMutableMap()
        for (hid in heroIds) {
            lockedHeroes[hid]?.let { lockedHeroes[hid] = it.copy(deployedTroopId = rallyId) }
        }
        player.dbPlayer = player.dbPlayer.copy(
            slgData = player.dbPlayer.slgData.copy(
                heroes = lockedHeroes,
                activeTroopIds = player.dbPlayer.slgData.activeTroopIds + rallyId,
            ),
        )
        return SlgRallyJoinResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setRally(answer.rally)
            .build()
    }

    /*
     功能：查询本服或跨服大地图王座奇观、关隘与圣坛归属信息。
     */
    suspend fun handleWonderInfo(player: Player, request: SlgWonderInfoReq): SlgWonderInfoResp {
        val mapId = if (request.mapId > 0) request.mapId else player.dbPlayer.effectiveMapId
        val slgNodeId = resolveSlgNodeId(mapId)
            ?: return SlgWonderInfoResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        val answer = Cluster.callSlgMap(slgNodeId) { stub ->
            stub.getWonderInfo(SlgGetWonderInfoAsk.newBuilder().setMapId(mapId).build())
        } ?: return SlgWonderInfoResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        return answer.response
    }

    /*
     功能：在线处理 SLG 部队归城回写（返还存活兵力、释放英雄锁定、入账采集资源/战利品与英雄实战经验）。
     */
    suspend fun applyOnlineTroopReturn(player: Player, ask: GameSlgTroopReturnAsk): GameSlgTroopReturnAnswer {
        // 1. 返还存活兵力、释放出征英雄锁定并移出活跃部队列表
        slgCityManager.ensureInitialized(player)
        val slg = player.dbPlayer.slgData
        val nextIdle = slg.idleTroops.toMutableMap()
        for ((uid, cnt) in ask.remainTroopsMap) {
            if (cnt > 0) {
                nextIdle[uid] = (nextIdle[uid] ?: 0) + cnt
            }
        }
        val releasedSet = ask.heroIdsList.toSet()
        val nextHeroes = slg.heroes.mapValues { (hid, hero) ->
            if (hid in releasedSet || hero.deployedTroopId == ask.troopId) {
                hero.copy(deployedTroopId = 0L)
            } else {
                hero
            }
        }
        val nextActiveTroops = slg.activeTroopIds.filter { it != ask.troopId }
        player.dbPlayer = player.dbPlayer.copy(
            slgData = slg.copy(
                idleTroops = nextIdle,
                heroes = nextHeroes,
                activeTroopIds = nextActiveTroops,
            ),
        )
        // 2. 发放采集资源或战利品道具，并结算参战英雄实战经验
        if (ask.gainedItemsCount > 0) {
            itemService.addItems(player, ask.gainedItemsMap)
        }
        if (ask.heroExpGain > 0) {
            slgHeroManager.grantBattleExp(player, ask.heroIdsList, ask.heroExpGain)
        }
        // 3. 重算战力、刷新排行榜并向客户端推送最新内城快照
        slgCityManager.recalculatePower(player)
        rankService.syncPlayerRank(player.dbPlayer)
        playerService.postToClient(
            player,
            SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(player)).build(),
        )
        return GameSlgTroopReturnAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：离线兜底处理 SLG 部队归城（停服重启或玩家离线期间部队回到主城时直接安全写回 MongoDB）。
     */
    suspend fun applyOfflineTroopReturn(ask: GameSlgTroopReturnAsk): GameSlgTroopReturnAnswer {
        // 1. 加载离线玩家档案并合并归城存活兵力、解锁英雄
        val dbPlayer = Db.dbPlayer.findOne(ask.playerId)
            ?: return GameSlgTroopReturnAnswer.newBuilder().setOk(false).build()
        val slg = dbPlayer.slgData
        val nextIdle = slg.idleTroops.toMutableMap()
        for ((uid, cnt) in ask.remainTroopsMap) {
            if (cnt > 0) {
                nextIdle[uid] = (nextIdle[uid] ?: 0) + cnt
            }
        }
        val releasedSet = ask.heroIdsList.toSet()
        val nextHeroes = slg.heroes.mapValues { (hid, hero) ->
            if (hid in releasedSet || hero.deployedTroopId == ask.troopId) {
                hero.copy(deployedTroopId = 0L)
            } else {
                hero
            }
        }
        // 2. 合并采集或战利品物品并持久化写回 MongoDB
        val nextItems = dbPlayer.items.toMutableMap()
        for ((itemId, count) in ask.gainedItemsMap) {
            if (count > 0L) {
                nextItems[itemId] = (nextItems[itemId] ?: 0L) + count
            }
        }
        val updated = dbPlayer.copy(
            items = nextItems,
            slgData = slg.copy(
                idleTroops = nextIdle,
                heroes = nextHeroes,
                activeTroopIds = slg.activeTroopIds.filter { it != ask.troopId },
            ),
        )
        Db.dbPlayer.replace(updated)
        return GameSlgTroopReturnAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：在线处理 SLG 实时战斗结算（重伤兵按医院容量入库、超容转阵亡、累加击杀与战利品）。
     */
    suspend fun applyOnlineBattleSettle(player: Player, ask: GameSlgBattleSettleAsk): GameSlgBattleSettleAnswer {
        // 1. 按医院剩余容量收容重伤兵，超出部分计入溢出阵亡
        slgCityManager.ensureInitialized(player)
        val slg = player.dbPlayer.slgData
        val hospitalCap = slgAttrTableManager.buildAttrPanel(player.dbPlayer).hospitalCap
        val nextWounded = slg.woundedTroops.toMutableMap()
        var currentWoundedTotal = nextWounded.values.sum()
        var overflowDead = 0

        for ((unitId, addWounded) in ask.woundedTroopsMap) {
            if (addWounded <= 0) {
                continue
            }
            val freeCap = (hospitalCap - currentWoundedTotal).coerceAtLeast(0)
            val admitted = minOf(freeCap, addWounded)
            val dead = addWounded - admitted
            if (admitted > 0) {
                nextWounded[unitId] = (nextWounded[unitId] ?: 0) + admitted
                currentWoundedTotal += admitted
            }
            overflowDead += dead
        }

        // 2. 更新伤兵与累计击杀，发放战利品并结算英雄实战经验
        player.dbPlayer = player.dbPlayer.copy(
            slgData = slg.copy(
                woundedTroops = nextWounded,
                totalKills = slg.totalKills + ask.killsDelta.coerceAtLeast(0L),
            ),
        )
        if (ask.rewardItemsCount > 0) {
            itemService.addItems(player, ask.rewardItemsMap)
        }
        if (ask.heroExpGain > 0) {
            slgHeroManager.grantBattleExp(player, ask.heroIdsList, ask.heroExpGain)
        }
        // 3. 刷新战力榜、推送内城更新并返回超容阵亡数
        slgCityManager.recalculatePower(player)
        rankService.syncPlayerRank(player.dbPlayer)
        playerService.postToClient(
            player,
            SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(player)).build(),
        )
        return GameSlgBattleSettleAnswer.newBuilder()
            .setOk(true)
            .setOverflowDead(overflowDead)
            .build()
    }

    /*
     功能：离线兜底处理 SLG 实时战斗结算（伤兵入医院与击杀统计持久化）。
     */
    suspend fun applyOfflineBattleSettle(ask: GameSlgBattleSettleAsk): GameSlgBattleSettleAnswer {
        // 1. 加载离线玩家档案并按医院容量计算伤兵入库与超容阵亡
        val dbPlayer = Db.dbPlayer.findOne(ask.playerId)
            ?: return GameSlgBattleSettleAnswer.newBuilder().setOk(false).build()
        val hospitalCap = slgAttrTableManager.buildAttrPanel(dbPlayer).hospitalCap
        val nextWounded = dbPlayer.slgData.woundedTroops.toMutableMap()
        var currentTotal = nextWounded.values.sum()
        var overflowDead = 0
        for ((unitId, addWounded) in ask.woundedTroopsMap) {
            if (addWounded <= 0) continue
            val admitted = minOf((hospitalCap - currentTotal).coerceAtLeast(0), addWounded)
            if (admitted > 0) {
                nextWounded[unitId] = (nextWounded[unitId] ?: 0) + admitted
                currentTotal += admitted
            }
            overflowDead += (addWounded - admitted)
        }
        // 2. 合并战利品奖励、累加击杀并持久化写回 MongoDB
        val nextItems = dbPlayer.items.toMutableMap()
        for ((itemId, cnt) in ask.rewardItemsMap) {
            if (cnt > 0L) {
                nextItems[itemId] = (nextItems[itemId] ?: 0L) + cnt
            }
        }
        val updated = dbPlayer.copy(
            items = nextItems,
            slgData = dbPlayer.slgData.copy(
                woundedTroops = nextWounded,
                totalKills = dbPlayer.slgData.totalKills + ask.killsDelta.coerceAtLeast(0L),
            ),
        )
        Db.dbPlayer.replace(updated)
        return GameSlgBattleSettleAnswer.newBuilder()
            .setOk(true)
            .setOverflowDead(overflowDead)
            .build()
    }

    /*
     功能：处理主城被敌军攻破时的非保护资源掠夺、城墙燃烧与城破随机飞城同步（在线玩家）。
     */
    fun applyCityPlundered(player: Player, ask: GameSlgCityPlunderedAsk): GameSlgCityPlunderedAnswer {
        // 1. 若属于城破强制随机飞城，则直接重置主城坐标、城墙耐久与燃烧状态并推送快照
        if (ask.forcedRelocated) {
            val resetHp = ask.resetWallHp.coerceAtLeast(1000)
            player.dbPlayer = player.dbPlayer.copy(
                slgData = player.dbPlayer.slgData.copy(
                    cityX = ask.newCityX,
                    cityY = ask.newCityY,
                    wallHp = resetHp,
                    burnEndTimeMs = 0L,
                    shieldEndTimeMs = 0L,
                ),
            )
            playerService.postToClient(
                player,
                SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(player)).build(),
            )
            return GameSlgCityPlunderedAnswer.newBuilder()
                .setOk(true)
                .setWallZeroed(true)
                .build()
        }
        // 2. 按仓库保护上限与掠夺负重扣除可掠夺的非保护资源
        val db = player.dbPlayer
        val protectCap = slgAttrTableManager.buildAttrPanel(db).warehouseProtectCap
        var remainCap = ask.plunderCap.coerceAtLeast(0L)
        val plunderMap = LinkedHashMap<Int, Long>()
        for (resId in listOf(
            ItemConfigModule.ITEM_SLG_FOOD,
            ItemConfigModule.ITEM_SLG_WOOD,
            ItemConfigModule.ITEM_SLG_STONE,
            ItemConfigModule.ITEM_SLG_GOLD,
        )) {
            if (remainCap <= 0L) break
            val have = itemService.getItemCount(player, resId)
            val lootable = (have - protectCap).coerceAtLeast(0L)
            val take = minOf(lootable, remainCap)
            if (take > 0L) {
                plunderMap[resId] = take
                remainCap -= take
            }
        }
        if (plunderMap.isNotEmpty()) {
            itemService.costItems(player, plunderMap)
        }
        // 3. 扣减城墙耐久、刷新燃烧截止时间并推送主城快照与实际掠夺清单
        val nextWallHp = (player.dbPlayer.slgData.wallHp - ask.wallDamage).coerceAtLeast(0)
        player.dbPlayer = player.dbPlayer.copy(
            slgData = player.dbPlayer.slgData.copy(
                wallHp = nextWallHp,
                burnEndTimeMs = maxOf(player.dbPlayer.slgData.burnEndTimeMs, ask.burnEndTimeMs),
            ),
        )
        playerService.postToClient(
            player,
            SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(player)).build(),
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
    suspend fun applyOfflineCityPlundered(ask: GameSlgCityPlunderedAsk): GameSlgCityPlunderedAnswer {
        // 1. 加载离线守城玩家主档，若属于城破飞城则直接重置坐标与城墙并落库
        val dbPlayer = Db.dbPlayer.findOne(ask.defenderPlayerId)
            ?: return GameSlgCityPlunderedAnswer.newBuilder().setOk(false).build()
        if (ask.forcedRelocated) {
            val resetHp = ask.resetWallHp.coerceAtLeast(1000)
            val updated = dbPlayer.copy(
                slgData = dbPlayer.slgData.copy(
                    cityX = ask.newCityX,
                    cityY = ask.newCityY,
                    wallHp = resetHp,
                    burnEndTimeMs = 0L,
                    shieldEndTimeMs = 0L,
                ),
            )
            Db.dbPlayer.replace(updated)
            return GameSlgCityPlunderedAnswer.newBuilder()
                .setOk(true)
                .setWallZeroed(true)
                .build()
        }
        // 2. 按仓库保护上限与掠夺负重扣减离线玩家的非保护资源
        val protectCap = slgAttrTableManager.buildAttrPanel(dbPlayer).warehouseProtectCap
        var remainCap = ask.plunderCap.coerceAtLeast(0L)
        val plunderMap = LinkedHashMap<Int, Long>()
        val nextItems = dbPlayer.items.toMutableMap()
        for (resId in listOf(
            ItemConfigModule.ITEM_SLG_FOOD,
            ItemConfigModule.ITEM_SLG_WOOD,
            ItemConfigModule.ITEM_SLG_STONE,
            ItemConfigModule.ITEM_SLG_GOLD,
        )) {
            if (remainCap <= 0L) {
                break
            }
            val have = nextItems[resId] ?: 0L
            val lootable = (have - protectCap).coerceAtLeast(0L)
            val take = minOf(lootable, remainCap)
            if (take > 0L) {
                plunderMap[resId] = take
                nextItems[resId] = (have - take).coerceAtLeast(0L)
                remainCap -= take
            }
        }
        // 3. 更新城墙耐久与燃烧状态并持久化写回 MongoDB
        val nextWallHp = (dbPlayer.slgData.wallHp - ask.wallDamage).coerceAtLeast(0)
        val updated = dbPlayer.copy(
            items = nextItems,
            slgData = dbPlayer.slgData.copy(
                wallHp = nextWallHp,
                burnEndTimeMs = maxOf(dbPlayer.slgData.burnEndTimeMs, ask.burnEndTimeMs),
            ),
        )
        Db.dbPlayer.replace(updated)
        return GameSlgCityPlunderedAnswer.newBuilder()
            .setOk(true)
            .putAllPlundered(plunderMap)
            .setWallZeroed(nextWallHp <= 0)
            .build()
    }
}
