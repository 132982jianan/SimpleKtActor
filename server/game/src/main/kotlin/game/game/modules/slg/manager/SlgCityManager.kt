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
import game.game.modules.player.actor.PlayerActor
import game.game.modules.player.actor.PlayerActorState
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
    fun ensureInitialized(playerActorState: PlayerActorState): Boolean {
        // 1. 已初始化过 SLG 内城存档时直接跳过
        val slgPlayerData = playerActorState.dbPlayer.slgData
        if (slgPlayerData.initialized && slgPlayerData.buildings.isNotEmpty()) {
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
        val initialSlgData = SlgPlayerData(
            initialized = true,
            stamina = SlgConfigModule.staminaMax,
            staminaUpdatedAtMs = nowMs,
            wallHp = initialWallHp,
            buildings = initialBuildings,
            idleTroops = starterTroops,
            heroes = starterHeroes,
            formations = starterFormations,
        )
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            currentMapId = if (playerActorState.dbPlayer.currentMapId > 0) playerActorState.dbPlayer.currentMapId else playerActorState.dbPlayer.sectorId,
            slgData = initialSlgData,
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
        itemService.addItems(playerActorState, starterItems, pushClient = false)
        recalculatePower(playerActorState)
        return true
    }

    /*
     功能：结算所有已到期完工的建筑/科技/造兵/治疗队列并刷新体力自然恢复（依托 GameClock）。
     */
    fun settleCompletedQueuesAndStamina(playerActorState: PlayerActorState, pushFinish: Boolean = false): List<SlgQueueFinishPush> {
        ensureInitialized(playerActorState)
        val nowMs = GameClock.nowMillis()
        var slgPlayerData = playerActorState.dbPlayer.slgData

        // 1. 体力自然恢复
        if (slgPlayerData.stamina < SlgConfigModule.staminaMax && slgPlayerData.staminaUpdatedAtMs > 0L) {
            val recoverIntervalMs = SlgConfigModule.staminaRecoverSec * 1000L
            val elapsedMs = (nowMs - slgPlayerData.staminaUpdatedAtMs).coerceAtLeast(0L)
            val gainedStamina = (elapsedMs / recoverIntervalMs).toInt()
            if (gainedStamina > 0) {
                val nextStamina = (slgPlayerData.stamina + gainedStamina).coerceAtMost(SlgConfigModule.staminaMax)
                val nextUpdatedAtMs = if (nextStamina >= SlgConfigModule.staminaMax) {
                    nowMs
                } else {
                    slgPlayerData.staminaUpdatedAtMs + gainedStamina * recoverIntervalMs
                }
                slgPlayerData = slgPlayerData.copy(stamina = nextStamina, staminaUpdatedAtMs = nextUpdatedAtMs)
            }
        } else if (slgPlayerData.stamina >= SlgConfigModule.staminaMax) {
            slgPlayerData = slgPlayerData.copy(staminaUpdatedAtMs = nowMs)
        }

        // 2. 清理过期护盾与燃烧状态
        if (slgPlayerData.shieldEndTimeMs in 1L..nowMs) {
            slgPlayerData = slgPlayerData.copy(shieldEndTimeMs = 0L)
        }
        if (slgPlayerData.burnEndTimeMs in 1L..nowMs) {
            slgPlayerData = slgPlayerData.copy(burnEndTimeMs = 0L)
        }

        // 3. 结算所有到期队列
        val finishedQueues = slgPlayerData.queues.filter { it.finishTimeMs <= nowMs }
        if (finishedQueues.isEmpty()) {
            if (slgPlayerData != playerActorState.dbPlayer.slgData) {
                playerActorState.dbPlayer = playerActorState.dbPlayer.copy(slgData = slgPlayerData)
            }
            return emptyList()
        }

        val remainingQueues = slgPlayerData.queues.filter { it.finishTimeMs > nowMs }
        val updatedBuildings = slgPlayerData.buildings.toMutableMap()
        val updatedTechLevels = slgPlayerData.techLevels.toMutableMap()
        val updatedIdleTroops = slgPlayerData.idleTroops.toMutableMap()
        var updatedWallHp = slgPlayerData.wallHp

        for (queue in finishedQueues) {
            when (queue.queueType) {
                QUEUE_BUILD -> {
                    val previousBuilding = updatedBuildings[queue.targetId]
                    updatedBuildings[queue.targetId] = SlgBuildingData(
                        buildingType = queue.targetId,
                        level = queue.targetLevel,
                        lastCollectAtMs = previousBuilding?.lastCollectAtMs ?: nowMs,
                    )
                    if (queue.targetId == 13) {
                        val newMaxWallHp = SlgBuildingConfigModule.getConfig(13, queue.targetLevel)?.wallHp ?: updatedWallHp
                        updatedWallHp = maxOf(updatedWallHp, newMaxWallHp)
                    }
                }
                QUEUE_TECH -> {
                    updatedTechLevels[queue.targetId] = queue.targetLevel
                }
                QUEUE_TRAIN -> {
                    updatedIdleTroops[queue.targetId] = (updatedIdleTroops[queue.targetId] ?: 0) + queue.targetLevel
                }
                QUEUE_HEAL -> {
                    for ((unitId, count) in queue.batchUnitCounts) {
                        if (count > 0) {
                            updatedIdleTroops[unitId] = (updatedIdleTroops[unitId] ?: 0) + count
                        }
                    }
                }
            }
        }

        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            slgData = slgPlayerData.copy(
                buildings = updatedBuildings,
                queues = remainingQueues,
                techLevels = updatedTechLevels,
                idleTroops = updatedIdleTroops,
                wallHp = updatedWallHp,
            ),
        )
        recalculatePower(playerActorState)

        val citySnapshot = buildCitySnapshot(playerActorState)
        val queueFinishPushes = finishedQueues.map { queue ->
            SlgQueueFinishPush.newBuilder()
                .setQueueId(queue.queueId)
                .setQueueType(queue.queueType)
                .setTargetId(queue.targetId)
                .setResultCount(queue.targetLevel)
                .setCity(citySnapshot)
                .build()
        }
        if (pushFinish) {
            for (queueFinishPush in queueFinishPushes) {
                playerService.postToClient(playerActorState, queueFinishPush)
            }
        }
        return queueFinishPushes
    }

    /*
     功能：重算并回写玩家 SLG 综合战力。
     */
    fun recalculatePower(playerActorState: PlayerActorState): Long {
        val power = slgAttrTableManager.calculateTotalPower(playerActorState.dbPlayer)
        if (playerActorState.dbPlayer.slgData.totalPower != power) {
            playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
                slgData = playerActorState.dbPlayer.slgData.copy(totalPower = power),
            )
        }
        return power
    }

    /*
     功能：一键收取单个或全部资源田累计产出（上限 12 小时）。
     */
    suspend fun handleResourceCollect(playerActor: PlayerActor, slgResourceCollectReq: SlgResourceCollectReq): SlgResourceCollectResp {
        val playerActorState = playerActor.state
        // 1. 先结算到期队列与体力，并筛选本次待收取的资源田列表
        settleCompletedQueuesAndStamina(playerActorState)
        val nowMs = GameClock.nowMillis()
        val updatedBuildings = playerActorState.dbPlayer.slgData.buildings.toMutableMap()
        val resourceTypes = listOf(2, 3, 4, 5).filter { slgResourceCollectReq.buildingType == 0 || slgResourceCollectReq.buildingType == it }

        var gainedFood = 0L
        var gainedWood = 0L
        var gainedStone = 0L
        var gainedGold = 0L

        // 2. 逐个资源田按离线时长计算待收产出并刷新收取时间戳
        for (buildingType in resourceTypes) {
            val buildingData = updatedBuildings[buildingType] ?: continue
            val pendingResource = calcPendingResource(buildingType, buildingData.level, buildingData.lastCollectAtMs, nowMs)
            if (pendingResource <= 0L) {
                continue
            }
            updatedBuildings[buildingType] = buildingData.copy(lastCollectAtMs = nowMs)
            when (buildingType) {
                2 -> gainedFood += pendingResource
                3 -> gainedWood += pendingResource
                4 -> gainedStone += pendingResource
                5 -> gainedGold += pendingResource
            }
        }

        // 3. 将累计资源发放入背包、回写建筑状态并返回收取响应
        val addedResourceMap = LinkedHashMap<Int, Long>()
        if (gainedFood > 0L) {
            addedResourceMap[ItemConfigModule.ITEM_SLG_FOOD] = gainedFood
        }
        if (gainedWood > 0L) {
            addedResourceMap[ItemConfigModule.ITEM_SLG_WOOD] = gainedWood
        }
        if (gainedStone > 0L) {
            addedResourceMap[ItemConfigModule.ITEM_SLG_STONE] = gainedStone
        }
        if (gainedGold > 0L) {
            addedResourceMap[ItemConfigModule.ITEM_SLG_GOLD] = gainedGold
        }
        if (addedResourceMap.isNotEmpty()) {
            playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
                slgData = playerActorState.dbPlayer.slgData.copy(buildings = updatedBuildings),
            )
            itemService.addItems(playerActorState, addedResourceMap)
        }

        return SlgResourceCollectResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setGainedFood(gainedFood)
            .setGainedWood(gainedWood)
            .setGainedStone(gainedStone)
            .setGainedGold(gainedGold)
            .setCity(buildCitySnapshot(playerActorState))
            .build()
    }

    /*
     功能：发起内城建筑升级（默认支持 2 条建筑并发队列）。
     */
    suspend fun handleBuildUpgrade(playerActor: PlayerActor, slgBuildUpgradeReq: SlgBuildUpgradeReq): SlgBuildUpgradeResp {
        val playerActorState = playerActor.state
        // 1. 先结算到期队列，并校验建筑存在性、满级上限与双建造队列空闲度
        settleCompletedQueuesAndStamina(playerActorState)
        val slgPlayerData = playerActorState.dbPlayer.slgData
        val buildingType = slgBuildUpgradeReq.buildingType
        val currentBuilding = slgPlayerData.buildings[buildingType]
            ?: return SlgBuildUpgradeResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        val maxLevel = SlgBuildingConfigModule.getMaxLevel(buildingType)
        if (currentBuilding.level >= maxLevel) {
            return SlgBuildUpgradeResp.newBuilder().setCode(ErrorCode.SlgBuildMaxLevel).build()
        }
        val activeBuildQueues = slgPlayerData.queues.filter { it.queueType == QUEUE_BUILD }
        if (activeBuildQueues.size >= 2 || activeBuildQueues.any { it.targetId == buildingType }) {
            return SlgBuildUpgradeResp.newBuilder().setCode(ErrorCode.SlgBuildQueueBusy).build()
        }
        // 2. 校验下一级前置城堡等级并扣除升级所需四类资源
        val nextLevel = currentBuilding.level + 1
        val nextBuildingConfig = SlgBuildingConfigModule.getConfig(buildingType, nextLevel)
            ?: return SlgBuildUpgradeResp.newBuilder().setCode(ErrorCode.SlgBuildMaxLevel).build()
        if (nextBuildingConfig.reqCastleLevel > slgPlayerData.castleLevel) {
            return SlgBuildUpgradeResp.newBuilder().setCode(ErrorCode.SlgBuildPreCondNotMet).build()
        }
        if (!deductResources(playerActorState, nextBuildingConfig.costFood, nextBuildingConfig.costWood, nextBuildingConfig.costStone, nextBuildingConfig.costGold)) {
            return SlgBuildUpgradeResp.newBuilder().setCode(ErrorCode.SlgResourceNotEnough).build()
        }
        // 3. 创建建造队列写入主档并返回最新内城快照
        val nowMs = GameClock.nowMillis()
        val buildQueue = SlgQueueData(
            queueId = "build_${buildingType}_${UUID.randomUUID().toString().take(8)}",
            queueType = QUEUE_BUILD,
            targetId = buildingType,
            targetLevel = nextLevel,
            startTimeMs = nowMs,
            finishTimeMs = nowMs + nextBuildingConfig.upgradeSec * 1000L,
            maxHelpCount = 5 + slgPlayerData.castleLevel,
        )
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            slgData = playerActorState.dbPlayer.slgData.copy(queues = playerActorState.dbPlayer.slgData.queues + buildQueue),
        )
        return SlgBuildUpgradeResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setQueue(toQueueProto(buildQueue))
            .setCity(buildCitySnapshot(playerActorState))
            .build()
    }

    /*
     功能：使用加速道具缩短建筑/科技/造兵/治疗队列剩余时间，归零则立即触发完工结算。
     */
    suspend fun handleQueueSpeedup(playerActor: PlayerActor, slgQueueSpeedupReq: SlgQueueSpeedupReq): SlgQueueSpeedupResp {
        val playerActorState = playerActor.state
        // 1. 先结算到期队列，并校验加速道具配置、目标队列存在性与道具余量
        settleCompletedQueuesAndStamina(playerActorState)
        val count = slgQueueSpeedupReq.count.coerceAtLeast(1)
        val itemConfig = ItemConfigModule.getItemConfig(slgQueueSpeedupReq.itemId)
            ?: return SlgQueueSpeedupResp.newBuilder().setCode(ErrorCode.SlgSpeedupItemInvalid).build()
        if (itemConfig.effectParam1 <= 0L || itemConfig.effectParam2 != 0L) {
            return SlgQueueSpeedupResp.newBuilder().setCode(ErrorCode.SlgSpeedupItemInvalid).build()
        }
        val slgPlayerData = playerActorState.dbPlayer.slgData
        val targetQueue = slgPlayerData.queues.firstOrNull { it.queueId == slgQueueSpeedupReq.queueId }
            ?: return SlgQueueSpeedupResp.newBuilder().setCode(ErrorCode.SlgQueueNotFound).build()
        if (!itemService.costItems(playerActorState, mapOf(slgQueueSpeedupReq.itemId to count.toLong()))) {
            return SlgQueueSpeedupResp.newBuilder().setCode(ErrorCode.ItemNotEnough).build()
        }
        // 2. 扣减目标队列剩余完工时间并回写队列列表
        val reduceMs = itemConfig.effectParam1 * 1000L * count
        val updatedQueues = playerActorState.dbPlayer.slgData.queues.map { queue ->
            if (queue.queueId == targetQueue.queueId) {
                queue.copy(finishTimeMs = (queue.finishTimeMs - reduceMs).coerceAtLeast(queue.startTimeMs))
            } else {
                queue
            }
        }
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            slgData = playerActorState.dbPlayer.slgData.copy(queues = updatedQueues),
        )
        // 3. 立即触发完工结算，若该队列已完工则同步排行榜并返回最新快照
        val finishedPushes = settleCompletedQueuesAndStamina(playerActorState)
        val isFinished = finishedPushes.any { it.queueId == targetQueue.queueId }
        if (isFinished) {
            rankService.syncPlayerRank(playerActorState.dbPlayer)
        }
        return SlgQueueSpeedupResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setFinished(isFinished)
            .setCity(buildCitySnapshot(playerActorState))
            .build()
    }

    /*
     功能：开始研究指定学院科技。
     */
    suspend fun handleTechResearch(playerActor: PlayerActor, slgTechResearchReq: SlgTechResearchReq): SlgTechResearchResp {
        val playerActorState = playerActor.state
        // 1. 先结算到期队列，并校验科技类型、队列空闲、满级、学院等级与前置科技
        settleCompletedQueuesAndStamina(playerActorState)
        val slgPlayerData = playerActorState.dbPlayer.slgData
        val techConfig = SlgTechConfigModule.getConfig(slgTechResearchReq.techId)
            ?: return SlgTechResearchResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        if (techConfig.category == SlgTechConfigModule.CATEGORY_ALLIANCE) {
            return SlgTechResearchResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }
        if (slgPlayerData.queues.any { it.queueType == QUEUE_TECH }) {
            return SlgTechResearchResp.newBuilder().setCode(ErrorCode.SlgTechQueueBusy).build()
        }
        val currentLevel = slgPlayerData.techLevels[techConfig.techId] ?: 0
        if (currentLevel >= techConfig.maxLevel) {
            return SlgTechResearchResp.newBuilder().setCode(ErrorCode.SlgTechMaxLevel).build()
        }
        val academyLevel = slgPlayerData.buildings[10]?.level ?: 1
        if (academyLevel < techConfig.reqAcademyLevel) {
            return SlgTechResearchResp.newBuilder().setCode(ErrorCode.SlgTechPreCondNotMet).build()
        }
        if (techConfig.preTechId > 0 && (slgPlayerData.techLevels[techConfig.preTechId] ?: 0) <= 0) {
            return SlgTechResearchResp.newBuilder().setCode(ErrorCode.SlgTechPreCondNotMet).build()
        }
        // 2. 按目标等级计算并扣除研究资源消耗
        val nextLevel = currentLevel + 1
        val foodCost = techConfig.baseFood * nextLevel
        val woodCost = techConfig.baseWood * nextLevel
        val stoneCost = techConfig.baseStone * nextLevel
        val goldCost = techConfig.baseGold * nextLevel
        if (!deductResources(playerActorState, foodCost, woodCost, stoneCost, goldCost)) {
            return SlgTechResearchResp.newBuilder().setCode(ErrorCode.SlgResourceNotEnough).build()
        }
        // 3. 创建科技研究队列写入主档并返回最新内城快照
        val nowMs = GameClock.nowMillis()
        val techQueue = SlgQueueData(
            queueId = "tech_${techConfig.techId}_${UUID.randomUUID().toString().take(8)}",
            queueType = QUEUE_TECH,
            targetId = techConfig.techId,
            targetLevel = nextLevel,
            startTimeMs = nowMs,
            finishTimeMs = nowMs + techConfig.baseResearchSec * nextLevel * 1000L,
            maxHelpCount = 5 + slgPlayerData.castleLevel,
        )
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            slgData = playerActorState.dbPlayer.slgData.copy(queues = playerActorState.dbPlayer.slgData.queues + techQueue),
        )
        return SlgTechResearchResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setQueue(toQueueProto(techQueue))
            .setCity(buildCitySnapshot(playerActorState))
            .build()
    }

    /*
     功能：兵营训练士兵（支持步/骑/弓/法四大兵种 T1~T4，每个兵营类独立训练队列）。
     */
    suspend fun handleTrainTroop(playerActor: PlayerActor, slgTrainTroopReq: SlgTrainTroopReq): SlgTrainTroopResp {
        val playerActorState = playerActor.state
        // 1. 先结算到期队列，并校验训练数量、兵种解锁前置与同兵营队列空闲
        settleCompletedQueuesAndStamina(playerActorState)
        val count = slgTrainTroopReq.count
        if (count !in 1..50000) {
            return SlgTrainTroopResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }
        val unitConfig = SlgUnitConfigModule.getConfig(slgTrainTroopReq.unitId)
            ?: return SlgTrainTroopResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        val slgPlayerData = playerActorState.dbPlayer.slgData
        if (unitConfig.reqTechId > 0 && (slgPlayerData.techLevels[unitConfig.reqTechId] ?: 0) <= 0) {
            return SlgTrainTroopResp.newBuilder().setCode(ErrorCode.SlgUnitNotUnlocked).build()
        }
        val sameClassBusy = slgPlayerData.queues.any { queue ->
            queue.queueType == QUEUE_TRAIN && SlgUnitConfigModule.getConfig(queue.targetId)?.unitClass == unitConfig.unitClass
        }
        if (sameClassBusy) {
            return SlgTrainTroopResp.newBuilder().setCode(ErrorCode.SlgTrainQueueBusy).build()
        }
        // 2. 计算并扣除造兵所需的四类基础资源
        val foodCost = unitConfig.costFood.toLong() * count
        val woodCost = unitConfig.costWood.toLong() * count
        val stoneCost = unitConfig.costStone.toLong() * count
        val goldCost = unitConfig.costGold.toLong() * count
        if (!deductResources(playerActorState, foodCost, woodCost, stoneCost, goldCost)) {
            return SlgTrainTroopResp.newBuilder().setCode(ErrorCode.SlgResourceNotEnough).build()
        }
        // 3. 创建造兵队列写入主档并返回最新内城快照
        val durationSec = ((count + 9) / 10 * unitConfig.trainSecPerTen).coerceAtLeast(5)
        val nowMs = GameClock.nowMillis()
        val trainQueue = SlgQueueData(
            queueId = "train_${unitConfig.unitId}_${UUID.randomUUID().toString().take(8)}",
            queueType = QUEUE_TRAIN,
            targetId = unitConfig.unitId,
            targetLevel = count,
            startTimeMs = nowMs,
            finishTimeMs = nowMs + durationSec * 1000L,
            maxHelpCount = 5,
        )
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            slgData = playerActorState.dbPlayer.slgData.copy(queues = playerActorState.dbPlayer.slgData.queues + trainQueue),
        )
        return SlgTrainTroopResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setQueue(toQueueProto(trainQueue))
            .setCity(buildCitySnapshot(playerActorState))
            .build()
    }

    /*
     功能：医院治疗重伤兵（支持指定部分治疗或一键全量治疗）。
     */
    suspend fun handleHealWounded(playerActor: PlayerActor, slgHealWoundedReq: SlgHealWoundedReq): SlgHealWoundedResp {
        val playerActorState = playerActor.state
        // 1. 先结算到期队列，并校验治疗队列空闲与待治疗伤兵清单
        settleCompletedQueuesAndStamina(playerActorState)
        val slgPlayerData = playerActorState.dbPlayer.slgData
        if (slgPlayerData.queues.any { it.queueType == QUEUE_HEAL }) {
            return SlgHealWoundedResp.newBuilder().setCode(ErrorCode.SlgHealQueueBusy).build()
        }
        val requestedMap = if (slgHealWoundedReq.unitId2CountMapCount == 0) {
            slgPlayerData.woundedTroops.filterValues { it > 0 }
        } else {
            slgHealWoundedReq.unitId2CountMapMap.filterValues { it > 0 }
        }
        if (requestedMap.isEmpty()) {
            return SlgHealWoundedResp.newBuilder().setCode(ErrorCode.SlgNoWoundedTroops).build()
        }
        // 2. 按实际伤兵余额拆分治疗批次并汇总粮木消耗（造兵成本一半）
        val healBatch = LinkedHashMap<Int, Int>()
        val remainingWounded = slgPlayerData.woundedTroops.toMutableMap()
        var totalFood = 0L
        var totalWood = 0L
        var totalCount = 0
        for ((unitId, requestedCount) in requestedMap) {
            val woundedCount = remainingWounded[unitId] ?: 0
            val actualHealCount = minOf(woundedCount, requestedCount)
            if (actualHealCount <= 0) {
                continue
            }
            val unitConfig = SlgUnitConfigModule.getConfig(unitId) ?: continue
            healBatch[unitId] = actualHealCount
            val remainingCount = woundedCount - actualHealCount
            if (remainingCount <= 0) {
                remainingWounded.remove(unitId)
            } else {
                remainingWounded[unitId] = remainingCount
            }
            totalFood += unitConfig.costFood.toLong() * actualHealCount / 2L
            totalWood += unitConfig.costWood.toLong() * actualHealCount / 2L
            totalCount += actualHealCount
        }
        if (totalCount <= 0) {
            return SlgHealWoundedResp.newBuilder().setCode(ErrorCode.SlgNoWoundedTroops).build()
        }
        if (!deductResources(playerActorState, totalFood, totalWood, 0L, 0L)) {
            return SlgHealWoundedResp.newBuilder().setCode(ErrorCode.SlgResourceNotEnough).build()
        }
        // 3. 创建医院治疗队列、更新剩余伤兵并返回最新内城快照
        val nowMs = GameClock.nowMillis()
        val healSec = (totalCount / 20).coerceIn(5, 1800)
        val healQueue = SlgQueueData(
            queueId = "heal_${UUID.randomUUID().toString().take(8)}",
            queueType = QUEUE_HEAL,
            targetId = 0,
            targetLevel = totalCount,
            startTimeMs = nowMs,
            finishTimeMs = nowMs + healSec * 1000L,
            maxHelpCount = 5 + slgPlayerData.castleLevel,
            batchUnitCounts = healBatch,
        )
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            slgData = playerActorState.dbPlayer.slgData.copy(
                woundedTroops = remainingWounded,
                queues = playerActorState.dbPlayer.slgData.queues + healQueue,
            ),
        )
        return SlgHealWoundedResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setQueue(toQueueProto(healQueue))
            .setCity(buildCitySnapshot(playerActorState))
            .build()
    }

    /*
     功能：盟友帮助点击生效时缩短目标队列剩余时间（每次减少 max(60秒, 1%剩余时间)）。
     */
    fun applyGuildHelpReduction(playerActorState: PlayerActorState, queueId: String, helpCountDelta: Int): Boolean {
        // 1. 校验帮助增量有效并匹配目标队列按次数逐次缩减剩余时间
        if (helpCountDelta <= 0) {
            return false
        }
        val nowMs = GameClock.nowMillis()
        var matched = false
        val updatedQueues = playerActorState.dbPlayer.slgData.queues.map { queue ->
            if (queue.queueId == queueId && queue.helpCount < queue.maxHelpCount) {
                matched = true
                var finishMs = queue.finishTimeMs
                val actualHelps = minOf(helpCountDelta, queue.maxHelpCount - queue.helpCount)
                repeat(actualHelps) {
                    val remainingMs = (finishMs - nowMs).coerceAtLeast(0L)
                    val reductionMs = maxOf(60_000L, remainingMs / 100L)
                    finishMs = (finishMs - reductionMs).coerceAtLeast(nowMs)
                }
                queue.copy(
                    finishTimeMs = finishMs,
                    helpCount = queue.helpCount + actualHelps,
                )
            } else {
                queue
            }
        }
        if (!matched) {
            return false
        }
        // 2. 回写队列状态、立即检查完工结算并向客户端推送内城更新
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            slgData = playerActorState.dbPlayer.slgData.copy(queues = updatedQueues),
        )
        settleCompletedQueuesAndStamina(playerActorState, pushFinish = true)
        playerService.postToClient(
            playerActorState,
            SlgCityUpdatePush.newBuilder().setCity(buildCitySnapshot(playerActorState)).build(),
        )
        return true
    }

    /*
     功能：使用和平护盾道具为本服主城开启保护罩。
     */
    fun handlePeaceShield(playerActor: PlayerActor, slgPeaceShieldReq: SlgPeaceShieldReq): SlgPeaceShieldResp {
        val playerActorState = playerActor.state
        // 1. 结算队列与护盾过期状态，校验并扣除和平护盾道具
        settleCompletedQueuesAndStamina(playerActorState)
        val itemConfig = ItemConfigModule.getItemConfig(slgPeaceShieldReq.itemId)
            ?: return SlgPeaceShieldResp.newBuilder().setCode(ErrorCode.ItemNotFound).build()
        if (slgPeaceShieldReq.itemId != SlgConfigModule.ITEM_SHIELD_8H && slgPeaceShieldReq.itemId != SlgConfigModule.ITEM_SHIELD_24H) {
            return SlgPeaceShieldResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }
        if (!itemService.costItems(playerActorState, mapOf(slgPeaceShieldReq.itemId to 1L))) {
            return SlgPeaceShieldResp.newBuilder().setCode(ErrorCode.ItemNotEnough).build()
        }
        // 2. 延长护盾截止时间并返回结果
        val newEndMs = extendPeaceShield(playerActorState, itemConfig.effectParam1)
        return SlgPeaceShieldResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setShieldEndTimeMs(newEndMs)
            .build()
    }

    /*
     功能：延长或开启主城和平护盾保护时长（供 SLG 快捷开盾与背包直接使用护盾共同复用）。
     */
    fun extendPeaceShield(playerActorState: PlayerActorState, durationSec: Long): Long {
        settleCompletedQueuesAndStamina(playerActorState)
        val nowMs = GameClock.nowMillis()
        val durationMs = durationSec.coerceAtLeast(0L) * 1000L
        val baseTime = maxOf(nowMs, playerActorState.dbPlayer.slgData.shieldEndTimeMs)
        val newEndMs = baseTime + durationMs
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            slgData = playerActorState.dbPlayer.slgData.copy(shieldEndTimeMs = newEndMs),
        )
        return newEndMs
    }

    /*
     功能：处理坐标书签增删查操作。
     */
    fun handleBookmarkOp(playerActor: PlayerActor, slgBookmarkOpReq: SlgBookmarkOpReq): SlgBookmarkOpResp {
        val playerActorState = playerActor.state
        // 1. 确保内城存档已初始化，并按操作类型执行新增或删除书签
        ensureInitialized(playerActorState)
        val updatedBookmarks = playerActorState.dbPlayer.slgData.bookmarks.toMutableList()
        when (slgBookmarkOpReq.op) {
            1 -> {
                if (slgBookmarkOpReq.label.isBlank()) {
                    return SlgBookmarkOpResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
                }
                if (updatedBookmarks.size >= 30) {
                    updatedBookmarks.removeAt(0)
                }
                updatedBookmarks.add(
                    SlgBookmarkData(
                        id = "bm_${UUID.randomUUID().toString().take(8)}",
                        label = slgBookmarkOpReq.label.trim().take(24),
                        mapId = if (slgBookmarkOpReq.mapId > 0) slgBookmarkOpReq.mapId else playerActorState.dbPlayer.effectiveMapId,
                        x = slgBookmarkOpReq.x.coerceIn(0, SlgConfigModule.mapSize - 1),
                        y = slgBookmarkOpReq.y.coerceIn(0, SlgConfigModule.mapSize - 1),
                        tag = slgBookmarkOpReq.tag.coerceIn(1, 3),
                    ),
                )
                playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
                    slgData = playerActorState.dbPlayer.slgData.copy(bookmarks = updatedBookmarks),
                )
            }
            2 -> {
                updatedBookmarks.removeAll { it.id == slgBookmarkOpReq.id }
                playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
                    slgData = playerActorState.dbPlayer.slgData.copy(bookmarks = updatedBookmarks),
                )
            }
        }
        // 2. 组装玩家最新完整书签列表并返回
        val slgBookmarkOpRespBuilder = SlgBookmarkOpResp.newBuilder().setCode(ErrorCode.ErrOk)
        for (bookmark in playerActorState.dbPlayer.slgData.bookmarks) {
            slgBookmarkOpRespBuilder.addBookmarks(
                SlgBookmark.newBuilder()
                    .setId(bookmark.id)
                    .setLabel(bookmark.label)
                    .setMapId(bookmark.mapId)
                    .setX(bookmark.x)
                    .setY(bookmark.y)
                    .setTag(bookmark.tag)
                    .build(),
            )
        }
        return slgBookmarkOpRespBuilder.build()
    }

    /*
     功能：使用体力药水恢复行军体力。
     */
    fun addStamina(playerActorState: PlayerActorState, amount: Int) {
        ensureInitialized(playerActorState)
        val slgPlayerData = playerActorState.dbPlayer.slgData
        val nextStamina = (slgPlayerData.stamina + amount).coerceAtMost(SlgConfigModule.staminaMax * 2)
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            slgData = slgPlayerData.copy(stamina = nextStamina, staminaUpdatedAtMs = GameClock.nowMillis()),
        )
    }

    /*
     功能：扣除玩家四基础资源（走统一 ItemService 背包体系）。
     */
    fun deductResources(playerActorState: PlayerActorState, food: Long, wood: Long, stone: Long, gold: Long): Boolean {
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
        return itemService.costItems(playerActorState, costMap)
    }

    /*
     功能：构建发送给客户端的内城完整快照。
     */
    fun buildCitySnapshot(playerActorState: PlayerActorState, guildTechLevels: Map<Int, Int> = emptyMap()): SlgCitySnapshot {
        // 1. 初始化并填充主城位置、四类资源、体力、城防、科技、兵力与属性面板
        ensureInitialized(playerActorState)
        val nowMs = GameClock.nowMillis()
        val dbPlayer = playerActorState.dbPlayer
        val slgPlayerData = dbPlayer.slgData
        val wallLevel = slgPlayerData.buildings[13]?.level ?: 1
        val maxWallHp = SlgBuildingConfigModule.getConfig(13, wallLevel)?.wallHp ?: 5000
        val effectiveMapId = dbPlayer.effectiveMapId
        val activeCityObjId = if (effectiveMapId != dbPlayer.sectorId && dbPlayer.crossCityObjId > 0L) {
            dbPlayer.crossCityObjId
        } else {
            dbPlayer.slgCityObjId
        }

        val slgCitySnapshotBuilder = SlgCitySnapshot.newBuilder()
            .setSectorId(dbPlayer.sectorId)
            .setCurrentMapId(effectiveMapId)
            .setCityObjId(activeCityObjId)
            .setCityX(slgPlayerData.cityX)
            .setCityY(slgPlayerData.cityY)
            .setFood(itemService.getItemCount(playerActorState, ItemConfigModule.ITEM_SLG_FOOD))
            .setWood(itemService.getItemCount(playerActorState, ItemConfigModule.ITEM_SLG_WOOD))
            .setStone(itemService.getItemCount(playerActorState, ItemConfigModule.ITEM_SLG_STONE))
            .setGold(itemService.getItemCount(playerActorState, ItemConfigModule.ITEM_SLG_GOLD))
            .setStamina(slgPlayerData.stamina)
            .setMaxStamina(SlgConfigModule.staminaMax)
            .setShieldEndTimeMs(slgPlayerData.shieldEndTimeMs)
            .setWallHp(slgPlayerData.wallHp)
            .setMaxWallHp(maxWallHp)
            .setBurnEndTimeMs(slgPlayerData.burnEndTimeMs)
            .putAllTechLevels(slgPlayerData.techLevels)
            .putAllIdleTroops(slgPlayerData.idleTroops)
            .putAllWoundedTroops(slgPlayerData.woundedTroops)
            .setAttrs(slgAttrTableManager.buildAttrPanel(dbPlayer, guildTechLevels))
            .setServerTimeMs(nowMs)

        // 2. 逐项计算建筑待收取产出并组装全部内城建筑列表
        for (buildingType in SlgBuildingConfigModule.allBuildingTypeList) {
            val buildingData = slgPlayerData.buildings[buildingType] ?: SlgBuildingData(buildingType, 1, nowMs)
            val pendingResource = if (buildingType in 2..5) {
                calcPendingResource(buildingType, buildingData.level, buildingData.lastCollectAtMs, nowMs)
            } else {
                0L
            }
            slgCitySnapshotBuilder.addBuildings(
                SlgBuildingInfo.newBuilder()
                    .setBuildingType(buildingData.buildingType)
                    .setLevel(buildingData.level)
                    .setPendingResource(pendingResource)
                    .build(),
            )
        }
        // 3. 依次填充进行中的养成队列、英雄列表与带兵预设编队
        for (queue in slgPlayerData.queues) {
            slgCitySnapshotBuilder.addQueues(toQueueProto(queue))
        }
        for (heroData in slgPlayerData.heroes.values.sortedBy { it.heroId }) {
            slgCitySnapshotBuilder.addHeroes(toHeroProto(heroData))
        }
        for (preset in slgPlayerData.formations.values.sortedBy { it.slotIndex }) {
            slgCitySnapshotBuilder.addPresets(
                SlgFormationPreset.newBuilder()
                    .setSlotIndex(preset.slotIndex)
                    .setName(preset.name)
                    .addAllHeroIds(preset.heroIds)
                    .putAllUnitId2CountMap(preset.unitId2CountMap)
                    .build(),
            )
        }
        return slgCitySnapshotBuilder.build()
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
        val buildingConfig = SlgBuildingConfigModule.getConfig(buildingType, level) ?: return 0L
        val productionPerHour = buildingConfig.attrValue
        if (productionPerHour <= 0L || lastCollectAtMs <= 0L) {
            return 0L
        }
        val elapsedMs = (nowMs - lastCollectAtMs).coerceIn(0L, MAX_OFFLINE_PROD_MILLIS)
        return (productionPerHour * elapsedMs) / 3_600_000L
    }
}
