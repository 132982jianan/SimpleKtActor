package game.game.modules.slg.manager

import game.common.db.model.slg.SlgBookmarkData
import game.common.db.model.slg.SlgBuildingData
import game.common.db.model.slg.SlgFormationData
import game.common.db.model.slg.SlgHeroData
import game.common.db.model.slg.SlgPlayerData
import game.common.db.model.slg.SlgQueueData
import game.common.modules.item.config.ItemConfigModule
import game.common.modules.slg.config.SlgBuildingConfigModule
import game.common.modules.slg.config.SlgConfigModule
import game.common.modules.slg.config.SlgHeroConfigModule
import game.common.modules.slg.config.SlgTechConfigModule
import game.common.modules.slg.config.SlgUnitConfigModule
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.game.modules.item.ItemService
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.game.modules.rank.RankService
import game.proto.ErrorCode
import game.proto.SlgBookmark
import game.proto.SlgBookmarkOpReq
import game.proto.SlgBookmarkOpResp
import game.proto.SlgBuildUpgradeReq
import game.proto.SlgBuildUpgradeResp
import game.proto.SlgBuildingInfo
import game.proto.SlgCitySnapshot
import game.proto.SlgCityUpdatePush
import game.proto.SlgFormationPreset
import game.proto.SlgHealWoundedReq
import game.proto.SlgHealWoundedResp
import game.proto.SlgHeroInfo
import game.proto.SlgPeaceShieldReq
import game.proto.SlgPeaceShieldResp
import game.proto.SlgQueueFinishPush
import game.proto.SlgQueueInfo
import game.proto.SlgQueueSpeedupReq
import game.proto.SlgQueueSpeedupResp
import game.proto.SlgResourceCollectReq
import game.proto.SlgResourceCollectResp
import game.proto.SlgTechResearchReq
import game.proto.SlgTechResearchResp
import game.proto.SlgTrainTroopReq
import game.proto.SlgTrainTroopResp
import java.util.UUID

/*
 功能：SLG 内城六大养成闭环管理器（资源产出、14类建筑升级、学院科技、四大兵种造兵、医院治疗、队列加速、联盟帮助减时、体力恢复与护盾）。
 所有计时严格使用 GameClock.nowMillis()，支持 Insight 调时秒完工；玩家初始即全面开放全部内城与大地图功能。
 */
object SlgCityManager : IService {
    const val QUEUE_BUILD = 1
    const val QUEUE_TECH = 2
    const val QUEUE_TRAIN = 3
    const val QUEUE_HEAL = 4

    private const val MAX_OFFLINE_PROD_MILLIS = 12L * 3600L * 1000L

    private val itemService: ItemService
        get() = SingletonFactory.getInst(ItemService::class.java)

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private val rankService: RankService
        get() = SingletonFactory.getInst(RankService::class.java)

    private val slgAttrTableManager: SlgAttrTableManager
        get() = SingletonFactory.getInst(SlgAttrTableManager::class.java)

    /*
     功能：为新玩家或尚未初始化 SLG 存档的老玩家一次性开通全部内城建筑、初始兵力、4名开局英雄与全套体验道具。
     */
    fun ensureInitialized(player: Player): Boolean {
        // 1. 已初始化过 SLG 内城存档时直接跳过
        val slg = player.dbPlayer.slgData
        if (slg.initialized && slg.buildings.isNotEmpty()) {
            return false
        }
        // 2. 构建全套 1 级内城建筑、开局 4 英雄、初始四系兵力及默认编队
        val nowMs = GameClock.nowMillis()
        val initialBuildings = LinkedHashMap<Int, SlgBuildingData>()
        for (buildingType in SlgBuildingConfigModule.allBuildingTypeList) {
            initialBuildings[buildingType] = SlgBuildingData(
                buildingType = buildingType,
                level = 1,
                lastCollectAtMs = nowMs,
            )
        }
        // 开局即赠送 4 名各具特色的奇幻英雄（步/法/骑/弓四系齐全），其余 4 名可用赠送信物立即招募
        val starterHeroes = linkedMapOf(
            1001 to SlgHeroData(heroId = 1001, level = 1, star = 1),
            1002 to SlgHeroData(heroId = 1002, level = 1, star = 1),
            1003 to SlgHeroData(heroId = 1003, level = 1, star = 1),
            1004 to SlgHeroData(heroId = 1004, level = 1, star = 1),
        )
        // 开局即赠送四大兵种初始军团，登录即可立即出征、多队围殴与远程隔河风筝
        val starterTroops = linkedMapOf(
            11 to 2000, // T1 步兵
            21 to 1500, // T1 骑兵
            31 to 1500, // T1 弓兵
            41 to 1500, // T1 法师
        )
        val starterFormations = linkedMapOf(
            1 to SlgFormationData(
                slotIndex = 1,
                name = "铁壁先锋队",
                heroIds = listOf(1001, 1003),
                unitId2CountMap = mapOf(11 to 1200, 21 to 800),
            ),
            2 to SlgFormationData(
                slotIndex = 2,
                name = "奥术星陨远程队",
                heroIds = listOf(1002, 1004),
                unitId2CountMap = mapOf(31 to 1000, 41 to 1000),
            ),
        )
        // 3. 写入初始化 SLG 主档数据并补发开局资源与体验道具，最后重算战力
        val initialWallHp = SlgBuildingConfigModule.getConfig(13, 1)?.wallHp ?: 5000
        val initSlg = SlgPlayerData(
            initialized = true,
            stamina = SlgConfigModule.staminaMax,
            staminaUpdatedAtMs = nowMs,
            wallHp = initialWallHp,
            buildings = initialBuildings,
            idleTroops = starterTroops,
            heroes = starterHeroes,
            formations = starterFormations,
        )
        player.dbPlayer = player.dbPlayer.copy(
            currentMapId = if (player.dbPlayer.currentMapId > 0) player.dbPlayer.currentMapId else player.dbPlayer.sectorId,
            slgData = initSlg,
        )
        // 发放初始四资源与全套 SLG 体验道具（加速、护盾、迁城令、移民令、跨服令、英雄书与信物）
        val starterItems = linkedMapOf(
            ItemConfigModule.ITEM_SLG_FOOD to SlgConfigModule.initFood,
            ItemConfigModule.ITEM_SLG_WOOD to SlgConfigModule.initWood,
            ItemConfigModule.ITEM_SLG_STONE to SlgConfigModule.initStone,
            ItemConfigModule.ITEM_SLG_GOLD to SlgConfigModule.initGold,
            SlgConfigModule.ITEM_SPEEDUP_5M to 10L,
            SlgConfigModule.ITEM_SPEEDUP_15M to 10L,
            SlgConfigModule.ITEM_SPEEDUP_60M to 5L,
            SlgConfigModule.ITEM_MARCH_SPEEDUP to 10L,
            SlgConfigModule.ITEM_SHIELD_8H to 3L,
            SlgConfigModule.ITEM_SHIELD_24H to 2L,
            SlgConfigModule.ITEM_RELOCATE_RANDOM to 3L,
            SlgConfigModule.ITEM_RELOCATE_TARGET to 3L,
            SlgConfigModule.ITEM_RELOCATE_NOVICE to 1L,
            SlgConfigModule.ITEM_STAMINA_POTION to 5L,
            SlgConfigModule.migrateItemId to 3L,
            SlgConfigModule.kvkTeleportItemId to 3L,
            SlgConfigModule.ITEM_HERO_EXP_BOOK to 20L,
            SlgConfigModule.ITEM_HERO_TOKEN to 20L,
        )
        itemService.addItems(player, starterItems, pushClient = false)
        recalculatePower(player)
        return true
    }

    /*
     功能：结算所有已到期完工的建筑/科技/造兵/治疗队列并刷新体力自然恢复（依托 GameClock）。
     */
    fun settleCompletedQueuesAndStamina(player: Player, pushFinish: Boolean = false): List<SlgQueueFinishPush> {
        ensureInitialized(player)
        val nowMs = GameClock.nowMillis()
        var slg = player.dbPlayer.slgData

        // 1. 体力自然恢复
        if (slg.stamina < SlgConfigModule.staminaMax && slg.staminaUpdatedAtMs > 0L) {
            val recoverIntervalMs = SlgConfigModule.staminaRecoverSec * 1000L
            val elapsedMs = (nowMs - slg.staminaUpdatedAtMs).coerceAtLeast(0L)
            val gained = (elapsedMs / recoverIntervalMs).toInt()
            if (gained > 0) {
                val nextStamina = (slg.stamina + gained).coerceAtMost(SlgConfigModule.staminaMax)
                val nextUpdatedAt = if (nextStamina >= SlgConfigModule.staminaMax) {
                    nowMs
                } else {
                    slg.staminaUpdatedAtMs + gained * recoverIntervalMs
                }
                slg = slg.copy(stamina = nextStamina, staminaUpdatedAtMs = nextUpdatedAt)
            }
        } else if (slg.stamina >= SlgConfigModule.staminaMax) {
            slg = slg.copy(staminaUpdatedAtMs = nowMs)
        }

        // 2. 清理过期护盾与燃烧状态
        if (slg.shieldEndTimeMs in 1L..nowMs) {
            slg = slg.copy(shieldEndTimeMs = 0L)
        }
        if (slg.burnEndTimeMs in 1L..nowMs) {
            slg = slg.copy(burnEndTimeMs = 0L)
        }

        // 3. 结算所有到期队列
        val finishedQueues = slg.queues.filter { it.finishTimeMs <= nowMs }
        if (finishedQueues.isEmpty()) {
            if (slg != player.dbPlayer.slgData) {
                player.dbPlayer = player.dbPlayer.copy(slgData = slg)
            }
            return emptyList()
        }

        val remainingQueues = slg.queues.filter { it.finishTimeMs > nowMs }
        val buildingsTmp = slg.buildings.toMutableMap()
        val techLevelsTmp = slg.techLevels.toMutableMap()
        val idleTroopsTmp = slg.idleTroops.toMutableMap()
        var wallHpTmp = slg.wallHp

        for (queue in finishedQueues) {
            when (queue.queueType) {
                QUEUE_BUILD -> {
                    val prev = buildingsTmp[queue.targetId]
                    buildingsTmp[queue.targetId] = SlgBuildingData(
                        buildingType = queue.targetId,
                        level = queue.targetLevel,
                        lastCollectAtMs = prev?.lastCollectAtMs ?: nowMs,
                    )
                    if (queue.targetId == 13) {
                        val newMaxWall = SlgBuildingConfigModule.getConfig(13, queue.targetLevel)?.wallHp ?: wallHpTmp
                        wallHpTmp = maxOf(wallHpTmp, newMaxWall)
                    }
                }
                QUEUE_TECH -> {
                    techLevelsTmp[queue.targetId] = queue.targetLevel
                }
                QUEUE_TRAIN -> {
                    idleTroopsTmp[queue.targetId] = (idleTroopsTmp[queue.targetId] ?: 0) + queue.targetLevel
                }
                QUEUE_HEAL -> {
                    for ((unitId, count) in queue.batchUnitCounts) {
                        if (count > 0) {
                            idleTroopsTmp[unitId] = (idleTroopsTmp[unitId] ?: 0) + count
                        }
                    }
                }
            }
        }

        player.dbPlayer = player.dbPlayer.copy(
            slgData = slg.copy(
                buildings = buildingsTmp,
                queues = remainingQueues,
                techLevels = techLevelsTmp,
                idleTroops = idleTroopsTmp,
                wallHp = wallHpTmp,
            ),
        )
        recalculatePower(player)

        val snapshot = buildCitySnapshot(player)
        val pushes = finishedQueues.map { queue ->
            SlgQueueFinishPush.newBuilder()
                .setQueueId(queue.queueId)
                .setQueueType(queue.queueType)
                .setTargetId(queue.targetId)
                .setResultCount(queue.targetLevel)
                .setCity(snapshot)
                .build()
        }
        if (pushFinish) {
            for (push in pushes) {
                playerService.postToClient(player, push)
            }
        }
        return pushes
    }

    /*
     功能：重算并回写玩家 SLG 综合战力。
     */
    fun recalculatePower(player: Player): Long {
        val power = slgAttrTableManager.calculateTotalPower(player.dbPlayer)
        if (player.dbPlayer.slgData.totalPower != power) {
            player.dbPlayer = player.dbPlayer.copy(
                slgData = player.dbPlayer.slgData.copy(totalPower = power),
            )
        }
        return power
    }

    /*
     功能：一键收取单个或全部资源田累计产出（上限 12 小时）。
     */
    suspend fun handleResourceCollect(player: Player, request: SlgResourceCollectReq): SlgResourceCollectResp {
        // 1. 先结算到期队列与体力，并筛选本次待收取的资源田列表
        settleCompletedQueuesAndStamina(player)
        val nowMs = GameClock.nowMillis()
        val buildingsTmp = player.dbPlayer.slgData.buildings.toMutableMap()
        val resourceTypes = listOf(2, 3, 4, 5).filter { request.buildingType == 0 || request.buildingType == it }

        var gainedFood = 0L
        var gainedWood = 0L
        var gainedStone = 0L
        var gainedGold = 0L

        // 2. 逐个资源田按离线时长计算待收产出并刷新收取时间戳
        for (btype in resourceTypes) {
            val building = buildingsTmp[btype] ?: continue
            val pending = calcPendingResource(btype, building.level, building.lastCollectAtMs, nowMs)
            if (pending <= 0L) {
                continue
            }
            buildingsTmp[btype] = building.copy(lastCollectAtMs = nowMs)
            when (btype) {
                2 -> gainedFood += pending
                3 -> gainedWood += pending
                4 -> gainedStone += pending
                5 -> gainedGold += pending
            }
        }

        // 3. 将累计资源发放入背包、回写建筑状态并返回收取响应
        val addMap = LinkedHashMap<Int, Long>()
        if (gainedFood > 0L) {
            addMap[ItemConfigModule.ITEM_SLG_FOOD] = gainedFood
        }
        if (gainedWood > 0L) {
            addMap[ItemConfigModule.ITEM_SLG_WOOD] = gainedWood
        }
        if (gainedStone > 0L) {
            addMap[ItemConfigModule.ITEM_SLG_STONE] = gainedStone
        }
        if (gainedGold > 0L) {
            addMap[ItemConfigModule.ITEM_SLG_GOLD] = gainedGold
        }
        if (addMap.isNotEmpty()) {
            player.dbPlayer = player.dbPlayer.copy(
                slgData = player.dbPlayer.slgData.copy(buildings = buildingsTmp),
            )
            itemService.addItems(player, addMap)
        }

        return SlgResourceCollectResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setGainedFood(gainedFood)
            .setGainedWood(gainedWood)
            .setGainedStone(gainedStone)
            .setGainedGold(gainedGold)
            .setCity(buildCitySnapshot(player))
            .build()
    }

    /*
     功能：发起内城建筑升级（默认支持 2 条建筑并发队列）。
     */
    suspend fun handleBuildUpgrade(player: Player, request: SlgBuildUpgradeReq): SlgBuildUpgradeResp {
        // 1. 先结算到期队列，并校验建筑存在性、满级上限与双建造队列空闲度
        settleCompletedQueuesAndStamina(player)
        val slg = player.dbPlayer.slgData
        val btype = request.buildingType
        val currentBuilding = slg.buildings[btype]
            ?: return SlgBuildUpgradeResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        val maxLevel = SlgBuildingConfigModule.getMaxLevel(btype)
        if (currentBuilding.level >= maxLevel) {
            return SlgBuildUpgradeResp.newBuilder().setCode(ErrorCode.SlgBuildMaxLevel).build()
        }
        val activeBuildQueues = slg.queues.filter { it.queueType == QUEUE_BUILD }
        if (activeBuildQueues.size >= 2 || activeBuildQueues.any { it.targetId == btype }) {
            return SlgBuildUpgradeResp.newBuilder().setCode(ErrorCode.SlgBuildQueueBusy).build()
        }
        // 2. 校验下一级前置城堡等级并扣除升级所需四类资源
        val nextLevel = currentBuilding.level + 1
        val nextCfg = SlgBuildingConfigModule.getConfig(btype, nextLevel)
            ?: return SlgBuildUpgradeResp.newBuilder().setCode(ErrorCode.SlgBuildMaxLevel).build()
        if (nextCfg.reqCastleLevel > slg.castleLevel) {
            return SlgBuildUpgradeResp.newBuilder().setCode(ErrorCode.SlgBuildPreCondNotMet).build()
        }
        if (!deductResources(player, nextCfg.costFood, nextCfg.costWood, nextCfg.costStone, nextCfg.costGold)) {
            return SlgBuildUpgradeResp.newBuilder().setCode(ErrorCode.SlgResourceNotEnough).build()
        }
        // 3. 创建建造队列写入主档并返回最新内城快照
        val nowMs = GameClock.nowMillis()
        val queue = SlgQueueData(
            queueId = "build_${btype}_${UUID.randomUUID().toString().take(8)}",
            queueType = QUEUE_BUILD,
            targetId = btype,
            targetLevel = nextLevel,
            startTimeMs = nowMs,
            finishTimeMs = nowMs + nextCfg.upgradeSec * 1000L,
            maxHelpCount = 5 + slg.castleLevel,
        )
        player.dbPlayer = player.dbPlayer.copy(
            slgData = player.dbPlayer.slgData.copy(queues = player.dbPlayer.slgData.queues + queue),
        )
        return SlgBuildUpgradeResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setQueue(toQueueProto(queue))
            .setCity(buildCitySnapshot(player))
            .build()
    }

    /*
     功能：使用加速道具缩短建筑/科技/造兵/治疗队列剩余时间，归零则立即触发完工结算。
     */
    suspend fun handleQueueSpeedup(player: Player, request: SlgQueueSpeedupReq): SlgQueueSpeedupResp {
        // 1. 先结算到期队列，并校验加速道具配置、目标队列存在性与道具余量
        settleCompletedQueuesAndStamina(player)
        val count = request.count.coerceAtLeast(1)
        val itemCfg = ItemConfigModule.getItemConfig(request.itemId)
            ?: return SlgQueueSpeedupResp.newBuilder().setCode(ErrorCode.SlgSpeedupItemInvalid).build()
        if (itemCfg.effectParam1 <= 0L || itemCfg.effectParam2 != 0L) {
            return SlgQueueSpeedupResp.newBuilder().setCode(ErrorCode.SlgSpeedupItemInvalid).build()
        }
        val slg = player.dbPlayer.slgData
        val targetQueue = slg.queues.firstOrNull { it.queueId == request.queueId }
            ?: return SlgQueueSpeedupResp.newBuilder().setCode(ErrorCode.SlgQueueNotFound).build()
        if (!itemService.costItems(player, mapOf(request.itemId to count.toLong()))) {
            return SlgQueueSpeedupResp.newBuilder().setCode(ErrorCode.ItemNotEnough).build()
        }
        // 2. 扣减目标队列剩余完工时间并回写队列列表
        val reduceMs = itemCfg.effectParam1 * 1000L * count
        val updatedQueues = player.dbPlayer.slgData.queues.map { q ->
            if (q.queueId == targetQueue.queueId) {
                q.copy(finishTimeMs = (q.finishTimeMs - reduceMs).coerceAtLeast(q.startTimeMs))
            } else {
                q
            }
        }
        player.dbPlayer = player.dbPlayer.copy(
            slgData = player.dbPlayer.slgData.copy(queues = updatedQueues),
        )
        // 3. 立即触发完工结算，若该队列已完工则同步排行榜并返回最新快照
        val finishedPushes = settleCompletedQueuesAndStamina(player)
        val isFinished = finishedPushes.any { it.queueId == targetQueue.queueId }
        if (isFinished) {
            rankService.syncPlayerRank(player.dbPlayer)
        }
        return SlgQueueSpeedupResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setFinished(isFinished)
            .setCity(buildCitySnapshot(player))
            .build()
    }

    /*
     功能：开始研究指定学院科技。
     */
    suspend fun handleTechResearch(player: Player, request: SlgTechResearchReq): SlgTechResearchResp {
        // 1. 先结算到期队列，并校验科技类型、队列空闲、满级、学院等级与前置科技
        settleCompletedQueuesAndStamina(player)
        val slg = player.dbPlayer.slgData
        val cfg = SlgTechConfigModule.getConfig(request.techId)
            ?: return SlgTechResearchResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        if (cfg.category == SlgTechConfigModule.CATEGORY_ALLIANCE) {
            return SlgTechResearchResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }
        if (slg.queues.any { it.queueType == QUEUE_TECH }) {
            return SlgTechResearchResp.newBuilder().setCode(ErrorCode.SlgTechQueueBusy).build()
        }
        val currentLevel = slg.techLevels[cfg.techId] ?: 0
        if (currentLevel >= cfg.maxLevel) {
            return SlgTechResearchResp.newBuilder().setCode(ErrorCode.SlgTechMaxLevel).build()
        }
        val academyLevel = slg.buildings[10]?.level ?: 1
        if (academyLevel < cfg.reqAcademyLevel) {
            return SlgTechResearchResp.newBuilder().setCode(ErrorCode.SlgTechPreCondNotMet).build()
        }
        if (cfg.preTechId > 0 && (slg.techLevels[cfg.preTechId] ?: 0) <= 0) {
            return SlgTechResearchResp.newBuilder().setCode(ErrorCode.SlgTechPreCondNotMet).build()
        }
        // 2. 按目标等级计算并扣除研究资源消耗
        val nextLevel = currentLevel + 1
        val food = cfg.baseFood * nextLevel
        val wood = cfg.baseWood * nextLevel
        val stone = cfg.baseStone * nextLevel
        val gold = cfg.baseGold * nextLevel
        if (!deductResources(player, food, wood, stone, gold)) {
            return SlgTechResearchResp.newBuilder().setCode(ErrorCode.SlgResourceNotEnough).build()
        }
        // 3. 创建科技研究队列写入主档并返回最新内城快照
        val nowMs = GameClock.nowMillis()
        val queue = SlgQueueData(
            queueId = "tech_${cfg.techId}_${UUID.randomUUID().toString().take(8)}",
            queueType = QUEUE_TECH,
            targetId = cfg.techId,
            targetLevel = nextLevel,
            startTimeMs = nowMs,
            finishTimeMs = nowMs + cfg.baseResearchSec * nextLevel * 1000L,
            maxHelpCount = 5 + slg.castleLevel,
        )
        player.dbPlayer = player.dbPlayer.copy(
            slgData = player.dbPlayer.slgData.copy(queues = player.dbPlayer.slgData.queues + queue),
        )
        return SlgTechResearchResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setQueue(toQueueProto(queue))
            .setCity(buildCitySnapshot(player))
            .build()
    }

    /*
     功能：兵营训练士兵（支持步/骑/弓/法四大兵种 T1~T4，每个兵营类独立训练队列）。
     */
    suspend fun handleTrainTroop(player: Player, request: SlgTrainTroopReq): SlgTrainTroopResp {
        // 1. 先结算到期队列，并校验训练数量、兵种解锁前置与同兵营队列空闲
        settleCompletedQueuesAndStamina(player)
        val count = request.count
        if (count !in 1..50000) {
            return SlgTrainTroopResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }
        val cfg = SlgUnitConfigModule.getConfig(request.unitId)
            ?: return SlgTrainTroopResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        val slg = player.dbPlayer.slgData
        if (cfg.reqTechId > 0 && (slg.techLevels[cfg.reqTechId] ?: 0) <= 0) {
            return SlgTrainTroopResp.newBuilder().setCode(ErrorCode.SlgUnitNotUnlocked).build()
        }
        val sameClassBusy = slg.queues.any { q ->
            q.queueType == QUEUE_TRAIN && SlgUnitConfigModule.getConfig(q.targetId)?.unitClass == cfg.unitClass
        }
        if (sameClassBusy) {
            return SlgTrainTroopResp.newBuilder().setCode(ErrorCode.SlgTrainQueueBusy).build()
        }
        // 2. 计算并扣除造兵所需的四类基础资源
        val food = cfg.costFood.toLong() * count
        val wood = cfg.costWood.toLong() * count
        val stone = cfg.costStone.toLong() * count
        val gold = cfg.costGold.toLong() * count
        if (!deductResources(player, food, wood, stone, gold)) {
            return SlgTrainTroopResp.newBuilder().setCode(ErrorCode.SlgResourceNotEnough).build()
        }
        // 3. 创建造兵队列写入主档并返回最新内城快照
        val durationSec = ((count + 9) / 10 * cfg.trainSecPerTen).coerceAtLeast(5)
        val nowMs = GameClock.nowMillis()
        val queue = SlgQueueData(
            queueId = "train_${cfg.unitId}_${UUID.randomUUID().toString().take(8)}",
            queueType = QUEUE_TRAIN,
            targetId = cfg.unitId,
            targetLevel = count,
            startTimeMs = nowMs,
            finishTimeMs = nowMs + durationSec * 1000L,
            maxHelpCount = 5,
        )
        player.dbPlayer = player.dbPlayer.copy(
            slgData = player.dbPlayer.slgData.copy(queues = player.dbPlayer.slgData.queues + queue),
        )
        return SlgTrainTroopResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setQueue(toQueueProto(queue))
            .setCity(buildCitySnapshot(player))
            .build()
    }

    /*
     功能：医院治疗重伤兵（支持指定部分治疗或一键全量治疗）。
     */
    suspend fun handleHealWounded(player: Player, request: SlgHealWoundedReq): SlgHealWoundedResp {
        // 1. 先结算到期队列，并校验治疗队列空闲与待治疗伤兵清单
        settleCompletedQueuesAndStamina(player)
        val slg = player.dbPlayer.slgData
        if (slg.queues.any { it.queueType == QUEUE_HEAL }) {
            return SlgHealWoundedResp.newBuilder().setCode(ErrorCode.SlgHealQueueBusy).build()
        }
        val requestedMap = if (request.unitId2CountMapCount == 0) {
            slg.woundedTroops.filterValues { it > 0 }
        } else {
            request.unitId2CountMapMap.filterValues { it > 0 }
        }
        if (requestedMap.isEmpty()) {
            return SlgHealWoundedResp.newBuilder().setCode(ErrorCode.SlgNoWoundedTroops).build()
        }
        // 2. 按实际伤兵余额拆分治疗批次并汇总粮木消耗（造兵成本一半）
        val healBatch = LinkedHashMap<Int, Int>()
        val remainWounded = slg.woundedTroops.toMutableMap()
        var totalFood = 0L
        var totalWood = 0L
        var totalCount = 0
        for ((unitId, reqCnt) in requestedMap) {
            val have = remainWounded[unitId] ?: 0
            val actual = minOf(have, reqCnt)
            if (actual <= 0) {
                continue
            }
            val cfg = SlgUnitConfigModule.getConfig(unitId) ?: continue
            healBatch[unitId] = actual
            val left = have - actual
            if (left <= 0) {
                remainWounded.remove(unitId)
            } else {
                remainWounded[unitId] = left
            }
            totalFood += cfg.costFood.toLong() * actual / 2L
            totalWood += cfg.costWood.toLong() * actual / 2L
            totalCount += actual
        }
        if (totalCount <= 0) {
            return SlgHealWoundedResp.newBuilder().setCode(ErrorCode.SlgNoWoundedTroops).build()
        }
        if (!deductResources(player, totalFood, totalWood, 0L, 0L)) {
            return SlgHealWoundedResp.newBuilder().setCode(ErrorCode.SlgResourceNotEnough).build()
        }
        // 3. 创建医院治疗队列、更新剩余伤兵并返回最新内城快照
        val nowMs = GameClock.nowMillis()
        val healSec = (totalCount / 20).coerceIn(5, 1800)
        val queue = SlgQueueData(
            queueId = "heal_${UUID.randomUUID().toString().take(8)}",
            queueType = QUEUE_HEAL,
            targetId = 0,
            targetLevel = totalCount,
            startTimeMs = nowMs,
            finishTimeMs = nowMs + healSec * 1000L,
            maxHelpCount = 5 + slg.castleLevel,
            batchUnitCounts = healBatch,
        )
        player.dbPlayer = player.dbPlayer.copy(
            slgData = player.dbPlayer.slgData.copy(
                woundedTroops = remainWounded,
                queues = player.dbPlayer.slgData.queues + queue,
            ),
        )
        return SlgHealWoundedResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setQueue(toQueueProto(queue))
            .setCity(buildCitySnapshot(player))
            .build()
    }

    /*
     功能：盟友帮助点击生效时缩短目标队列剩余时间（每次减少 max(60秒, 1%剩余时间)）。
     */
    fun applyGuildHelpReduction(player: Player, queueId: String, helpCountDelta: Int): Boolean {
        // 1. 校验帮助增量有效并匹配目标队列按次数逐次缩减剩余时间
        if (helpCountDelta <= 0) {
            return false
        }
        val nowMs = GameClock.nowMillis()
        var matched = false
        val updatedQueues = player.dbPlayer.slgData.queues.map { q ->
            if (q.queueId == queueId && q.helpCount < q.maxHelpCount) {
                matched = true
                var finishMs = q.finishTimeMs
                val actualHelps = minOf(helpCountDelta, q.maxHelpCount - q.helpCount)
                repeat(actualHelps) {
                    val remain = (finishMs - nowMs).coerceAtLeast(0L)
                    val reduction = maxOf(60_000L, remain / 100L)
                    finishMs = (finishMs - reduction).coerceAtLeast(nowMs)
                }
                q.copy(
                    finishTimeMs = finishMs,
                    helpCount = q.helpCount + actualHelps,
                )
            } else {
                q
            }
        }
        if (!matched) {
            return false
        }
        // 2. 回写队列状态、立即检查完工结算并向客户端推送内城更新
        player.dbPlayer = player.dbPlayer.copy(
            slgData = player.dbPlayer.slgData.copy(queues = updatedQueues),
        )
        settleCompletedQueuesAndStamina(player, pushFinish = true)
        playerService.postToClient(
            player,
            SlgCityUpdatePush.newBuilder().setCity(buildCitySnapshot(player)).build(),
        )
        return true
    }

    /*
     功能：使用和平护盾道具为本服主城开启保护罩。
     */
    fun handlePeaceShield(player: Player, request: SlgPeaceShieldReq): SlgPeaceShieldResp {
        // 1. 结算队列与护盾过期状态，校验并扣除和平护盾道具
        settleCompletedQueuesAndStamina(player)
        val itemCfg = ItemConfigModule.getItemConfig(request.itemId)
            ?: return SlgPeaceShieldResp.newBuilder().setCode(ErrorCode.ItemNotFound).build()
        if (request.itemId != SlgConfigModule.ITEM_SHIELD_8H && request.itemId != SlgConfigModule.ITEM_SHIELD_24H) {
            return SlgPeaceShieldResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }
        if (!itemService.costItems(player, mapOf(request.itemId to 1L))) {
            return SlgPeaceShieldResp.newBuilder().setCode(ErrorCode.ItemNotEnough).build()
        }
        // 2. 延长护盾截止时间并返回结果
        val newEndMs = extendPeaceShield(player, itemCfg.effectParam1)
        return SlgPeaceShieldResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setShieldEndTimeMs(newEndMs)
            .build()
    }

    /*
     功能：延长或开启主城和平护盾保护时长（供 SLG 快捷开盾与背包直接使用护盾共同复用）。
     */
    fun extendPeaceShield(player: Player, durationSec: Long): Long {
        settleCompletedQueuesAndStamina(player)
        val nowMs = GameClock.nowMillis()
        val durationMs = durationSec.coerceAtLeast(0L) * 1000L
        val baseTime = maxOf(nowMs, player.dbPlayer.slgData.shieldEndTimeMs)
        val newEndMs = baseTime + durationMs
        player.dbPlayer = player.dbPlayer.copy(
            slgData = player.dbPlayer.slgData.copy(shieldEndTimeMs = newEndMs),
        )
        return newEndMs
    }

    /*
     功能：处理坐标书签增删查操作。
     */
    fun handleBookmarkOp(player: Player, request: SlgBookmarkOpReq): SlgBookmarkOpResp {
        // 1. 确保内城存档已初始化，并按操作类型执行新增或删除书签
        ensureInitialized(player)
        val current = player.dbPlayer.slgData.bookmarks.toMutableList()
        when (request.op) {
            1 -> {
                if (request.label.isBlank()) {
                    return SlgBookmarkOpResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
                }
                if (current.size >= 30) {
                    current.removeAt(0)
                }
                current.add(
                    SlgBookmarkData(
                        id = "bm_${UUID.randomUUID().toString().take(8)}",
                        label = request.label.trim().take(24),
                        mapId = if (request.mapId > 0) request.mapId else player.dbPlayer.effectiveMapId,
                        x = request.x.coerceIn(0, SlgConfigModule.mapSize - 1),
                        y = request.y.coerceIn(0, SlgConfigModule.mapSize - 1),
                        tag = request.tag.coerceIn(1, 3),
                    ),
                )
                player.dbPlayer = player.dbPlayer.copy(
                    slgData = player.dbPlayer.slgData.copy(bookmarks = current),
                )
            }
            2 -> {
                current.removeAll { it.id == request.id }
                player.dbPlayer = player.dbPlayer.copy(
                    slgData = player.dbPlayer.slgData.copy(bookmarks = current),
                )
            }
        }
        // 2. 组装玩家最新完整书签列表并返回
        val builder = SlgBookmarkOpResp.newBuilder().setCode(ErrorCode.ErrOk)
        for (bm in player.dbPlayer.slgData.bookmarks) {
            builder.addBookmarks(
                SlgBookmark.newBuilder()
                    .setId(bm.id)
                    .setLabel(bm.label)
                    .setMapId(bm.mapId)
                    .setX(bm.x)
                    .setY(bm.y)
                    .setTag(bm.tag)
                    .build(),
            )
        }
        return builder.build()
    }

    /*
     功能：使用体力药水恢复行军体力。
     */
    fun addStamina(player: Player, amount: Int) {
        ensureInitialized(player)
        val slg = player.dbPlayer.slgData
        val next = (slg.stamina + amount).coerceAtMost(SlgConfigModule.staminaMax * 2)
        player.dbPlayer = player.dbPlayer.copy(
            slgData = slg.copy(stamina = next, staminaUpdatedAtMs = GameClock.nowMillis()),
        )
    }

    /*
     功能：扣除玩家四基础资源（走统一 ItemService 背包体系）。
     */
    fun deductResources(player: Player, food: Long, wood: Long, stone: Long, gold: Long): Boolean {
        // 1. 过滤大于 0 的粮木石金消耗构建扣减清单
        val costMap = LinkedHashMap<Int, Long>()
        if (food > 0L) {
            costMap[ItemConfigModule.ITEM_SLG_FOOD] = food
        }
        if (wood > 0L) {
            costMap[ItemConfigModule.ITEM_SLG_WOOD] = wood
        }
        if (stone > 0L) {
            costMap[ItemConfigModule.ITEM_SLG_STONE] = stone
        }
        if (gold > 0L) {
            costMap[ItemConfigModule.ITEM_SLG_GOLD] = gold
        }
        // 2. 通过统一背包服务原子校验并扣除资源
        if (costMap.isEmpty()) {
            return true
        }
        return itemService.costItems(player, costMap)
    }

    /*
     功能：构建发送给客户端的内城完整快照。
     */
    fun buildCitySnapshot(player: Player, guildTechLevels: Map<Int, Int> = emptyMap()): SlgCitySnapshot {
        // 1. 初始化并填充主城位置、四类资源、体力、城防、科技、兵力与属性面板
        ensureInitialized(player)
        val nowMs = GameClock.nowMillis()
        val db = player.dbPlayer
        val slg = db.slgData
        val wallLevel = slg.buildings[13]?.level ?: 1
        val maxWallHp = SlgBuildingConfigModule.getConfig(13, wallLevel)?.wallHp ?: 5000
        val effectiveMapId = db.effectiveMapId
        val activeCityObjId = if (effectiveMapId != db.sectorId && db.crossCityObjId > 0L) {
            db.crossCityObjId
        } else {
            db.slgCityObjId
        }

        val builder = SlgCitySnapshot.newBuilder()
            .setSectorId(db.sectorId)
            .setCurrentMapId(effectiveMapId)
            .setCityObjId(activeCityObjId)
            .setCityX(slg.cityX)
            .setCityY(slg.cityY)
            .setFood(itemService.getItemCount(player, ItemConfigModule.ITEM_SLG_FOOD))
            .setWood(itemService.getItemCount(player, ItemConfigModule.ITEM_SLG_WOOD))
            .setStone(itemService.getItemCount(player, ItemConfigModule.ITEM_SLG_STONE))
            .setGold(itemService.getItemCount(player, ItemConfigModule.ITEM_SLG_GOLD))
            .setStamina(slg.stamina)
            .setMaxStamina(SlgConfigModule.staminaMax)
            .setShieldEndTimeMs(slg.shieldEndTimeMs)
            .setWallHp(slg.wallHp)
            .setMaxWallHp(maxWallHp)
            .setBurnEndTimeMs(slg.burnEndTimeMs)
            .putAllTechLevels(slg.techLevels)
            .putAllIdleTroops(slg.idleTroops)
            .putAllWoundedTroops(slg.woundedTroops)
            .setAttrs(slgAttrTableManager.buildAttrPanel(db, guildTechLevels))
            .setServerTimeMs(nowMs)

        // 2. 逐项计算建筑待收取产出并组装全部内城建筑列表
        for (btype in SlgBuildingConfigModule.allBuildingTypeList) {
            val bdata = slg.buildings[btype] ?: SlgBuildingData(btype, 1, nowMs)
            val pending = if (btype in 2..5) {
                calcPendingResource(btype, bdata.level, bdata.lastCollectAtMs, nowMs)
            } else {
                0L
            }
            builder.addBuildings(
                SlgBuildingInfo.newBuilder()
                    .setBuildingType(bdata.buildingType)
                    .setLevel(bdata.level)
                    .setPendingResource(pending)
                    .build(),
            )
        }
        // 3. 依次填充进行中的养成队列、英雄列表与带兵预设编队
        for (queue in slg.queues) {
            builder.addQueues(toQueueProto(queue))
        }
        for (heroData in slg.heroes.values.sortedBy { it.heroId }) {
            builder.addHeroes(toHeroProto(heroData))
        }
        for (preset in slg.formations.values.sortedBy { it.slotIndex }) {
            builder.addPresets(
                SlgFormationPreset.newBuilder()
                    .setSlotIndex(preset.slotIndex)
                    .setName(preset.name)
                    .addAllHeroIds(preset.heroIds)
                    .putAllUnitId2CountMap(preset.unitId2CountMap)
                    .build(),
            )
        }
        return builder.build()
    }

    /*
     功能：将内部队列数据转换为 Protobuf。
     */
    fun toQueueProto(queue: SlgQueueData): SlgQueueInfo {
        return SlgQueueInfo.newBuilder()
            .setQueueId(queue.queueId)
            .setQueueType(queue.queueType)
            .setTargetId(queue.targetId)
            .setTargetLevel(queue.targetLevel)
            .setStartTimeMs(queue.startTimeMs)
            .setFinishTimeMs(queue.finishTimeMs)
            .setHelpCount(queue.helpCount)
            .setMaxHelpCount(queue.maxHelpCount)
            .setHelpRequested(queue.helpRequested)
            .build()
    }

    /*
     功能：将英雄持久化数据转换为 Protobuf。
     */
    fun toHeroProto(heroData: SlgHeroData): SlgHeroInfo {
        return SlgHeroInfo.newBuilder()
            .setHeroId(heroData.heroId)
            .setLevel(heroData.level)
            .setExp(heroData.exp)
            .setStar(heroData.star)
            .setActiveSkillLv(heroData.activeSkillLv)
            .setPassiveSkillLv(heroData.passiveSkillLv)
            .setLeadCapacity(SlgHeroConfigModule.calcLeadCapacity(heroData.heroId, heroData.level, heroData.star))
            .setDeployedTroopId(heroData.deployedTroopId)
            .build()
    }

    private fun calcPendingResource(buildingType: Int, level: Int, lastCollectAtMs: Long, nowMs: Long): Long {
        val cfg = SlgBuildingConfigModule.getConfig(buildingType, level) ?: return 0L
        val prodPerHour = cfg.attrValue
        if (prodPerHour <= 0L || lastCollectAtMs <= 0L) {
            return 0L
        }
        val elapsedMs = (nowMs - lastCollectAtMs).coerceIn(0L, MAX_OFFLINE_PROD_MILLIS)
        return (prodPerHour * elapsedMs) / 3_600_000L
    }
}
