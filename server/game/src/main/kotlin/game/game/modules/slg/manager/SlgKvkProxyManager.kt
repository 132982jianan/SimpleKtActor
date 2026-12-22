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
import game.game.modules.player.model.Player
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
    suspend fun handleKvkInfo(player: Player): SlgKvkInfoResp {
        // 1. 初始化内城状态并向 Center 查询当前 KvK 赛季阶段与积分
        slgCityManager.ensureInitialized(player)
        val db = player.dbPlayer
        val centerAns = Cluster.callCenter { stub ->
            stub.slgKvkGetInfo(
                CenterSlgKvkGetInfoAsk.newBuilder()
                    .setPlayerId(db._id)
                    .setSectorId(db.sectorId)
                    .build(),
            )
        }
        // 2. 结合默认配置与背包传送令数量组装 KvK 赛程响应
        val kvkMapId = centerAns?.kvkMapId?.takeIf { it > 0 } ?: SlgKvkConfigModule.defaultSeasonConfig.kvkMapId
        val builder = SlgKvkInfoResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setSeasonId(centerAns?.seasonId ?: SlgKvkConfigModule.defaultSeasonConfig.seasonId)
            .setSeasonName(centerAns?.seasonName?.ifEmpty { SlgKvkConfigModule.defaultSeasonConfig.name } ?: SlgKvkConfigModule.defaultSeasonConfig.name)
            .setPhase(centerAns?.phase ?: 0)
            .setPhaseEndTimeMs(centerAns?.phaseEndTimeMs ?: 0L)
            .setKvkMapId(kvkMapId)
            .setInKvkMap(db.effectiveMapId == kvkMapId)
            .setTeleportItemCount(itemService.getItemCount(player, SlgConfigModule.kvkTeleportItemId))
            .setMyKvkScore(centerAns?.myKvkScore ?: 0L)
        if (centerAns != null) {
            builder.addAllSectorScores(centerAns.sectorScoresList)
        }
        return builder.build()
    }

    /*
     功能：传送进入跨服 KvK 战场（原服留保护虚影，跨服地图按本服阵营分区落点，内城养成 100% 持续不中断）。
     */
    suspend fun handleKvkEnter(player: Player): SlgKvkEnterResp {
        if (player.slgMigrating) {
            return SlgKvkEnterResp.newBuilder().setCode(ErrorCode.SlgMigrateBusy).build()
        }
        slgCityManager.settleCompletedQueuesAndStamina(player)
        val db = player.dbPlayer
        val centerAns = Cluster.callCenter { stub ->
            stub.slgKvkGetInfo(
                CenterSlgKvkGetInfoAsk.newBuilder()
                    .setPlayerId(db._id)
                    .setSectorId(db.sectorId)
                    .build(),
            )
        } ?: return SlgKvkEnterResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()

        // phase == 3 表示 Fighting 激战期
        if (centerAns.phase != 3) {
            return SlgKvkEnterResp.newBuilder().setCode(ErrorCode.SlgKvkNotFighting).build()
        }
        val kvkMapId = centerAns.kvkMapId
        if (db.effectiveMapId == kvkMapId) {
            return SlgKvkEnterResp.newBuilder().setCode(ErrorCode.SlgKvkAlreadyIn).build()
        }
        if (db.slgData.activeTroopIds.isNotEmpty()) {
            return SlgKvkEnterResp.newBuilder().setCode(ErrorCode.SlgMigrateHasMarch).build()
        }

        val homeSlgNode = slgMapProxyManager.resolveSlgNodeId(db.sectorId)
        val kvkSlgNode = slgMapProxyManager.resolveSlgNodeId(kvkMapId)
        if (homeSlgNode == null || kvkSlgNode == null) {
            return SlgKvkEnterResp.newBuilder().setCode(ErrorCode.SlgMapNodeUnavailable).build()
        }

        val tpItemId = SlgConfigModule.kvkTeleportItemId
        if (!itemService.costItems(player, mapOf(tpItemId to 1L))) {
            return SlgKvkEnterResp.newBuilder().setCode(ErrorCode.SlgKvkItemNotEnough).build()
        }

        player.slgMigrating = true
        try {
            // 1. 原服主城开启跨服保护虚影
            slgMapProxyManager.ensureCitySpawned(player)
            Cluster.callSlgMap(homeSlgNode) { stub ->
                stub.toggleCrossShadow(
                    SlgToggleCrossShadowAsk.newBuilder()
                        .setMapId(db.sectorId)
                        .setPlayerId(db._id)
                        .setShadowOn(true)
                        .build(),
                )
            }
            slgMapProxyManager.unsubscribeViewport(player, db.sectorId)

            // 2. 跨服地图按本服阵营分出生区建临时城
            val wallLevel = player.dbPlayer.slgData.buildings[13]?.level ?: 1
            val maxWallHp = SlgBuildingConfigModule.getConfig(13, wallLevel)?.wallHp ?: 5000
            val spawnAns = Cluster.callSlgMap(kvkSlgNode) { stub ->
                stub.spawnCity(
                    SlgSpawnCityAsk.newBuilder()
                        .setMapId(kvkMapId)
                        .setPlayerId(db._id)
                        .setNickname(db.nickname)
                        .setCastleLevel(player.dbPlayer.slgData.castleLevel)
                        .setPower(player.dbPlayer.slgData.totalPower)
                        .setGuildId(db.guildId)
                        .setGuildName(db.guildName)
                        .setHomeSectorId(db.sectorId)
                        .setSpawnZoneMode(1)
                        .setShieldEndTimeMs(player.dbPlayer.slgData.shieldEndTimeMs)
                        .setWallHp(player.dbPlayer.slgData.wallHp)
                        .setMaxWallHp(maxWallHp)
                        .build(),
                )
            }
            if (spawnAns == null || spawnAns.code != ErrorCode.ErrOk || spawnAns.cityObjId <= 0L) {
                // 回滚原服虚影与传送令
                Cluster.postSlgMap(homeSlgNode) { stub ->
                    stub.toggleCrossShadow(
                        SlgToggleCrossShadowAsk.newBuilder()
                            .setMapId(db.sectorId)
                            .setPlayerId(db._id)
                            .setShadowOn(false)
                            .build(),
                    )
                }
                itemService.addItems(player, mapOf(tpItemId to 1L))
                return SlgKvkEnterResp.newBuilder()
                    .setCode(spawnAns?.code ?: ErrorCode.SlgMapNodeUnavailable)
                    .build()
            }

            player.dbPlayer = player.dbPlayer.copy(
                currentMapId = kvkMapId,
                crossCityObjId = spawnAns.cityObjId,
                slgData = player.dbPlayer.slgData.copy(cityX = spawnAns.x, cityY = spawnAns.y),
            )
            player.saveProfile { Db.dbPlayer.replace(it) }
            playerService.postToClient(
                player,
                SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(player)).build(),
            )
            logger.info { "玩家进入跨服 KvK 战场: playerId=${db._id}, homeSector=${db.sectorId}, kvkPos=(${spawnAns.x},${spawnAns.y})" }
            return SlgKvkEnterResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setKvkMapId(kvkMapId)
                .setNewX(spawnAns.x)
                .setNewY(spawnAns.y)
                .build()
        } finally {
            player.slgMigrating = false
        }
    }

    /*
     功能：主动离开跨服 KvK 战场返回本服（销毁跨服临时城，解除本服主城保护虚影）。
     */
    suspend fun handleKvkExit(player: Player): SlgKvkExitResp {
        // 1. 校验玩家当前位于跨服地图并解析跨服与本服 SLG 节点
        val db = player.dbPlayer
        if (db.effectiveMapId == db.sectorId) {
            return SlgKvkExitResp.newBuilder().setCode(ErrorCode.SlgKvkNotIn).build()
        }
        val kvkMapId = db.effectiveMapId
        val kvkSlgNode = slgMapProxyManager.resolveSlgNodeId(kvkMapId)
        val homeSlgNode = slgMapProxyManager.resolveSlgNodeId(db.sectorId)

        // 2. 销毁跨服地图临时主城并取消跨服视口订阅
        if (kvkSlgNode != null) {
            Cluster.callSlgMap(kvkSlgNode) { stub ->
                stub.removeCityForMigrate(
                    SlgRemoveCityForMigrateAsk.newBuilder()
                        .setMapId(kvkMapId)
                        .setPlayerId(db._id)
                        .setForceRemove(true)
                        .build(),
                )
            }
            slgMapProxyManager.unsubscribeViewport(player, kvkMapId)
        }

        // 3. 解除原服主城的跨服保护虚影并取回本服坐标
        var homeX = db.slgData.cityX
        var homeY = db.slgData.cityY
        if (homeSlgNode != null) {
            val shadowAns = Cluster.callSlgMap(homeSlgNode) { stub ->
                stub.toggleCrossShadow(
                    SlgToggleCrossShadowAsk.newBuilder()
                        .setMapId(db.sectorId)
                        .setPlayerId(db._id)
                        .setShadowOn(false)
                        .build(),
                )
            }
            if (shadowAns != null && shadowAns.code == ErrorCode.ErrOk) {
                homeX = shadowAns.homeX
                homeY = shadowAns.homeY
            }
        }

        // 4. 切回本服地图状态、立即落库并推送主城快照给客户端
        player.dbPlayer = player.dbPlayer.copy(
            currentMapId = db.sectorId,
            crossCityObjId = 0L,
            slgData = player.dbPlayer.slgData.copy(cityX = homeX, cityY = homeY),
        )
        player.saveProfile { Db.dbPlayer.replace(it) }
        playerService.postToClient(
            player,
            SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(player)).build(),
        )
        return SlgKvkExitResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setHomeMapId(db.sectorId)
            .setHomeX(homeX)
            .setHomeY(homeY)
            .build()
    }

    /*
     功能：受理 Center KvK 结算期强制返乡回调（在线玩家切回本服并解除虚影）。
     */
    suspend fun applyForceReturn(player: Player, ask: GameSlgKvkForceReturnAsk): GameSlgKvkForceReturnAnswer {
        if (player.dbPlayer.effectiveMapId != player.dbPlayer.sectorId) {
            handleKvkExit(player)
        }
        return GameSlgKvkForceReturnAnswer.newBuilder().setOk(true).build()
    }
}
