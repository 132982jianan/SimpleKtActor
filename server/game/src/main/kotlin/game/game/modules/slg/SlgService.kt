package game.game.modules.slg

import game.common.modules.event.EventService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.event.model.PlayerLoginEventData
import game.game.modules.event.model.PlayerMinuteHeartbeatEventData
import game.game.modules.event.model.PlayerSyncModuleDataEventData
import game.game.modules.item.ItemService
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
import game.game.modules.player.model.Player
import game.game.modules.slg.manager.SlgAttrTableManager
import game.game.modules.slg.manager.SlgCityManager
import game.game.modules.slg.manager.SlgHeroManager
import game.game.modules.slg.manager.SlgKvkProxyManager
import game.game.modules.slg.manager.SlgMapProxyManager
import game.game.modules.slg.manager.SlgMigrateManager
import game.proto.ErrorCode
import game.proto.SlgBookmarkOpReq
import game.proto.SlgBuildUpgradeReq
import game.proto.SlgCityInfoResp
import game.proto.SlgCityRelocateReq
import game.proto.SlgCityUpdatePush
import game.proto.SlgFormationSaveReq
import game.proto.SlgGuildFlagBuildReq
import game.proto.SlgGuildHelpClickReq
import game.proto.SlgGuildTechDonateReq
import game.proto.SlgHealWoundedReq
import game.proto.SlgHeroSkillUpReq
import game.proto.SlgHeroStarUpReq
import game.proto.SlgHeroUpgradeReq
import game.proto.SlgMapSearchReq
import game.proto.SlgMarchCreateReq
import game.proto.SlgMarchRecallReq
import game.proto.SlgMarchRedirectReq
import game.proto.SlgMarchSpeedupReq
import game.proto.SlgMigrateServerReq
import game.proto.SlgObjDetailReq
import game.proto.SlgPeaceShieldReq
import game.proto.SlgQueueSpeedupReq
import game.proto.SlgRallyCreateReq
import game.proto.SlgRallyJoinReq
import game.proto.SlgResourceCollectReq
import game.proto.SlgScoutReq
import game.proto.SlgTechResearchReq
import game.proto.SlgTrainTroopReq
import game.proto.SlgViewportSubscribeReq
import game.proto.SlgWonderInfoReq
import game.rpc.proto.GameAdminGrantSlgItemsAnswer
import game.rpc.proto.GameAdminGrantSlgItemsAsk
import game.rpc.proto.GameSlgBattleSettleAnswer
import game.rpc.proto.GameSlgBattleSettleAsk
import game.rpc.proto.GameSlgCityPlunderedAnswer
import game.rpc.proto.GameSlgCityPlunderedAsk
import game.rpc.proto.GameSlgGuildHelpAppliedAnswer
import game.rpc.proto.GameSlgGuildHelpAppliedAsk
import game.rpc.proto.GameSlgKvkForceReturnAnswer
import game.rpc.proto.GameSlgKvkForceReturnAsk
import game.rpc.proto.GameSlgTroopReturnAnswer
import game.rpc.proto.GameSlgTroopReturnAsk

/*
 功能：Game 侧 SLG 领域唯一对外入口，统一组织内城养成、属性聚合、大地图代理、永久迁服与跨服 KvK 玩法。
 */
object SlgService : IService {
    private val eventService: EventService
        get() = SingletonFactory.getInst(EventService::class.java)

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private val itemService: ItemService
        get() = SingletonFactory.getInst(ItemService::class.java)

    private val slgCityManager: SlgCityManager
        get() = SingletonFactory.getInst(SlgCityManager::class.java)

    private val slgHeroManager: SlgHeroManager
        get() = SingletonFactory.getInst(SlgHeroManager::class.java)

    private val slgAttrTableManager: SlgAttrTableManager
        get() = SingletonFactory.getInst(SlgAttrTableManager::class.java)

    private val slgMapProxyManager: SlgMapProxyManager
        get() = SingletonFactory.getInst(SlgMapProxyManager::class.java)

    private val slgMigrateManager: SlgMigrateManager
        get() = SingletonFactory.getInst(SlgMigrateManager::class.java)

    private val slgKvkProxyManager: SlgKvkProxyManager
        get() = SingletonFactory.getInst(SlgKvkProxyManager::class.java)

    override fun onInit() {
        eventService.register(PlayerLoginEventData::class.java, this, ::onPlayerLogin)
        eventService.register(PlayerSyncModuleDataEventData::class.java, this, ::onPlayerSyncModuleData)
        eventService.register(PlayerMinuteHeartbeatEventData::class.java, this, ::onPlayerMinuteHeartbeat)
    }

    private suspend fun onPlayerLogin(playerLoginEventData: PlayerLoginEventData) {
        slgCityManager.ensureInitialized(playerLoginEventData.player)
        slgCityManager.settleCompletedQueuesAndStamina(playerLoginEventData.player)
        slgMapProxyManager.ensureCitySpawned(playerLoginEventData.player)
        slgMapProxyManager.syncCityStateToSlg(playerLoginEventData.player)
        slgMapProxyManager.reconcilePlayerTroopsOnLogin(playerLoginEventData.player)
    }

    /*
     功能：将玩家最新主城等级、战力、护盾与联盟归属立即同步至所在 SLG 节点并广播大地图。
     */
    suspend fun syncCityStateToSlg(player: Player) {
        slgMapProxyManager.syncCityStateToSlg(player)
    }

    private fun onPlayerSyncModuleData(playerSyncModuleDataEventData: PlayerSyncModuleDataEventData) {
        if (playerSyncModuleDataEventData.login) {
            playerService.postToClient(
                playerSyncModuleDataEventData.player,
                SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(playerSyncModuleDataEventData.player)).build(),
            )
        }
    }

    private suspend fun onPlayerMinuteHeartbeat(playerMinuteHeartbeatEventData: PlayerMinuteHeartbeatEventData) {
        val finished = slgCityManager.settleCompletedQueuesAndStamina(playerMinuteHeartbeatEventData.player, pushFinish = true)
        if (finished.isNotEmpty()) {
            slgMapProxyManager.syncCityStateToSlg(playerMinuteHeartbeatEventData.player)
        }
    }

    /*
     功能：处理查询 SLG 内城全量快照请求。
     */
    suspend fun handleCityInfo(player: Player) {
        slgCityManager.settleCompletedQueuesAndStamina(player)
        slgMapProxyManager.ensureCitySpawned(player)
        val slgCityInfoResp = SlgCityInfoResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setCity(slgCityManager.buildCitySnapshot(player))
            .build()
        playerService.postToClient(player, slgCityInfoResp)
    }

    /*
     功能：处理收取内城资源田累计产出请求。
     */
    suspend fun handleResourceCollect(player: Player, slgResourceCollectReq: SlgResourceCollectReq) {
        val slgResourceCollectResp = slgCityManager.handleResourceCollect(player, slgResourceCollectReq)
        playerService.postToClient(player, slgResourceCollectResp)
    }

    /*
     功能：处理内城建筑升级请求。
     */
    suspend fun handleBuildUpgrade(player: Player, slgBuildUpgradeReq: SlgBuildUpgradeReq) {
        val slgBuildUpgradeResp = slgCityManager.handleBuildUpgrade(player, slgBuildUpgradeReq)
        playerService.postToClient(player, slgBuildUpgradeResp)
    }

    /*
     功能：处理内城队列加速请求，若完工同步主城状态至 SLG 节点。
     */
    suspend fun handleQueueSpeedup(player: Player, slgQueueSpeedupReq: SlgQueueSpeedupReq) {
        val slgQueueSpeedupResp = slgCityManager.handleQueueSpeedup(player, slgQueueSpeedupReq)
        if (slgQueueSpeedupResp.finished) {
            slgMapProxyManager.syncCityStateToSlg(player)
        }
        playerService.postToClient(player, slgQueueSpeedupResp)
    }

    /*
     功能：处理学院科技研发请求。
     */
    suspend fun handleTechResearch(player: Player, slgTechResearchReq: SlgTechResearchReq) {
        val slgTechResearchResp = slgCityManager.handleTechResearch(player, slgTechResearchReq)
        playerService.postToClient(player, slgTechResearchResp)
    }

    /*
     功能：处理兵营训练士兵请求。
     */
    suspend fun handleTrainTroop(player: Player, slgTrainTroopReq: SlgTrainTroopReq) {
        val slgTrainTroopResp = slgCityManager.handleTrainTroop(player, slgTrainTroopReq)
        playerService.postToClient(player, slgTrainTroopResp)
    }

    /*
     功能：处理医院治疗重伤兵请求。
     */
    suspend fun handleHealWounded(player: Player, slgHealWoundedReq: SlgHealWoundedReq) {
        val slgHealWoundedResp = slgCityManager.handleHealWounded(player, slgHealWoundedReq)
        playerService.postToClient(player, slgHealWoundedResp)
    }

    /*
     功能：处理英雄经验书升级请求。
     */
    suspend fun handleHeroUpgrade(player: Player, slgHeroUpgradeReq: SlgHeroUpgradeReq) {
        val slgHeroUpgradeResp = slgHeroManager.handleHeroUpgrade(player, slgHeroUpgradeReq)
        playerService.postToClient(player, slgHeroUpgradeResp)
    }

    /*
     功能：处理英雄招募或升星请求。
     */
    suspend fun handleHeroStarUp(player: Player, slgHeroStarUpReq: SlgHeroStarUpReq) {
        val slgHeroStarUpResp = slgHeroManager.handleHeroStarUp(player, slgHeroStarUpReq)
        playerService.postToClient(player, slgHeroStarUpResp)
    }

    /*
     功能：处理英雄技能升级请求。
     */
    suspend fun handleHeroSkillUp(player: Player, slgHeroSkillUpReq: SlgHeroSkillUpReq) {
        val slgHeroSkillUpResp = slgHeroManager.handleHeroSkillUp(player, slgHeroSkillUpReq)
        playerService.postToClient(player, slgHeroSkillUpResp)
    }

    /*
     功能：处理保存英雄带兵预设编队请求。
     */
    fun handleFormationSave(player: Player, slgFormationSaveReq: SlgFormationSaveReq) {
        val slgFormationSaveResp = slgHeroManager.handleFormationSave(player, slgFormationSaveReq)
        playerService.postToClient(player, slgFormationSaveResp)
    }

    /*
     功能：处理订阅大地图视口与缩放 LOD 请求。
     */
    suspend fun handleViewportSubscribe(player: Player, slgViewportSubscribeReq: SlgViewportSubscribeReq) {
        val slgViewportSubscribeResp = slgMapProxyManager.handleViewportSubscribe(player, slgViewportSubscribeReq)
        playerService.postToClient(player, slgViewportSubscribeResp)
    }

    /*
     功能：处理按需查询大地图实体详情请求。
     */
    suspend fun handleObjDetail(player: Player, slgObjDetailReq: SlgObjDetailReq) {
        val slgObjDetailResp = slgMapProxyManager.handleObjDetail(player, slgObjDetailReq)
        playerService.postToClient(player, slgObjDetailResp)
    }

    /*
     功能：处理雷达一键搜索目标请求。
     */
    suspend fun handleMapSearch(player: Player, slgMapSearchReq: SlgMapSearchReq) {
        val slgMapSearchResp = slgMapProxyManager.handleMapSearch(player, slgMapSearchReq)
        playerService.postToClient(player, slgMapSearchResp)
    }

    /*
     功能：处理英雄带兵编队出征请求。
     */
    suspend fun handleMarchCreate(player: Player, slgMarchCreateReq: SlgMarchCreateReq) {
        val slgMarchCreateResp = slgMapProxyManager.handleMarchCreate(player, slgMarchCreateReq)
        playerService.postToClient(player, slgMarchCreateResp)
    }

    /*
     功能：处理自由行军改道、拉扯走位、切目标与扎营请求。
     */
    suspend fun handleMarchRedirect(player: Player, slgMarchRedirectReq: SlgMarchRedirectReq) {
        val slgMarchRedirectResp = slgMapProxyManager.handleMarchRedirect(player, slgMarchRedirectReq)
        playerService.postToClient(player, slgMarchRedirectResp)
    }

    /*
     功能：处理行军加速请求。
     */
    suspend fun handleMarchSpeedup(player: Player, slgMarchSpeedupReq: SlgMarchSpeedupReq) {
        val slgMarchSpeedupResp = slgMapProxyManager.handleMarchSpeedup(player, slgMarchSpeedupReq)
        playerService.postToClient(player, slgMarchSpeedupResp)
    }

    /*
     功能：处理撤军或战中脱战请求。
     */
    suspend fun handleMarchRecall(player: Player, slgMarchRecallReq: SlgMarchRecallReq) {
        val slgMarchRecallResp = slgMapProxyManager.handleMarchRecall(player, slgMarchRecallReq)
        playerService.postToClient(player, slgMarchRecallResp)
    }

    /*
     功能：处理高速斥候侦查请求。
     */
    suspend fun handleScout(player: Player, slgScoutReq: SlgScoutReq) {
        val slgScoutResp = slgMapProxyManager.handleScout(player, slgScoutReq)
        playerService.postToClient(player, slgScoutResp)
    }

    /*
     功能：处理主城随机/定点/新手迁城请求。
     */
    suspend fun handleCityRelocate(player: Player, slgCityRelocateReq: SlgCityRelocateReq) {
        val slgCityRelocateResp = slgMapProxyManager.handleCityRelocate(player, slgCityRelocateReq)
        playerService.postToClient(player, slgCityRelocateResp)
    }

    /*
     功能：处理开启和平护盾请求，并同步最新护盾至 SLG 节点。
     */
    suspend fun handlePeaceShield(player: Player, slgPeaceShieldReq: SlgPeaceShieldReq) {
        val slgPeaceShieldResp = slgCityManager.handlePeaceShield(player, slgPeaceShieldReq)
        if (slgPeaceShieldResp.code == ErrorCode.ErrOk) {
            slgMapProxyManager.syncCityStateToSlg(player)
        }
        playerService.postToClient(player, slgPeaceShieldResp)
    }

    /*
     功能：处理坐标书签增删查请求。
     */
    fun handleBookmarkOp(player: Player, slgBookmarkOpReq: SlgBookmarkOpReq) {
        val slgBookmarkOpResp = slgCityManager.handleBookmarkOp(player, slgBookmarkOpReq)
        playerService.postToClient(player, slgBookmarkOpResp)
    }

    /*
     功能：处理查询联盟待帮助列表请求。
     */
    suspend fun handleGuildHelpList(player: Player) {
        val slgGuildHelpListResp = slgMapProxyManager.handleGuildHelpList(player)
        playerService.postToClient(player, slgGuildHelpListResp)
    }

    /*
     功能：处理联盟求助或一键帮助盟友请求。
     */
    suspend fun handleGuildHelpClick(player: Player, slgGuildHelpClickReq: SlgGuildHelpClickReq) {
        val slgGuildHelpClickResp = slgMapProxyManager.handleGuildHelpClick(player, slgGuildHelpClickReq)
        playerService.postToClient(player, slgGuildHelpClickResp)
    }

    /*
     功能：处理联盟科技捐献请求。
     */
    suspend fun handleGuildTechDonate(player: Player, slgGuildTechDonateReq: SlgGuildTechDonateReq) {
        val slgGuildTechDonateResp = slgMapProxyManager.handleGuildTechDonate(player, slgGuildTechDonateReq)
        playerService.postToClient(player, slgGuildTechDonateResp)
    }

    /*
     功能：处理放置联盟领地旗帜或要塞请求。
     */
    suspend fun handleGuildFlagBuild(player: Player, slgGuildFlagBuildReq: SlgGuildFlagBuildReq) {
        val slgGuildFlagBuildResp = slgMapProxyManager.handleGuildFlagBuild(player, slgGuildFlagBuildReq)
        playerService.postToClient(player, slgGuildFlagBuildResp)
    }

    /*
     功能：处理查询本联盟活跃集结列表请求。
     */
    suspend fun handleRallyList(player: Player) {
        val slgRallyListResp = slgMapProxyManager.handleRallyList(player)
        playerService.postToClient(player, slgRallyListResp)
    }

    /*
     功能：处理发起联盟集结请求。
     */
    suspend fun handleRallyCreate(player: Player, slgRallyCreateReq: SlgRallyCreateReq) {
        val slgRallyCreateResp = slgMapProxyManager.handleRallyCreate(player, slgRallyCreateReq)
        playerService.postToClient(player, slgRallyCreateResp)
    }

    /*
     功能：处理派兵加入联盟集结请求。
     */
    suspend fun handleRallyJoin(player: Player, slgRallyJoinReq: SlgRallyJoinReq) {
        val slgRallyJoinResp = slgMapProxyManager.handleRallyJoin(player, slgRallyJoinReq)
        playerService.postToClient(player, slgRallyJoinResp)
    }

    /*
     功能：处理查询王座奇观与关隘归属请求。
     */
    suspend fun handleWonderInfo(player: Player, slgWonderInfoReq: SlgWonderInfoReq) {
        val slgWonderInfoResp = slgMapProxyManager.handleWonderInfo(player, slgWonderInfoReq)
        playerService.postToClient(player, slgWonderInfoResp)
    }

    /*
     功能：处理永久迁服前置条件预检请求。
     */
    suspend fun handleMigratePreview(player: Player) {
        val slgMigratePreviewResp = slgMigrateManager.handleMigratePreview(player)
        playerService.postToClient(player, slgMigratePreviewResp)
    }

    /*
     功能：处理永久迁服执行请求（1服/2服/3服无断线热切）。
     */
    suspend fun handleMigrateServer(player: Player, slgMigrateServerReq: SlgMigrateServerReq) {
        val slgMigrateServerResp = slgMigrateManager.handleMigrateServer(player, slgMigrateServerReq)
        playerService.postToClient(player, slgMigrateServerResp)
    }

    /*
     功能：处理查询跨服 KvK 赛程与阵营积分请求。
     */
    suspend fun handleKvkInfo(player: Player) {
        val slgKvkInfoResp = slgKvkProxyManager.handleKvkInfo(player)
        playerService.postToClient(player, slgKvkInfoResp)
    }

    /*
     功能：处理传送进入跨服 KvK 战场请求。
     */
    suspend fun handleKvkEnter(player: Player) {
        val slgKvkEnterResp = slgKvkProxyManager.handleKvkEnter(player)
        playerService.postToClient(player, slgKvkEnterResp)
    }

    /*
     功能：处理主动离开跨服 KvK 战场返回本服请求。
     */
    suspend fun handleKvkExit(player: Player) {
        val slgKvkExitResp = slgKvkProxyManager.handleKvkExit(player)
        playerService.postToClient(player, slgKvkExitResp)
    }

    /*
     功能：背包使用 SLG 体力药水时的跨领域回调。
     */
    fun useStaminaPotion(player: Player, staminaGain: Int) {
        slgCityManager.addStamina(player, staminaGain)
        playerService.postToClient(
            player,
            SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(player)).build(),
        )
    }

    /*
     功能：背包直接使用 SLG 和平护盾（8h/24h）时的跨领域回调，延长护盾并同步大地图保护罩。
     */
    suspend fun usePeaceShieldItem(player: Player, durationSeconds: Long, syncRemote: Boolean = true) {
        slgCityManager.extendPeaceShield(player, durationSeconds)
        if (syncRemote) {
            slgMapProxyManager.syncCityStateToSlg(player)
            playerService.postToClient(
                player,
                SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(player)).build(),
            )
        }
    }

    /*
     功能：玩家下线时注销大地图视口订阅。
     */
    suspend fun onPlayerLogout(player: Player) {
        slgMapProxyManager.unsubscribeViewport(player)
    }

    /*
     功能：在 PlayerActor 邮箱内处理 SLG 部队归城回写。
     */
    suspend fun applyOnlineTroopReturn(
        playerActor: PlayerActor,
        gameSlgTroopReturnAsk: GameSlgTroopReturnAsk,
    ): GameSlgTroopReturnAnswer {
        if (!playerActor.hasState()) {
            return GameSlgTroopReturnAnswer.newBuilder().setOk(false).build()
        }
        return slgMapProxyManager.applyOnlineTroopReturn(playerActor.state.player, gameSlgTroopReturnAsk)
    }

    /*
     功能：离线兜底处理 SLG 部队归城回写。
     */
    suspend fun applyOfflineTroopReturn(gameSlgTroopReturnAsk: GameSlgTroopReturnAsk): GameSlgTroopReturnAnswer {
        return slgMapProxyManager.applyOfflineTroopReturn(gameSlgTroopReturnAsk)
    }

    /*
     功能：在 PlayerActor 邮箱内处理 SLG 实时战斗结算。
     */
    suspend fun applyOnlineBattleSettle(
        playerActor: PlayerActor,
        gameSlgBattleSettleAsk: GameSlgBattleSettleAsk,
    ): GameSlgBattleSettleAnswer {
        if (!playerActor.hasState()) {
            return GameSlgBattleSettleAnswer.newBuilder().setOk(false).build()
        }
        return slgMapProxyManager.applyOnlineBattleSettle(playerActor.state.player, gameSlgBattleSettleAsk)
    }

    /*
     功能：离线兜底处理 SLG 实时战斗结算。
     */
    suspend fun applyOfflineBattleSettle(gameSlgBattleSettleAsk: GameSlgBattleSettleAsk): GameSlgBattleSettleAnswer {
        return slgMapProxyManager.applyOfflineBattleSettle(gameSlgBattleSettleAsk)
    }

    /*
     功能：在 PlayerActor 邮箱内处理主城被掠夺与城墙燃烧同步。
     */
    fun applyCityPlundered(
        playerActor: PlayerActor,
        gameSlgCityPlunderedAsk: GameSlgCityPlunderedAsk,
    ): GameSlgCityPlunderedAnswer {
        if (!playerActor.hasState()) {
            return GameSlgCityPlunderedAnswer.newBuilder().setOk(false).build()
        }
        return slgMapProxyManager.applyCityPlundered(playerActor.state.player, gameSlgCityPlunderedAsk)
    }

    /*
     功能：离线兜底处理 SLG 主城被掠夺、城墙燃烧与城破随机飞城。
     */
    suspend fun applyOfflineCityPlundered(gameSlgCityPlunderedAsk: GameSlgCityPlunderedAsk): GameSlgCityPlunderedAnswer {
        return slgMapProxyManager.applyOfflineCityPlundered(gameSlgCityPlunderedAsk)
    }

    /*
     功能：在 PlayerActor 邮箱内应用盟友帮助队列减时。
     */
    fun applyGuildHelp(
        playerActor: PlayerActor,
        gameSlgGuildHelpAppliedAsk: GameSlgGuildHelpAppliedAsk,
    ): GameSlgGuildHelpAppliedAnswer {
        if (!playerActor.hasState()) {
            return GameSlgGuildHelpAppliedAnswer.newBuilder().setOk(false).build()
        }
        val ok = slgCityManager.applyGuildHelpReduction(
            playerActor.state.player,
            gameSlgGuildHelpAppliedAsk.queueId,
            gameSlgGuildHelpAppliedAsk.helpCount,
        )
        return GameSlgGuildHelpAppliedAnswer.newBuilder().setOk(ok).build()
    }

    /*
     功能：在 PlayerActor 邮箱内执行跨服 KvK 结算强制返乡。
     */
    suspend fun applyKvkForceReturn(
        playerActor: PlayerActor,
        gameSlgKvkForceReturnAsk: GameSlgKvkForceReturnAsk,
    ): GameSlgKvkForceReturnAnswer {
        if (!playerActor.hasState()) {
            return GameSlgKvkForceReturnAnswer.newBuilder().setOk(false).build()
        }
        return slgKvkProxyManager.applyForceReturn(playerActor.state.player, gameSlgKvkForceReturnAsk)
    }

    /*
     功能：在 PlayerActor 邮箱内受理运维发放 SLG 资源/道具请求。
     */
    fun applyAdminGrantItems(
        playerActor: PlayerActor,
        gameAdminGrantSlgItemsAsk: GameAdminGrantSlgItemsAsk,
    ): GameAdminGrantSlgItemsAnswer {
        if (!playerActor.hasState()) {
            return GameAdminGrantSlgItemsAnswer.newBuilder().setOk(false).setMessage("玩家不在线").build()
        }
        itemService.addItems(playerActor.state.player, gameAdminGrantSlgItemsAsk.itemsMap)
        playerService.postToClient(
            playerActor.state.player,
            SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(playerActor.state.player)).build(),
        )
        return GameAdminGrantSlgItemsAnswer.newBuilder().setOk(true).setMessage("发放成功").build()
    }
}
