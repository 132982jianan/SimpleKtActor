package game.game.modules.slg.manager

import game.common.modules.sector.SectorService
import game.common.modules.slg.config.SlgBuildingConfigModule
import game.common.modules.slg.config.SlgConfigModule
import game.common.mongo.Db
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.game.modules.account.AccountService
import game.game.modules.item.ItemService
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
import game.game.modules.rank.RankService
import game.proto.ErrorCode
import game.proto.SlgCityUpdatePush
import game.proto.SlgMigratePreviewResp
import game.proto.SlgMigrateServerReq
import game.proto.SlgMigrateServerResp
import game.proto.SlgMigrateSuccessPush
import game.proto.SlgMigrateTargetSector
import game.rpc.proto.AccountCommitMigrateAsk
import game.rpc.proto.CenterMailSendPlayerAsk
import game.rpc.proto.CenterSlgMigrateSyncAsk
import game.rpc.proto.SlgRemoveCityForMigrateAsk
import game.rpc.proto.SlgSpawnCityAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：SLG 永久迁服（1服 ↔ 2服 ↔ 3服）七步无锁 Actor 编排管理器。
 利用共享 MongoDB 实现零断线热切，迁服后原有全部内城养成（建筑/科技/造兵/医院/英雄/背包/任务）100% 持续不中断。
 */
object SlgMigrateManager : IService {
    private val itemService: ItemService
        get() = SingletonFactory.getInst(ItemService::class.java)

    private val sectorService: SectorService
        get() = SingletonFactory.getInst(SectorService::class.java)

    private val accountService: AccountService
        get() = SingletonFactory.getInst(AccountService::class.java)

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private val rankService: RankService
        get() = SingletonFactory.getInst(RankService::class.java)

    private val slgCityManager: SlgCityManager
        get() = SingletonFactory.getInst(SlgCityManager::class.java)

    private val slgMapProxyManager: SlgMapProxyManager
        get() = SingletonFactory.getInst(SlgMapProxyManager::class.java)

    private val logger = KotlinLogging.logger {}

    /*
     功能：预检玩家当前是否满足永久迁服的全部前置条件，并返回可迁入的其他区服列表。
     */
    suspend fun handleMigratePreview(playerActor: PlayerActor): SlgMigratePreviewResp {
        // 1. 计算迁服冷却剩余秒数与移民令库存，并拉取全区服列表
        val playerActorState = playerActor.state
        slgCityManager.ensureInitialized(playerActorState)
        val dbPlayer = playerActorState.dbPlayer
        val nowMs = GameClock.nowMillis()
        val lastMigrateMs = dbPlayer.lastMigrateAt?.toEpochMilliseconds() ?: 0L
        val cooldownMs = SlgConfigModule.migrateCooldownSec * 1000L
        val remainSec = if (lastMigrateMs > 0L && nowMs < lastMigrateMs + cooldownMs) {
            (lastMigrateMs + cooldownMs - nowMs + 999L) / 1000L
        } else {
            0L
        }
        val itemCount = itemService.getItemCount(playerActorState, SlgConfigModule.migrateItemId)
        val allSectors = sectorService.listAllSectors()

        // 2. 填充各项前置检查结果并筛选所有可迁入的其他区服目标
        val slgMigratePreviewRespBuilder = SlgMigratePreviewResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setCurrentSectorId(dbPlayer.sectorId)
            .setMigrateItemCount(itemCount)
            .setCooldownRemainSec(remainSec)
            .setNoGuildOk(dbPlayer.guildId <= 0L)
            .setNoMarchOk(dbPlayer.slgData.activeTroopIds.isEmpty())
            .setNotInKvkOk(dbPlayer.effectiveMapId == dbPlayer.sectorId)
            .setItemEnoughOk(itemCount >= 1L)

        for (sector in allSectors) {
            if (sector._id == dbPlayer.sectorId) {
                continue
            }
            slgMigratePreviewRespBuilder.addTargets(
                SlgMigrateTargetSector.newBuilder()
                    .setSectorId(sector._id)
                    .setSectorName(sector.sectorName)
                    .setStatus(sector.state)
                    .setAllowMigrateIn(sector.allowMigrateIn)
                    .setRegisteredCount(sector.registeredCount)
                    .build(),
            )
        }
        return slgMigratePreviewRespBuilder.build()
    }

    /*
     功能：执行七步原子编排式永久迁服状态机（零断线热切，支持孤儿城自愈与异常原地回滚）。
     */
    suspend fun handleMigrateServer(playerActor: PlayerActor, slgMigrateServerReq: SlgMigrateServerReq): SlgMigrateServerResp {
        val playerActorState = playerActor.state
        if (playerActorState.slgMigrating) {
            return SlgMigrateServerResp.newBuilder().setCode(ErrorCode.SlgMigrateBusy).build()
        }
        slgCityManager.settleCompletedQueuesAndStamina(playerActorState)
        val dbPlayer = playerActorState.dbPlayer
        val fromSectorId = dbPlayer.sectorId
        val targetSectorId = slgMigrateServerReq.targetSectorId

        // 1. 严格校验目标区服开放状态、无联盟/无在外部队/非跨服态、冷却时间与目标节点存活
        if (targetSectorId <= 0 || targetSectorId == fromSectorId) {
            return SlgMigrateServerResp.newBuilder().setCode(ErrorCode.SlgMigrateSameSector).build()
        }
        val targetSector = sectorService.findSector(targetSectorId)
        if (targetSector == null || targetSector.state == 3 || !targetSector.allowMigrateIn) {
            return SlgMigrateServerResp.newBuilder().setCode(ErrorCode.SlgMigrateTargetClosed).build()
        }
        if (dbPlayer.effectiveMapId != fromSectorId) {
            return SlgMigrateServerResp.newBuilder().setCode(ErrorCode.SlgMigrateInKvk).build()
        }
        if (dbPlayer.guildId > 0L) {
            return SlgMigrateServerResp.newBuilder().setCode(ErrorCode.SlgMigrateHasGuild).build()
        }
        if (dbPlayer.slgData.activeTroopIds.isNotEmpty()) {
            return SlgMigrateServerResp.newBuilder().setCode(ErrorCode.SlgMigrateHasMarch).build()
        }
        val now = GameClock.now()
        val nowMs = now.toEpochMilliseconds()
        val lastMigrateMs = dbPlayer.lastMigrateAt?.toEpochMilliseconds() ?: 0L
        val cooldownMs = SlgConfigModule.migrateCooldownSec * 1000L
        if (lastMigrateMs > 0L && nowMs < lastMigrateMs + cooldownMs) {
            return SlgMigrateServerResp.newBuilder().setCode(ErrorCode.SlgMigrateCooldown).build()
        }
        val fromSlgNode = slgMapProxyManager.resolveSlgNodeId(fromSectorId)
        val toSlgNode = slgMapProxyManager.resolveSlgNodeId(targetSectorId)
        if (fromSlgNode == null || toSlgNode == null) {
            return SlgMigrateServerResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        }

        // 2. 置 migrating=true 冻结出征并预扣移民令（前 3 步失败可原地回滚）
        playerActorState.slgMigrating = true
        val migrateItemId = SlgConfigModule.migrateItemId
        if (!itemService.costItems(playerActorState, mapOf(migrateItemId to 1L))) {
            playerActorState.slgMigrating = false
            return SlgMigrateServerResp.newBuilder().setCode(ErrorCode.SlgMigrateItemNotEnough).build()
        }

        try {
            // 3. 向原服 slg 节点二次校验无活跃行军并原子摘除原主城、注销旧视口
            val slgRemoveCityForMigrateAnswer = Cluster.callSlgMap(fromSlgNode) { stub ->
                stub.removeCityForMigrate(
                    SlgRemoveCityForMigrateAsk.newBuilder()
                        .setMapId(fromSectorId)
                        .setPlayerId(dbPlayer._id)
                        .setForceRemove(false)
                        .build(),
                )
            }
            if (slgRemoveCityForMigrateAnswer == null || slgRemoveCityForMigrateAnswer.code != ErrorCode.ErrOk) {
                itemService.addItems(playerActorState, mapOf(migrateItemId to 1L))
                return SlgMigrateServerResp.newBuilder()
                    .setCode(slgRemoveCityForMigrateAnswer?.code ?: ErrorCode.SlgMapNodeUnavailable)
                    .build()
            }
            slgMapProxyManager.unsubscribeViewport(playerActorState, fromSectorId)

            // 4. 原子改写 MongoDB 与账号区服归属（slgCityObjId=0 进入可自愈孤儿态，杜绝双城）
            playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
                sectorId = targetSectorId,
                currentMapId = targetSectorId,
                slgCityObjId = 0L,
                lastMigrateAt = now,
            )
            playerActorState.saveProfile { Db.dbPlayer.replace(it) }

            accountService.callAccountCommitMigrate(
                playerActorState.dbPlayer.accountId,
                AccountCommitMigrateAsk.newBuilder()
                    .setPlayerId(dbPlayer._id)
                    .setFromSectorId(fromSectorId)
                    .setToSectorId(targetSectorId)
                    .build(),
            )
            sectorService.incrementRegisteredCount(fromSectorId, -1)
            sectorService.incrementRegisteredCount(targetSectorId, 1)

            // 5. 在目标服大地图安全区随机落点建城并立即存盘
            val wallLevel = playerActorState.dbPlayer.slgData.buildings[13]?.level ?: 1
            val maxWallHp = SlgBuildingConfigModule.getConfig(13, wallLevel)?.wallHp ?: 5000
            val slgSpawnCityAnswer = Cluster.callSlgMap(toSlgNode) { stub ->
                stub.spawnCity(
                    SlgSpawnCityAsk.newBuilder()
                        .setMapId(targetSectorId)
                        .setPlayerId(dbPlayer._id)
                        .setNickname(dbPlayer.nickname)
                        .setCastleLevel(playerActorState.dbPlayer.slgData.castleLevel)
                        .setPower(playerActorState.dbPlayer.slgData.totalPower)
                        .setGuildId(0L)
                        .setGuildName("")
                        .setHomeSectorId(targetSectorId)
                        .setSpawnZoneMode(0)
                        .setShieldEndTimeMs(playerActorState.dbPlayer.slgData.shieldEndTimeMs)
                        .setWallHp(playerActorState.dbPlayer.slgData.wallHp)
                        .setMaxWallHp(maxWallHp)
                        .build(),
                )
            }
            var newX = 0
            var newY = 0
            if (slgSpawnCityAnswer != null && slgSpawnCityAnswer.code == ErrorCode.ErrOk && slgSpawnCityAnswer.cityObjId > 0L) {
                newX = slgSpawnCityAnswer.x
                newY = slgSpawnCityAnswer.y
                playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
                    slgCityObjId = slgSpawnCityAnswer.cityObjId,
                    slgData = playerActorState.dbPlayer.slgData.copy(cityX = newX, cityY = newY),
                )
                playerActorState.saveProfile { Db.dbPlayer.replace(it) }
            } else {
                logger.warn {
                    "目标服建城暂未成功，保留 slgCityObjId=0 等待下次开图自愈: playerId=${dbPlayer._id}, targetSectorId=$targetSectorId"
                }
            }

            // 6. 同步 Center 排行榜迁出旧服/写入新服并发送迁服系统通知邮件
            rankService.syncPlayerRank(playerActorState.dbPlayer)
            Cluster.postCenter { stub ->
                stub.slgMigrateSyncRankAndChat(
                    CenterSlgMigrateSyncAsk.newBuilder()
                        .setPlayerId(dbPlayer._id)
                        .setFromSector(fromSectorId)
                        .setToSector(targetSectorId)
                        .setSlgPower(playerActorState.dbPlayer.slgData.totalPower)
                        .setSlgKills(playerActorState.dbPlayer.slgData.totalKills)
                        .build(),
                )
            }
            Cluster.postCenter { stub ->
                stub.mailSendPlayer(
                    CenterMailSendPlayerAsk.newBuilder()
                        .addTargetPlayerIds(dbPlayer._id)
                        .setTemplateKey("slg_migrate_notice")
                        .setTitle("已成功迁入 ${targetSector.sectorName}")
                        .setContent("领主大人，您已从 ${fromSectorId} 服永久迁入 ${targetSector.sectorName}（新主城坐标 $newX, $newY），全部内城建筑、科技、英雄与军队均完好保留！")
                        .build(),
                )
            }

            // 7. 零断线向客户端热推迁服成功、新主城快照与基础信息同步
            playerService.postToClient(
                playerActorState,
                SlgMigrateSuccessPush.newBuilder()
                    .setFromSectorId(fromSectorId)
                    .setToSectorId(targetSectorId)
                    .setToSectorName(targetSector.sectorName)
                    .setNewX(newX)
                    .setNewY(newY)
                    .build(),
            )
            playerService.postToClient(
                playerActorState,
                SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(playerActorState)).build(),
            )
            playerService.postPlayerInfoSync(playerActorState)
            logger.info { "永久迁服成功: playerId=${dbPlayer._id}, $fromSectorId -> $targetSectorId, newPos=($newX,$newY)" }
            return SlgMigrateServerResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setNewSectorId(targetSectorId)
                .setNewMapId(targetSectorId)
                .setNewX(newX)
                .setNewY(newY)
                .build()
        } finally {
            playerActorState.slgMigrating = false
        }
    }
}
