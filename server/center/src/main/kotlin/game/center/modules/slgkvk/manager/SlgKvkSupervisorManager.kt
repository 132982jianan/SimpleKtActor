package game.center.modules.slgkvk.manager

import game.center.modules.mail.MailService
import game.center.modules.player.CenterPlayerService
import game.center.modules.slgkvk.actor.SlgKvkSupervisorActor
import game.center.modules.slgkvk.actor.SlgKvkSupervisorActorId
import game.center.modules.slgkvk.actor.SlgKvkSupervisorActorState
import game.center.modules.slgroute.SlgMapRouteService
import game.common.actor.ActorManagerService
import game.common.coroutine.Dispatcher
import game.common.db.DbSlgKvkState
import game.common.db.model.slg.SlgKvkSectorRecord
import game.common.log.CallOrigin
import game.common.log.CallOriginContext
import game.common.modules.rank.RankRedisService
import game.common.modules.sector.SectorService
import game.common.modules.slg.config.SlgKvkConfigModule
import game.common.mongo.Db
import game.common.nacos.NodeId
import game.common.redis.RedisKeyEnum
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.proto.MailRewardItem
import game.proto.SlgKvkSectorScore
import game.proto.SlgKvkStatePush
import game.rpc.proto.CenterMailSendPlayerAsk
import game.rpc.proto.CenterSlgKvkAdminAdvanceAnswer
import game.rpc.proto.CenterSlgKvkAdminAdvanceAsk
import game.rpc.proto.CenterSlgKvkGetInfoAnswer
import game.rpc.proto.CenterSlgKvkGetInfoAsk
import game.rpc.proto.CenterSlgKvkReportScoreAnswer
import game.rpc.proto.CenterSlgKvkReportScoreAsk
import game.rpc.proto.CenterSlgResolveMapNodeAsk
import game.rpc.proto.GameSlgKvkForceReturnAsk
import game.rpc.proto.SlgAdminMapControlAsk
import game.rpc.proto.SlgKvkSupervisorTickAsk
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/*
 功能：跨服 KvK 赛程编排器（参考 LF Supervisor），驱动 Idle -> Preview -> Preparing -> Fighting -> Settling 五阶段状态机，
 负责三域积分统计、赛终分批节流返乡（每 100ms 批量 50 人防雪崩）与全战区奖励邮件发放。
 */
object SlgKvkSupervisorManager : IService {
    const val PHASE_IDLE = 0
    const val PHASE_PREVIEW = 1
    const val PHASE_PREPARING = 2
    const val PHASE_FIGHTING = 3
    const val PHASE_SETTLING = 4

    private const val EVACUATE_BATCH_SIZE = 50
    private const val EVACUATE_BATCH_DELAY_MS = 100L

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val centerPlayerService: CenterPlayerService
        get() = SingletonFactory.getInst(CenterPlayerService::class.java)

    private val slgMapRouteService: SlgMapRouteService
        get() = SingletonFactory.getInst(SlgMapRouteService::class.java)

    private val mailService: MailService
        get() = SingletonFactory.getInst(MailService::class.java)

    private val sectorService: SectorService
        get() = SingletonFactory.getInst(SectorService::class.java)

    private val rankRedisService: RankRedisService
        get() = SingletonFactory.getInst(RankRedisService::class.java)

    private val logger = KotlinLogging.logger {}

    /*
     功能：启动时从 MongoDB 加载或初始化 KvK 赛季状态（默认直接进入 Fighting 阶段便于全功能开放体验），并启动周期巡检。
     */
    suspend fun handleInit(actor: SlgKvkSupervisorActor, spawning: Boolean) {
        if (spawning || !actor.hasState()) {
            actor.state = SlgKvkSupervisorActorState()
        }
        val state = actor.state
        if (state.initialized) {
            return
        }
        val cfg = SlgKvkConfigModule.defaultSeasonConfig
        val stored = Db.dbSlgKvkState.findOne(1)
        val nowMs = GameClock.nowMillis()
        val initDoc = stored ?: DbSlgKvkState(
            _id = 1,
            seasonId = cfg.seasonId,
            phase = PHASE_FIGHTING,
            phaseStartTimeMs = nowMs,
            phaseEndTimeMs = nowMs + cfg.fightingSec * 1000L,
            sectorScores = mapOf(
                1 to SlgKvkSectorRecord(1),
                2 to SlgKvkSectorRecord(2),
                3 to SlgKvkSectorRecord(3),
            ),
        )
        if (stored == null) {
            Db.dbSlgKvkState.replace(initDoc)
        }
        state.dbState = initDoc
        state.initialized = true

        state.tickJob?.cancel()
        state.tickJob = CoroutineScope(Dispatcher.Scheduler).launch(
            CallOriginContext(CallOrigin.formatComponent("SlgKvkSupervisor.tick")),
        ) {
            while (isActive) {
                delay(15_000L)
                val nextSeq = ++state.tickSeq
                actorManagerService.postProto(
                    SlgKvkSupervisorActorId,
                    SlgKvkSupervisorTickAsk.newBuilder().setTickSeq(nextSeq).build(),
                )
            }
        }
        actor.onClose {
            state.tickJob?.cancel()
            state.tickJob = null
        }
        logger.info { "SlgKvkSupervisorActor 初始化完成: seasonId=${initDoc.seasonId}, phase=${initDoc.phase}" }
    }

    /*
     功能：周期巡检分布式逻辑时钟，到期自动推进至下一阶段。
     */
    suspend fun handleTick(actor: SlgKvkSupervisorActor) {
        if (!actor.hasState()) {
            return
        }
        val db = actor.state.dbState
        val nowMs = GameClock.nowMillis()
        if (db.phase != PHASE_IDLE && db.phaseEndTimeMs > 0L && nowMs >= db.phaseEndTimeMs) {
            val nextPhase = (db.phase + 1) % 5
            transitionPhase(actor.state, nextPhase, operator = "auto_clock")
        }
    }

    /*
     功能：查询当前跨服 KvK 赛程阶段与三域阵营积分。
     */
    suspend fun handleGetInfo(
        actor: SlgKvkSupervisorActor,
        ask: CenterSlgKvkGetInfoAsk,
        spawning: Boolean,
    ): CenterSlgKvkGetInfoAnswer {
        if (spawning || !actor.hasState() || !actor.state.initialized) {
            handleInit(actor, spawning)
        }
        val db = actor.state.dbState
        val cfg = SlgKvkConfigModule.getSeason(db.seasonId) ?: SlgKvkConfigModule.defaultSeasonConfig
        val sectors = sectorService.listAllSectors().associateBy { it._id }
        val builder = CenterSlgKvkGetInfoAnswer.newBuilder()
            .setSeasonId(db.seasonId)
            .setSeasonName(cfg.name)
            .setPhase(db.phase)
            .setPhaseEndTimeMs(db.phaseEndTimeMs)
            .setKvkMapId(cfg.kvkMapId)
            .setMyKvkScore(db.playerScores[ask.playerId] ?: 0L)

        val sectorIds = (sectors.keys + db.sectorScores.keys).sorted()
        for (sid in sectorIds) {
            val rec = db.sectorScores[sid] ?: SlgKvkSectorRecord(sid)
            builder.addSectorScores(
                SlgKvkSectorScore.newBuilder()
                    .setSectorId(sid)
                    .setSectorName(sectors[sid]?.sectorName ?: "${sid}服")
                    .setScore(rec.score)
                    .setTotalKills(rec.totalKills)
                    .build(),
            )
        }
        return builder.build()
    }

    /*
     功能：累计跨服战场击杀与王座占领积分，并实时刷新跨服 KvK 个人积分榜。
     */
    suspend fun handleReportScore(
        actor: SlgKvkSupervisorActor,
        ask: CenterSlgKvkReportScoreAsk,
        spawning: Boolean,
    ): CenterSlgKvkReportScoreAnswer {
        if (spawning || !actor.hasState() || !actor.state.initialized) {
            handleInit(actor, spawning)
        }
        val db = actor.state.dbState
        val nextSectorMap = db.sectorScores.toMutableMap()
        val prevSector = nextSectorMap[ask.sectorId] ?: SlgKvkSectorRecord(ask.sectorId)
        nextSectorMap[ask.sectorId] = prevSector.copy(
            score = prevSector.score + ask.scoreDelta.coerceAtLeast(0L),
            totalKills = prevSector.totalKills + ask.killDelta.coerceAtLeast(0L),
        )
        val nextPlayerMap = db.playerScores.toMutableMap()
        val newPlayerScore = (nextPlayerMap[ask.playerId] ?: 0L) + ask.scoreDelta.coerceAtLeast(0L)
        if (ask.playerId > 0L) {
            nextPlayerMap[ask.playerId] = newPlayerScore
            rankRedisService.updateRankScore(RedisKeyEnum.SLG_KVK_SCORE_RANK.key, ask.playerId, newPlayerScore)
        }
        val updated = db.copy(sectorScores = nextSectorMap, playerScores = nextPlayerMap)
        actor.state.dbState = updated
        Db.dbSlgKvkState.replace(updated)
        return CenterSlgKvkReportScoreAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：受理 Insight 运维后台手动切换或推进 KvK 阶段（方便随时体验激战与赛终结算）。
     */
    suspend fun handleAdminAdvancePhase(
        actor: SlgKvkSupervisorActor,
        ask: CenterSlgKvkAdminAdvanceAsk,
        spawning: Boolean,
    ): CenterSlgKvkAdminAdvanceAnswer {
        if (spawning || !actor.hasState() || !actor.state.initialized) {
            handleInit(actor, spawning)
        }
        val currentPhase = actor.state.dbState.phase
        val targetPhase = if (ask.targetPhase in 0..4) {
            ask.targetPhase
        } else {
            (currentPhase + 1) % 5
        }
        val notice = transitionPhase(actor.state, targetPhase, operator = ask.operator.ifBlank { "gm" })
        return CenterSlgKvkAdminAdvanceAnswer.newBuilder()
            .setOk(true)
            .setNewPhase(targetPhase)
            .setMessage(notice)
            .build()
    }

    private suspend fun transitionPhase(
        state: SlgKvkSupervisorActorState,
        newPhase: Int,
        operator: String,
    ): String {
        val prev = state.dbState
        val cfg = SlgKvkConfigModule.getSeason(prev.seasonId) ?: SlgKvkConfigModule.defaultSeasonConfig
        val nowMs = GameClock.nowMillis()
        val durationSec = when (newPhase) {
            PHASE_PREVIEW -> cfg.previewSec
            PHASE_PREPARING -> cfg.preparingSec
            PHASE_FIGHTING -> cfg.fightingSec
            PHASE_SETTLING -> cfg.settlingSec
            else -> 0
        }
        val nextSeasonId = if (prev.phase == PHASE_SETTLING && newPhase == PHASE_IDLE) {
            prev.seasonId + 1
        } else {
            prev.seasonId
        }
        val resetScores = (newPhase == PHASE_PREVIEW || newPhase == PHASE_IDLE)
        val nextDoc = prev.copy(
            seasonId = nextSeasonId,
            phase = newPhase,
            phaseStartTimeMs = nowMs,
            phaseEndTimeMs = if (durationSec > 0) nowMs + durationSec * 1000L else 0L,
            sectorScores = if (resetScores) {
                mapOf(
                    1 to SlgKvkSectorRecord(1),
                    2 to SlgKvkSectorRecord(2),
                    3 to SlgKvkSectorRecord(3),
                )
            } else {
                prev.sectorScores
            },
            playerScores = if (resetScores) emptyMap() else prev.playerScores,
        )
        state.dbState = nextDoc
        Db.dbSlgKvkState.replace(nextDoc)

        if (newPhase == PHASE_SETTLING) {
            executeSettlingEvacuationAndRewards(cfg.kvkMapId, prev)
        }

        val phaseName = when (newPhase) {
            PHASE_IDLE -> "休战期"
            PHASE_PREVIEW -> "预告期"
            PHASE_PREPARING -> "战前备战期"
            PHASE_FIGHTING -> "跨服激战期（跨服战场已开放）"
            PHASE_SETTLING -> "赛季结算期（全员有序返乡并派发奖励）"
            else -> "未知阶段"
        }
        val notice = "跨服 KvK 赛季进入【$phaseName】（操作人：$operator）"
        val sectors = sectorService.listAllSectors().associateBy { it._id }
        val pushBuilder = SlgKvkStatePush.newBuilder()
            .setSeasonId(nextDoc.seasonId)
            .setPhase(newPhase)
            .setPhaseEndTimeMs(nextDoc.phaseEndTimeMs)
            .setNotice(notice)
        for ((sid, rec) in nextDoc.sectorScores.toSortedMap()) {
            pushBuilder.addSectorScores(
                SlgKvkSectorScore.newBuilder()
                    .setSectorId(sid)
                    .setSectorName(sectors[sid]?.sectorName ?: "${sid}服")
                    .setScore(rec.score)
                    .setTotalKills(rec.totalKills)
                    .build(),
            )
        }
        centerPlayerService.postAllGameBroadcastOnline(pushBuilder.build())
        logger.info { notice }
        return notice
    }

    /*
     功能：结算期按每批 50 人 / 100ms 节流清场跨服地图并通知返乡，同时通过邮件派发个人与冠军区服奖励。
     */
    private suspend fun executeSettlingEvacuationAndRewards(kvkMapId: Int, seasonDoc: DbSlgKvkState) {
        val cfg = SlgKvkConfigModule.getSeason(seasonDoc.seasonId) ?: SlgKvkConfigModule.defaultSeasonConfig
        val route = slgMapRouteService.callResolveMapNode(
            CenterSlgResolveMapNodeAsk.newBuilder().setMapId(kvkMapId).build(),
        )
        if (route.found && route.slgNodeId > 0) {
            val kvkNodeId = NodeId(route.slgNodeId)
            // 分批节流清场：每次最多清理 50 名玩家并间隔 100ms，防全服同时返乡雪崩
            for (batchRound in 0 until 200) {
                val ctrlAns = Cluster.callSlgMap(kvkNodeId) { stub ->
                    stub.adminMapControl(
                        SlgAdminMapControlAsk.newBuilder()
                            .setMapId(kvkMapId)
                            .setAction(3)
                            .setBatchLimit(EVACUATE_BATCH_SIZE)
                            .build(),
                    )
                } ?: break
                val evacuatedIds = ctrlAns.evacuatedPlayerIdsList
                for (playerId in evacuatedIds) {
                    val gameNodeId = centerPlayerService.getOnlineGameNodeId(playerId)
                    if (gameNodeId != null) {
                        Cluster.postGame(gameNodeId) { stub ->
                            stub.notifySlgKvkForceReturn(
                                GameSlgKvkForceReturnAsk.newBuilder()
                                    .setPlayerId(playerId)
                                    .setHomeMapId(0)
                                    .build(),
                            )
                        }
                    } else {
                        val dbPlayer = Db.dbPlayer.findOne(playerId)
                        if (dbPlayer != null && dbPlayer.currentMapId == kvkMapId) {
                            Db.dbPlayer.replace(
                                dbPlayer.copy(currentMapId = dbPlayer.sectorId, crossCityObjId = 0L),
                            )
                        }
                    }
                }
                if (evacuatedIds.size < EVACUATE_BATCH_SIZE) {
                    break
                }
                delay(EVACUATE_BATCH_DELAY_MS)
            }
        }

        // 发放个人积分榜奖励邮件
        val rankedPlayers = seasonDoc.playerScores.entries.sortedByDescending { it.value }
        for ((index, entry) in rankedPlayers.withIndex()) {
            val isTop = index == 0
            val rewardItemId = if (isTop) cfg.top1RewardItemId else cfg.partRewardItemId
            val rewardCount = if (isTop) cfg.top1RewardCount.toLong() else cfg.partRewardCount.toLong()
            mailService.callMailSendPlayer(
                CenterMailSendPlayerAsk.newBuilder()
                    .addTargetPlayerIds(entry.key)
                    .setTemplateKey("slg_kvk_reward")
                    .setTitle("跨服 KvK 第${index + 1}名荣耀奖励")
                    .setContent("您在本赛季跨服王座争霸中共斩获 ${entry.value} 积分，荣登战区第 ${index + 1} 名！")
                    .addRewards(
                        MailRewardItem.newBuilder()
                            .setItemId(rewardItemId)
                            .setCount(rewardCount)
                            .build(),
                    )
                    .build(),
            )
        }
    }
}
