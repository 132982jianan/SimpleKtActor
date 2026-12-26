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
import game.game.modules.player.actor.PlayerActorState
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
        val playerActorState = playerLoginEventData.playerActorState
        slgCityManager.ensureInitialized(playerActorState)
        slgCityManager.settleCompletedQueuesAndStamina(playerActorState)
        slgMapProxyManager.ensureCitySpawned(playerActorState)
        slgMapProxyManager.syncCityStateToSlg(playerActorState)
        slgMapProxyManager.reconcilePlayerTroopsOnLogin(playerActorState)
    }

    /*
     功能：将玩家最新主城等级、战力、护盾与联盟归属立即同步至所在 SLG 节点并广播大地图。
     */
    suspend fun syncCityStateToSlg(playerActorState: PlayerActorState) {
        slgMapProxyManager.syncCityStateToSlg(playerActorState)
    }

    private fun onPlayerSyncModuleData(playerSyncModuleDataEventData: PlayerSyncModuleDataEventData) {
        if (playerSyncModuleDataEventData.login) {
            val playerActorState = playerSyncModuleDataEventData.playerActorState
            playerService.postToClient(
                playerActorState,
                SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(playerActorState)).build(),
            )
        }
    }

    private suspend fun onPlayerMinuteHeartbeat(playerMinuteHeartbeatEventData: PlayerMinuteHeartbeatEventData) {
        val playerActorState = playerMinuteHeartbeatEventData.playerActorState
        val finished = slgCityManager.settleCompletedQueuesAndStamina(playerActorState, pushFinish = true)
        if (finished.isNotEmpty()) {
            slgMapProxyManager.syncCityStateToSlg(playerActorState)
        }
    }

    /*
     功能：处理查询 SLG 内城全量快照请求。
     */
    suspend fun handleCityInfo(playerActor: PlayerActor) {
        val playerActorState = playerActor.state
        slgCityManager.settleCompletedQueuesAndStamina(playerActorState)
        slgMapProxyManager.ensureCitySpawned(playerActorState)
        val slgCityInfoResp = SlgCityInfoResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setCity(slgCityManager.buildCitySnapshot(playerActorState))
            .build()
        playerService.postToClient(playerActorState, slgCityInfoResp)
    }

    /*
     功能：处理收取内城资源田累计产出请求。
     */
    suspend fun handleResourceCollect(playerActor: PlayerActor, slgResourceCollectReq: SlgResourceCollectReq) {
        val slgResourceCollectResp = slgCityManager.handleResourceCollect(playerActor, slgResourceCollectReq)
        playerService.postToClient(playerActor.state, slgResourceCollectResp)
    }

    /*
     功能：处理内城建筑升级请求。
     */
    suspend fun handleBuildUpgrade(playerActor: PlayerActor, slgBuildUpgradeReq: SlgBuildUpgradeReq) {
        val slgBuildUpgradeResp = slgCityManager.handleBuildUpgrade(playerActor, slgBuildUpgradeReq)
        playerService.postToClient(playerActor.state, slgBuildUpgradeResp)
    }

    /*
     功能：处理内城队列加速请求，若完工同步主城状态至 SLG 节点。
     */
    suspend fun handleQueueSpeedup(playerActor: PlayerActor, slgQueueSpeedupReq: SlgQueueSpeedupReq) {
        val slgQueueSpeedupResp = slgCityManager.handleQueueSpeedup(playerActor, slgQueueSpeedupReq)
        if (slgQueueSpeedupResp.finished) {
            slgMapProxyManager.syncCityStateToSlg(playerActor.state)
        }
        playerService.postToClient(playerActor.state, slgQueueSpeedupResp)
    }

    /*
     功能：处理学院科技研发请求。
     */
    suspend fun handleTechResearch(playerActor: PlayerActor, slgTechResearchReq: SlgTechResearchReq) {
        val slgTechResearchResp = slgCityManager.handleTechResearch(playerActor, slgTechResearchReq)
        playerService.postToClient(playerActor.state, slgTechResearchResp)
    }

    /*
     功能：处理兵营训练士兵请求。
     */
    suspend fun handleTrainTroop(playerActor: PlayerActor, slgTrainTroopReq: SlgTrainTroopReq) {
        val slgTrainTroopResp = slgCityManager.handleTrainTroop(playerActor, slgTrainTroopReq)
        playerService.postToClient(playerActor.state, slgTrainTroopResp)
    }

    /*
     功能：处理医院治疗重伤兵请求。
     */
    suspend fun handleHealWounded(playerActor: PlayerActor, slgHealWoundedReq: SlgHealWoundedReq) {
        val slgHealWoundedResp = slgCityManager.handleHealWounded(playerActor, slgHealWoundedReq)
        playerService.postToClient(playerActor.state, slgHealWoundedResp)
    }

    /*
     功能：处理英雄经验书升级请求。
     */
    suspend fun handleHeroUpgrade(playerActor: PlayerActor, slgHeroUpgradeReq: SlgHeroUpgradeReq) {
        val slgHeroUpgradeResp = slgHeroManager.handleHeroUpgrade(playerActor, slgHeroUpgradeReq)
        playerService.postToClient(playerActor.state, slgHeroUpgradeResp)
    }

    /*
     功能：处理英雄招募或升星请求。
     */
    suspend fun handleHeroStarUp(playerActor: PlayerActor, slgHeroStarUpReq: SlgHeroStarUpReq) {
        val slgHeroStarUpResp = slgHeroManager.handleHeroStarUp(playerActor, slgHeroStarUpReq)
        playerService.postToClient(playerActor.state, slgHeroStarUpResp)
    }

    /*
     功能：处理英雄技能升级请求。
     */
    suspend fun handleHeroSkillUp(playerActor: PlayerActor, slgHeroSkillUpReq: SlgHeroSkillUpReq) {
        val slgHeroSkillUpResp = slgHeroManager.handleHeroSkillUp(playerActor, slgHeroSkillUpReq)
        playerService.postToClient(playerActor.state, slgHeroSkillUpResp)
    }

    /*
     功能：处理保存英雄带兵预设编队请求。
     */
    fun handleFormationSave(playerActor: PlayerActor, slgFormationSaveReq: SlgFormationSaveReq) {
        val slgFormationSaveResp = slgHeroManager.handleFormationSave(playerActor, slgFormationSaveReq)
        playerService.postToClient(playerActor.state, slgFormationSaveResp)
    }

    /*
     功能：处理订阅大地图视口与缩放 LOD 请求。
     */
    suspend fun handleViewportSubscribe(playerActor: PlayerActor, slgViewportSubscribeReq: SlgViewportSubscribeReq) {
        val slgViewportSubscribeResp = slgMapProxyManager.handleViewportSubscribe(playerActor, slgViewportSubscribeReq)
        playerService.postToClient(playerActor.state, slgViewportSubscribeResp)
    }

    /*
     功能：处理按需查询大地图实体详情请求。
     */
    suspend fun handleObjDetail(playerActor: PlayerActor, slgObjDetailReq: SlgObjDetailReq) {
        val slgObjDetailResp = slgMapProxyManager.handleObjDetail(playerActor, slgObjDetailReq)
        playerService.postToClient(playerActor.state, slgObjDetailResp)
    }

    /*
     功能：处理雷达一键搜索目标请求。
     */
    suspend fun handleMapSearch(playerActor: PlayerActor, slgMapSearchReq: SlgMapSearchReq) {
        val slgMapSearchResp = slgMapProxyManager.handleMapSearch(playerActor, slgMapSearchReq)
        playerService.postToClient(playerActor.state, slgMapSearchResp)
    }

    /*
     功能：处理英雄带兵编队出征请求。
     */
    suspend fun handleMarchCreate(playerActor: PlayerActor, slgMarchCreateReq: SlgMarchCreateReq) {
        val slgMarchCreateResp = slgMapProxyManager.handleMarchCreate(playerActor, slgMarchCreateReq)
        playerService.postToClient(playerActor.state, slgMarchCreateResp)
    }

    /*
     功能：处理自由行军改道、拉扯走位、切目标与扎营请求。
     */
    suspend fun handleMarchRedirect(playerActor: PlayerActor, slgMarchRedirectReq: SlgMarchRedirectReq) {
        val slgMarchRedirectResp = slgMapProxyManager.handleMarchRedirect(playerActor, slgMarchRedirectReq)
        playerService.postToClient(playerActor.state, slgMarchRedirectResp)
    }

    /*
     功能：处理行军加速请求。
     */
    suspend fun handleMarchSpeedup(playerActor: PlayerActor, slgMarchSpeedupReq: SlgMarchSpeedupReq) {
        val slgMarchSpeedupResp = slgMapProxyManager.handleMarchSpeedup(playerActor, slgMarchSpeedupReq)
        playerService.postToClient(playerActor.state, slgMarchSpeedupResp)
    }

    /*
     功能：处理撤军或战中脱战请求。
     */
    suspend fun handleMarchRecall(playerActor: PlayerActor, slgMarchRecallReq: SlgMarchRecallReq) {
        val slgMarchRecallResp = slgMapProxyManager.handleMarchRecall(playerActor, slgMarchRecallReq)
        playerService.postToClient(playerActor.state, slgMarchRecallResp)
    }

    /*
     功能：处理高速斥候侦查请求。
     */
    suspend fun handleScout(playerActor: PlayerActor, slgScoutReq: SlgScoutReq) {
        val slgScoutResp = slgMapProxyManager.handleScout(playerActor, slgScoutReq)
        playerService.postToClient(playerActor.state, slgScoutResp)
    }

    /*
     功能：处理主城随机/定点/新手迁城请求。
     */
    suspend fun handleCityRelocate(playerActor: PlayerActor, slgCityRelocateReq: SlgCityRelocateReq) {
        val slgCityRelocateResp = slgMapProxyManager.handleCityRelocate(playerActor, slgCityRelocateReq)
        playerService.postToClient(playerActor.state, slgCityRelocateResp)
    }

    /*
     功能：处理开启和平护盾请求，并同步最新护盾至 SLG 节点。
     */
    suspend fun handlePeaceShield(playerActor: PlayerActor, slgPeaceShieldReq: SlgPeaceShieldReq) {
        val slgPeaceShieldResp = slgCityManager.handlePeaceShield(playerActor, slgPeaceShieldReq)
        if (slgPeaceShieldResp.code == ErrorCode.ErrOk) {
            slgMapProxyManager.syncCityStateToSlg(playerActor.state)
        }
        playerService.postToClient(playerActor.state, slgPeaceShieldResp)
    }

    /*
     功能：处理坐标书签增删查请求。
     */
    fun handleBookmarkOp(playerActor: PlayerActor, slgBookmarkOpReq: SlgBookmarkOpReq) {
        val slgBookmarkOpResp = slgCityManager.handleBookmarkOp(playerActor, slgBookmarkOpReq)
        playerService.postToClient(playerActor.state, slgBookmarkOpResp)
    }

    /*
     功能：处理查询联盟待帮助列表请求。
     */
    suspend fun handleGuildHelpList(playerActor: PlayerActor) {
        val slgGuildHelpListResp = slgMapProxyManager.handleGuildHelpList(playerActor)
        playerService.postToClient(playerActor.state, slgGuildHelpListResp)
    }

    /*
     功能：处理联盟求助或一键帮助盟友请求。
     */
    suspend fun handleGuildHelpClick(playerActor: PlayerActor, slgGuildHelpClickReq: SlgGuildHelpClickReq) {
        val slgGuildHelpClickResp = slgMapProxyManager.handleGuildHelpClick(playerActor, slgGuildHelpClickReq)
        playerService.postToClient(playerActor.state, slgGuildHelpClickResp)
    }

    /*
     功能：处理联盟科技捐献请求。
     */
    suspend fun handleGuildTechDonate(playerActor: PlayerActor, slgGuildTechDonateReq: SlgGuildTechDonateReq) {
        val slgGuildTechDonateResp = slgMapProxyManager.handleGuildTechDonate(playerActor, slgGuildTechDonateReq)
        playerService.postToClient(playerActor.state, slgGuildTechDonateResp)
    }

    /*
     功能：处理放置联盟领地旗帜或要塞请求。
     */
    suspend fun handleGuildFlagBuild(playerActor: PlayerActor, slgGuildFlagBuildReq: SlgGuildFlagBuildReq) {
        val slgGuildFlagBuildResp = slgMapProxyManager.handleGuildFlagBuild(playerActor, slgGuildFlagBuildReq)
        playerService.postToClient(playerActor.state, slgGuildFlagBuildResp)
    }

    /*
     功能：处理查询本联盟活跃集结列表请求。
     */
    suspend fun handleRallyList(playerActor: PlayerActor) {
        val slgRallyListResp = slgMapProxyManager.handleRallyList(playerActor)
        playerService.postToClient(playerActor.state, slgRallyListResp)
    }

    /*
     功能：处理发起联盟集结请求。
     */
    suspend fun handleRallyCreate(playerActor: PlayerActor, slgRallyCreateReq: SlgRallyCreateReq) {
        val slgRallyCreateResp = slgMapProxyManager.handleRallyCreate(playerActor, slgRallyCreateReq)
        playerService.postToClient(playerActor.state, slgRallyCreateResp)
    }

    /*
     功能：处理派兵加入联盟集结请求。
     */
    suspend fun handleRallyJoin(playerActor: PlayerActor, slgRallyJoinReq: SlgRallyJoinReq) {
        val slgRallyJoinResp = slgMapProxyManager.handleRallyJoin(playerActor, slgRallyJoinReq)
        playerService.postToClient(playerActor.state, slgRallyJoinResp)
    }

    /*
     功能：处理查询王座奇观与关隘归属请求。
     */
    suspend fun handleWonderInfo(playerActor: PlayerActor, slgWonderInfoReq: SlgWonderInfoReq) {
        val slgWonderInfoResp = slgMapProxyManager.handleWonderInfo(playerActor, slgWonderInfoReq)
        playerService.postToClient(playerActor.state, slgWonderInfoResp)
    }

    /*
     功能：处理永久迁服前置条件预检请求。
     */
    suspend fun handleMigratePreview(playerActor: PlayerActor) {
        val slgMigratePreviewResp = slgMigrateManager.handleMigratePreview(playerActor)
        playerService.postToClient(playerActor.state, slgMigratePreviewResp)
    }

    /*
     功能：处理永久迁服执行请求（1服/2服/3服无断线热切）。
     */
    suspend fun handleMigrateServer(playerActor: PlayerActor, slgMigrateServerReq: SlgMigrateServerReq) {
        val slgMigrateServerResp = slgMigrateManager.handleMigrateServer(playerActor, slgMigrateServerReq)
        playerService.postToClient(playerActor.state, slgMigrateServerResp)
    }

    /*
     功能：处理查询跨服 KvK 赛程与阵营积分请求。
     */
    suspend fun handleKvkInfo(playerActor: PlayerActor) {
        val slgKvkInfoResp = slgKvkProxyManager.handleKvkInfo(playerActor)
        playerService.postToClient(playerActor.state, slgKvkInfoResp)
    }

    /*
     功能：处理传送进入跨服 KvK 战场请求。
     */
    suspend fun handleKvkEnter(playerActor: PlayerActor) {
        val slgKvkEnterResp = slgKvkProxyManager.handleKvkEnter(playerActor)
        playerService.postToClient(playerActor.state, slgKvkEnterResp)
    }

    /*
     功能：处理主动离开跨服 KvK 战场返回本服请求。
     */
    suspend fun handleKvkExit(playerActor: PlayerActor) {
        val slgKvkExitResp = slgKvkProxyManager.handleKvkExit(playerActor)
        playerService.postToClient(playerActor.state, slgKvkExitResp)
    }

    /*
     功能：背包使用 SLG 体力药水时的跨领域回调。
     */
    fun useStaminaPotion(playerActorState: PlayerActorState, staminaGain: Int) {
        slgCityManager.addStamina(playerActorState, staminaGain)
        playerService.postToClient(
            playerActorState,
            SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(playerActorState)).build(),
        )
    }

    /*
     功能：背包直接使用 SLG 和平护盾（8h/24h）时的跨领域回调，延长护盾并同步大地图保护罩。
     */
    suspend fun usePeaceShieldItem(playerActorState: PlayerActorState, durationSeconds: Long, syncRemote: Boolean = true) {
        slgCityManager.extendPeaceShield(playerActorState, durationSeconds)
        if (syncRemote) {
            slgMapProxyManager.syncCityStateToSlg(playerActorState)
            playerService.postToClient(
                playerActorState,
                SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(playerActorState)).build(),
            )
        }
    }

    /*
     功能：玩家下线时注销大地图视口订阅。
     */
    suspend fun onPlayerLogout(playerActorState: PlayerActorState) {
        slgMapProxyManager.unsubscribeViewport(playerActorState)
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
        return slgMapProxyManager.applyOnlineTroopReturn(playerActor.state, gameSlgTroopReturnAsk)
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
        return slgMapProxyManager.applyOnlineBattleSettle(playerActor.state, gameSlgBattleSettleAsk)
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
        return slgMapProxyManager.applyCityPlundered(playerActor.state, gameSlgCityPlunderedAsk)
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
            playerActor.state,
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
        return slgKvkProxyManager.applyForceReturn(playerActor, gameSlgKvkForceReturnAsk)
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
        val playerActorState = playerActor.state
        itemService.addItems(playerActorState, gameAdminGrantSlgItemsAsk.itemsMap)
        playerService.postToClient(
            playerActorState,
            SlgCityUpdatePush.newBuilder().setCity(slgCityManager.buildCitySnapshot(playerActorState)).build(),
        )
        return GameAdminGrantSlgItemsAnswer.newBuilder().setOk(true).setMessage("发放成功").build()
    }
}
