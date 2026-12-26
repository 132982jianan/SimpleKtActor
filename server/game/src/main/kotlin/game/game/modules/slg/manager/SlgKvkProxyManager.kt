package game.game.modules.slg.manager

import game.common.modules.slg.config.SlgBuildingConfigModule
import game.common.modules.slg.config.SlgConfigModule
import game.common.modules.slg.config.SlgKvkConfigModule
import game.common.mongo.Db
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.item.ItemService
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
import game.proto.ErrorCode
import game.proto.SlgCityUpdatePush
import game.proto.SlgKvkEnterResp
import game.proto.SlgKvkExitResp
import game.proto.SlgKvkInfoResp
import game.rpc.proto.CenterSlgKvkGetInfoAsk
import game.rpc.proto.GameSlgKvkForceReturnAnswer
import game.rpc.proto.GameSlgKvkForceReturnAsk
import game.rpc.proto.SlgRemoveCityForMigrateAsk
import game.rpc.proto.SlgSpawnCityAsk
import game.rpc.proto.SlgToggleCrossShadowAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：Game 侧跨服 KvK 战场进出管理器（参考 LF CROSS_FIGHT_ENTER/EXIT），原服主城挂保护虚影、跨服图按阵营落点，赛终安全返乡。
 */
object SlgKvkProxyManager : IService {
    private val itemService: ItemService
        get() = SingletonFactory.getInst(ItemService::class.java)

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private val slgCityManager: SlgCityManager
        get() = SingletonFactory.getInst(SlgCityManager::class.java)

    private val slgMapProxyManager: SlgMapProxyManager
        get() = SingletonFactory.getInst(SlgMapProxyManager::class.java)

    private val logger = KotlinLogging.logger {}

    /*
     功能：查询当前跨服 KvK 赛程阶段与三域阵营积分。
     */
    suspend fun handleKvkInfo(playerActor: PlayerActor): SlgKvkInfoResp {
        // 1. 初始化内城状态并向 Center 查询当前 KvK 赛季阶段与积分
        val playerActorState = playerActor.state
        slgCityManager.ensureInitialized(playerActorState)
        val dbPlayer = playerActorState.dbPlayer
        val centerSlgKvkGetInfoAnswer = Cluster.callCenter { stub ->
            stub.slgKvkGetInfo(
                CenterSlgKvkGetInfoAsk.newBuilder()
                    .setPlayerId(dbPlayer._id)
                    .setSectorId(dbPlayer.sectorId)
                    .build(),
            )
        }
        // 2. 结合默认配置与背包传送令数量组装 KvK 赛程响应
        val kvkMapId = centerSlgKvkGetInfoAnswer?.kvkMapId?.takeIf { it > 0 } ?: SlgKvkConfigModule.defaultSeasonConfig.kvkMapId
        val slgKvkInfoRespBuilder = SlgKvkInfoResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setSeasonId(centerSlgKvkGetInfoAnswer?.seasonId ?: SlgKvkConfigModule.defaultSeasonConfig.seasonId)
            .setSeasonName(centerSlgKvkGetInfoAnswer?.seasonName?.ifEmpty { SlgKvkConfigModule.defaultSeasonConfig.name } ?: SlgKvkConfigModule.defaultSeasonConfig.name)
            .setPhase(centerSlgKvkGetInfoAnswer?.phase ?: 0)
            .setPhaseEndTimeMs(centerSlgKvkGetInfoAnswer?.phaseEndTimeMs ?: 0L)
            .setKvkMapId(kvkMapId)
            .setInKvkMap(dbPlayer.effectiveMapId == kvkMapId)
            .setTeleportItemCount(itemService.getItemCount(playerActorState, SlgConfigModule.kvkTeleportItemId))
            .setMyKvkScore(centerSlgKvkGetInfoAnswer?.myKvkScore ?: 0L)
        if (centerSlgKvkGetInfoAnswer != null) {
            slgKvkInfoRespBuilder.addAllSectorScores(centerSlgKvkGetInfoAnswer.sectorScoresList)
        }
        return slgKvkInfoRespBuilder.build()
    }

    /*
     功能：传送进入跨服 KvK 战场（原服留保护虚影，跨服地图按本服阵营分区落点，内城养成 100% 持续不中断）。
     */
    suspend fun handleKvkEnter(playerActor: PlayerActor): SlgKvkEnterResp {
        val playerActorState = playerActor.state
        if (playerActorState.slgMigrating) {
            return SlgKvkEnterResp.newBuilder().setCode(ErrorCode.SlgMigrateBusy).build()
        }
        slgCityManager.settleCompletedQueuesAndStamina(playerActorState)
        val dbPlayer = playerActorState.dbPlayer
        val centerSlgKvkGetInfoAnswer = Cluster.callCenter { stub ->
            stub.slgKvkGetInfo(
                CenterSlgKvkGetInfoAsk.newBuilder()
                    .setPlayerId(dbPlayer._id)
                    .setSectorId(dbPlayer.sectorId)
                    .build(),
            )
        } ?: return SlgKvkEnterResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()

        // phase == 3 表示 Fighting 激战期
        if (centerSlgKvkGetInfoAnswer.phase != 3) {
            return SlgKvkEnterResp.newBuilder().setCode(ErrorCode.SlgKvkNotFighting).build()
        }
        val kvkMapId = centerSlgKvkGetInfoAnswer.kvkMapId
        if (dbPlayer.effectiveMapId == kvkMapId) {
            return SlgKvkEnterResp.newBuilder().setCode(ErrorCode.SlgKvkAlreadyIn).build()
        }
        if (dbPlayer.slgData.activeTroopIds.isNotEmpty()) {
            return SlgKvkEnterResp.newBuilder().setCode(ErrorCode.SlgMigrateHasMarch).build()
        }

        val homeSlgNode = slgMapProxyManager.resolveSlgNodeId(dbPlayer.sectorId)
        val kvkSlgNode = slgMapProxyManager.resolveSlgNodeId(kvkMapId)
        if (homeSlgNode == null || kvkSlgNode == null) {
            return SlgKvkEnterResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        }

        val teleportItemId = SlgConfigModule.kvkTeleportItemId
        if (!itemService.costItems(playerActorState, mapOf(teleportItemId to 1L))) {
            return SlgKvkEnterResp.newBuilder().setCode(ErrorCode.SlgKvkItemNotEnough).build()
        }

        playerActorState.slgMigrating = true
        try {
            // 1. 原服主城开启跨服保护虚影
            slgMapProxyManager.ensureCitySpawned(playerActorState)
            Cluster.callSlgMap(homeSlgNode) { stub ->
                stub.toggleCrossShadow(
                    SlgToggleCrossShadowAsk.newBuilder()
                        .setMapId(dbPlayer.sectorId)
                        .setPlayerId(dbPlayer._id)
                        .setShadowOn(true)
                        .build(),
                )
            }
            slgMapProxyManager.unsubscribeViewport(playerActorState, dbPlayer.sectorId)

            // 2. 跨服地图按本服阵营分出生区建临时城
            val wallLevel = playerActorState.dbPlayer.slgData.buildings[13]?.level ?: 1
            val maxWallHp = SlgBuildingConfigModule.getConfig(13, wallLevel)?.wallHp ?: 5000
            val slgSpawnCityAnswer = Cluster.callSlgMap(kvkSlgNode) { stub ->
                stub.spawnCity(
                    SlgSpawnCityAsk.newBuilder()
                        .setMapId(kvkMapId)
                        .setPlayerId(dbPlayer._id)
                        .setNickname(dbPlayer.nickname)
                        .setCastleLevel(playerActorState.dbPlayer.slgData.castleLevel)
                        .setPower(playerActorState.dbPlayer.slgData.totalPower)
                        .setGuildId(dbPlayer.guildId)
                        .setGuildName(dbPlayer.guildName)
                        .setHomeSectorId(dbPlayer.sectorId)
                        .setSpawnZoneMode(1)
                        .setShieldEndTimeMs(playerActorState.dbPlayer.slgData.shieldEndTimeMs)
                        .setWallHp(playerActorState.dbPlayer.slgData.wallHp)
                        .setMaxWallHp(maxWallHp)
                        .build(),
                )
            }
            if (slgSpawnCityAnswer == null || slgSpawnCityAnswer.code != ErrorCode.ErrOk || slgSpawnCityAnswer.cityObjId <= 0L) {
                // 回滚原服虚影与传送令
                Cluster.postSlgMap(homeSlgNode) { stub ->
                    stub.toggleCrossShadow(
                        SlgToggleCrossShadowAsk.newBuilder()
                            .setMapId(dbPlayer.sectorId)
                            .setPlayerId(dbPlayer._id)
                            .setShadowOn(false)
                            .build(),
                    )
                }
                itemService.addItems(playerActorState, mapOf(teleportItemId to 1L))
                return SlgKvkEnterResp.newBuilder()
                    .setCode(slgSpawnCityAnswer?.code ?: ErrorCode.SlgMapNodeUnavailable)
                    .build()
            }

            playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
                currentMapId = kvkMapId,
                crossCityObjId = slgSpawnCityAnswer.cityObjId,
                slgData = playerActorState.dbPlayer.slgData.copy(cityX = slgSpawnCityAnswer.x, cityY = slgSpawnCityAnswer.y),
            )
            playerActorState.saveProfile { Db.dbPlayer.replace(it) }
            playerService.postToClient(
                playerActorState,
                SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(playerActorState)).build(),
            )
            logger.info { "玩家进入跨服 KvK 战场: playerId=${dbPlayer._id}, homeSector=${dbPlayer.sectorId}, kvkPos=(${slgSpawnCityAnswer.x},${slgSpawnCityAnswer.y})" }
            return SlgKvkEnterResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setKvkMapId(kvkMapId)
                .setNewX(slgSpawnCityAnswer.x)
                .setNewY(slgSpawnCityAnswer.y)
                .build()
        } finally {
            playerActorState.slgMigrating = false
        }
    }

    /*
     功能：主动离开跨服 KvK 战场返回本服（销毁跨服临时城，解除本服主城保护虚影）。
     */
    suspend fun handleKvkExit(playerActor: PlayerActor): SlgKvkExitResp {
        // 1. 校验玩家当前位于跨服地图并解析跨服与本服 SLG 节点
        val playerActorState = playerActor.state
        val dbPlayer = playerActorState.dbPlayer
        if (dbPlayer.effectiveMapId == dbPlayer.sectorId) {
            return SlgKvkExitResp.newBuilder().setCode(ErrorCode.SlgKvkNotIn).build()
        }
        val kvkMapId = dbPlayer.effectiveMapId
        val kvkSlgNode = slgMapProxyManager.resolveSlgNodeId(kvkMapId)
        val homeSlgNode = slgMapProxyManager.resolveSlgNodeId(dbPlayer.sectorId)

        // 2. 销毁跨服地图临时主城并取消跨服视口订阅
        if (kvkSlgNode != null) {
            Cluster.callSlgMap(kvkSlgNode) { stub ->
                stub.removeCityForMigrate(
                    SlgRemoveCityForMigrateAsk.newBuilder()
                        .setMapId(kvkMapId)
                        .setPlayerId(dbPlayer._id)
                        .setForceRemove(true)
                        .build(),
                )
            }
            slgMapProxyManager.unsubscribeViewport(playerActorState, kvkMapId)
        }

        // 3. 解除原服主城的跨服保护虚影并取回本服坐标
        var homeX = dbPlayer.slgData.cityX
        var homeY = dbPlayer.slgData.cityY
        if (homeSlgNode != null) {
            val slgToggleCrossShadowAnswer = Cluster.callSlgMap(homeSlgNode) { stub ->
                stub.toggleCrossShadow(
                    SlgToggleCrossShadowAsk.newBuilder()
                        .setMapId(dbPlayer.sectorId)
                        .setPlayerId(dbPlayer._id)
                        .setShadowOn(false)
                        .build(),
                )
            }
            if (slgToggleCrossShadowAnswer != null && slgToggleCrossShadowAnswer.code == ErrorCode.ErrOk) {
                homeX = slgToggleCrossShadowAnswer.homeX
                homeY = slgToggleCrossShadowAnswer.homeY
            }
        }

        // 4. 切回本服地图状态、立即落库并推送主城快照给客户端
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            currentMapId = dbPlayer.sectorId,
            crossCityObjId = 0L,
            slgData = playerActorState.dbPlayer.slgData.copy(cityX = homeX, cityY = homeY),
        )
        playerActorState.saveProfile { Db.dbPlayer.replace(it) }
        playerService.postToClient(
            playerActorState,
            SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(playerActorState)).build(),
        )
        return SlgKvkExitResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setHomeMapId(dbPlayer.sectorId)
            .setHomeX(homeX)
            .setHomeY(homeY)
            .build()
    }

    /*
     功能：受理 Center KvK 结算期强制返乡回调（在线玩家切回本服并解除虚影）。
     */
    suspend fun applyForceReturn(playerActor: PlayerActor, gameSlgKvkForceReturnAsk: GameSlgKvkForceReturnAsk): GameSlgKvkForceReturnAnswer {
        if (playerActor.state.dbPlayer.effectiveMapId != playerActor.state.dbPlayer.sectorId) {
            handleKvkExit(playerActor)
        }
        return GameSlgKvkForceReturnAnswer.newBuilder().setOk(true).build()
    }
}
