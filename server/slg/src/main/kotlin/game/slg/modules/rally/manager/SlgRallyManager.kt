package game.slg.modules.rally.manager

import game.common.actor.ActorManagerService
import game.common.time.GameClock
import game.common.coroutine.Dispatcher
import game.common.db.model.slg.SlgBattleAttrSnapshot
import game.common.db.model.slg.SlgHeroData
import game.common.modules.id.IdService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.ErrorCode
import game.proto.SlgMarchCreateReq
import game.proto.SlgMarchType
import game.proto.SlgRallyInfo
import game.proto.SlgRallyMemberInfo
import game.rpc.proto.SlgCreateMarchAsk
import game.rpc.proto.SlgCreateRallyAnswer
import game.rpc.proto.SlgCreateRallyAsk
import game.rpc.proto.SlgJoinRallyAnswer
import game.rpc.proto.SlgJoinRallyAsk
import game.rpc.proto.SlgRallyCancelAsk
import game.rpc.proto.SlgRallyMemberArrivedAsk
import game.rpc.proto.SlgRallyTickAsk
import game.slg.modules.rally.actor.SlgRallyActor
import game.slg.modules.rally.actor.SlgRallyActorId
import game.slg.modules.rally.actor.SlgRallyActorState
import game.slg.modules.rally.model.SlgRallyMemberEntry
import game.slg.modules.region.SlgRegionService
import io.github.oshai.kotlinlogging.KotlinLogging
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/*
 功能：SLG 联盟集结管理器，串行管理集结倒计时、成员汇合校验、迟到自动返城、合军发车与停服优雅解散。
 */
class SlgRallyManager : IService {
    private val logger = KotlinLogging.logger {}
    private val timerScope = CoroutineScope(SupervisorJob() + Dispatcher.Actor)
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    // 活跃集结轻量索引（rallyId -> SlgRallyInfo 缓存与 guildId 归属）
    private val rallyId2StateSnapshotMap = ConcurrentHashMap<Long, SlgRallyInfo>()
    private val rallyId2GuildIdMap = ConcurrentHashMap<Long, Long>()
    private val pendingRallyId2StateMap = ConcurrentHashMap<SlgRallyActorId, SlgRallyActorState>()

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val idService: IdService
        get() = SingletonFactory.getInst(IdService::class.java)

    private val slgRegionService: SlgRegionService
        get() = SingletonFactory.getInst(SlgRegionService::class.java)

    /*
     功能：返回当前活跃集结总数。
     */
    fun getActiveRallyCount(): Int {
        return rallyId2GuildIdMap.size
    }

    /*
     功能：查询指定联盟当前全部活跃集结列表。
     */
    fun listRalliesByGuild(guildId: Long): List<SlgRallyInfo> {
        // 1. 校验联盟 ID 合法性
        if (guildId <= 0L) {
            return emptyList()
        }
        // 2. 遍历联盟集结索引收集归属该联盟的全部活跃集结快照
        val result = ArrayList<SlgRallyInfo>()
        for ((rallyId, gId) in rallyId2GuildIdMap) {
            if (gId == guildId) {
                val info = rallyId2StateSnapshotMap[rallyId]
                if (info != null) {
                    result.add(info)
                }
            }
        }
        return result
    }

    /*
     功能：校验玩家是否正在参与任何活跃集结。
     */
    fun countPlayerActiveRallies(playerId: Long): Int {
        var count = 0
        for (info in rallyId2StateSnapshotMap.values) {
            if (info.leaderPlayerId == playerId || info.membersList.any { it.playerId == playerId }) {
                count += 1
            }
        }
        return count
    }

    /*
     功能：发起一场新的联盟集结并调度倒计时发车任务。
     */
    suspend fun createRally(ask: SlgCreateRallyAsk): SlgCreateRallyAnswer {
        // 1. 校验联盟归属、生成集结 ID 并计算发车倒计时时间点
        if (ask.guildId <= 0L) {
            return SlgCreateRallyAnswer.newBuilder().setCode(ErrorCode.SlgGuildRequired).build()
        }
        val rallyId = idService.newSlgRallyId()
        val waitSec = ask.request.prepareSec.coerceIn(10, 1800)
        val now = GameClock.nowMillis()
        val launchTimeMs = now + waitSec * 1000L

        // 2. 组装队长成员快照与集结 Actor 初始状态
        val leaderEntry = SlgRallyMemberEntry(
            playerId = ask.playerId,
            nickname = ask.nickname,
            gameNodeId = ask.gameNodeId,
            homeSectorId = ask.homeSectorId,
            troopId = 0L,
            heroSnapshots = ask.heroesList.map { h ->
                SlgHeroData(
                    heroId = h.heroId,
                    level = h.level,
                    star = h.star,
                    activeSkillLv = h.activeSkillLv,
                    passiveSkillLv = h.passiveSkillLv,
                )
            },
            unitId2CountMap = ask.request.unitId2CountMapMap.toMutableMap(),
            attrSnapshot = SlgBattleAttrSnapshot(
                atk = ask.attrSnapshot.atk,
                def = ask.attrSnapshot.def,
                hp = ask.attrSnapshot.hp,
                marchSpeedPct = ask.attrSnapshot.marchSpeedPct,
                gatherSpeedPct = ask.attrSnapshot.gatherSpeedPct,
                loadCapPct = ask.attrSnapshot.loadCapPct,
                dmgUpPct = ask.attrSnapshot.dmgUpPct,
                dmgDownPct = ask.attrSnapshot.dmgDownPct,
                rageGainPct = ask.attrSnapshot.rageGainPct,
                critRatePct = ask.attrSnapshot.critRatePct,
                critDmgPct = ask.attrSnapshot.critDmgPct,
            ),
            arrived = true,
        )
        val state = SlgRallyActorState(
            rallyId = rallyId,
            mapId = ask.mapId,
            guildId = ask.guildId,
            guildName = ask.guildName,
            leaderPlayerId = ask.playerId,
            leaderName = ask.nickname,
            originX = ask.fromX,
            originY = ask.fromY,
            targetObjId = ask.request.targetObjId,
            targetTroopId = ask.request.targetTroopId,
            targetName = "坐标(${ask.request.targetX},${ask.request.targetY})",
            targetX = ask.request.targetX,
            targetY = ask.request.targetY,
            maxTroops = ask.maxTroops.coerceAtLeast(10000),
            launchTimeMs = launchTimeMs,
            state = 1,
            playerId2MemberMap = linkedMapOf(ask.playerId to leaderEntry),
        )
        // 3. 预注册 Actor 状态、写入联盟索引缓存并调度到点发车定时任务
        val actorId = SlgRallyActorId(rallyId)
        pendingRallyId2StateMap[actorId] = state
        actorManagerService.postProto(
            actorId,
            SlgRallyTickAsk.newBuilder().setRallyId(0L).build(),
        )
        val info = buildRallyInfo(state)
        rallyId2GuildIdMap[rallyId] = ask.guildId
        rallyId2StateSnapshotMap[rallyId] = info

        state.launchJob = timerScope.launch {
            delay(waitSec * 1000L)
            actorManagerService.postProto(
                actorId,
                SlgRallyTickAsk.newBuilder().setRallyId(rallyId).build(),
            )
        }
        return SlgCreateRallyAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setRally(info)
            .build()
    }

    /*
     功能：处理盟友申请加入指定集结（校验状态与容量后返回最新集结详情）。
     */
    suspend fun joinRally(ask: SlgJoinRallyAsk): SlgJoinRallyAnswer {
        val rallyId = ask.request.rallyId
        if (!rallyId2GuildIdMap.containsKey(rallyId)) {
            return SlgJoinRallyAnswer.newBuilder().setCode(ErrorCode.SlgRallyNotFound).build()
        }
        val answer = actorManagerService.callProto<SlgRallyActorId, SlgJoinRallyAsk, SlgJoinRallyAnswer>(
            SlgRallyActorId(rallyId),
            ask,
        )
        return answer ?: SlgJoinRallyAnswer.newBuilder().setCode(ErrorCode.SlgRallyNotFound).build()
    }

    /*
     功能：在 SlgRallyActor 邮箱内串行处理成员加入集结请求。
     */
    suspend fun handleJoinRallyInActor(actor: SlgRallyActor, ask: SlgJoinRallyAsk): SlgJoinRallyAnswer {
        // 1. 校验集结准备状态、同联盟归属与兵力容量上限
        val state = actor.state
        if (state.state != 1) {
            return SlgJoinRallyAnswer.newBuilder().setCode(ErrorCode.SlgRallyNotFound).build()
        }
        if (ask.guildId != state.guildId) {
            return SlgJoinRallyAnswer.newBuilder().setCode(ErrorCode.SlgGuildRequired).build()
        }
        val curTotal = state.playerId2MemberMap.values.sumOf { it.totalTroops }
        val addTotal = ask.request.unitId2CountMapMap.values.sum()
        if (curTotal + addTotal > state.maxTroops) {
            return SlgJoinRallyAnswer.newBuilder().setCode(ErrorCode.SlgRallyFull).build()
        }
        // 2. 登记成员参战快照数据（初始未抵达状态）
        val entry = SlgRallyMemberEntry(
            playerId = ask.playerId,
            nickname = ask.nickname,
            gameNodeId = ask.gameNodeId,
            homeSectorId = ask.homeSectorId,
            troopId = 0L,
            heroSnapshots = ask.heroesList.map { h ->
                SlgHeroData(
                    heroId = h.heroId,
                    level = h.level,
                    star = h.star,
                    activeSkillLv = h.activeSkillLv,
                    passiveSkillLv = h.passiveSkillLv,
                )
            },
            unitId2CountMap = ask.request.unitId2CountMapMap.toMutableMap(),
            attrSnapshot = SlgBattleAttrSnapshot(
                atk = ask.attrSnapshot.atk,
                def = ask.attrSnapshot.def,
                hp = ask.attrSnapshot.hp,
                marchSpeedPct = ask.attrSnapshot.marchSpeedPct,
                gatherSpeedPct = ask.attrSnapshot.gatherSpeedPct,
                loadCapPct = ask.attrSnapshot.loadCapPct,
                dmgUpPct = ask.attrSnapshot.dmgUpPct,
                dmgDownPct = ask.attrSnapshot.dmgDownPct,
                rageGainPct = ask.attrSnapshot.rageGainPct,
                critRatePct = ask.attrSnapshot.critRatePct,
                critDmgPct = ask.attrSnapshot.critDmgPct,
            ),
            arrived = false,
        )
        state.playerId2MemberMap[ask.playerId] = entry

        // 3. 派发成员主城到队长主城的集结汇合行军并刷新集结快照缓存
        // 派出一条汇合行军线从成员主城开赴队长主城
        val marchReq = SlgMarchCreateReq.newBuilder()
            .setMarchType(SlgMarchType.SlgMarchRallyJoin)
            .setTargetX(state.originX)
            .setTargetY(state.originY)
            .setRallyId(state.rallyId)
            .addAllHeroIds(ask.request.heroIdsList)
            .putAllUnitId2CountMap(ask.request.unitId2CountMapMap)
            .build()
        slgRegionService.dispatchRallyJoinMarch(
            SlgCreateMarchAsk.newBuilder()
                .setMapId(state.mapId)
                .setPlayerId(ask.playerId)
                .setNickname(ask.nickname)
                .setGameNodeId(ask.gameNodeId)
                .setGuildId(ask.guildId)
                .setGuildName(state.guildName)
                .setHomeSectorId(ask.homeSectorId)
                .setFromX(ask.fromX)
                .setFromY(ask.fromY)
                .setRequest(marchReq)
                .setAttrSnapshot(ask.attrSnapshot)
                .addAllHeroes(ask.heroesList)
                .build(),
        )

        val info = buildRallyInfo(state)
        rallyId2StateSnapshotMap[state.rallyId] = info
        return SlgJoinRallyAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setRally(info)
            .build()
    }

    /*
     功能：处理成员汇合部队抵达队长主城；若集结已发车则迟到部队自动掉头返城。
     */
    suspend fun handleMemberArrived(actor: SlgRallyActor, ask: SlgRallyMemberArrivedAsk) {
        val state = actor.state
        if (state.state != 1) {
            // 迟到：通知 Region 立即掉头返城
            slgRegionService.forceRecallTroop(state.mapId, ask.playerId, ask.troopId)
            return
        }
        val member = state.playerId2MemberMap[ask.playerId]
        if (member != null) {
            state.playerId2MemberMap[ask.playerId] = member.copy(arrived = true)
            val info = buildRallyInfo(state)
            rallyId2StateSnapshotMap[state.rallyId] = info
        }
    }

    /*
     功能：集结倒计时到点，合军编成一支高容联合集结大军向目标发车。
     */
    suspend fun handleLaunchTick(actor: SlgRallyActor, ask: SlgRallyTickAsk) {
        // 1. 首次收到消息时挂载初始状态，并忽略预热空消息或非准备态集结
        if (!actor.hasState()) {
            val initState = pendingRallyId2StateMap.remove(actor.actorId) ?: return
            actor.state = initState
        }
        if (ask.rallyId == 0L) {
            return
        }
        val state = actor.state
        if (state.state != 1) {
            return
        }
        state.state = 2
        state.launchJob = null

        // 2. 汇总所有已抵达成员的兵种数量并结合队长属性编成联合集结大军
        val mergedUnits = LinkedHashMap<Int, Int>()
        val leader = state.playerId2MemberMap[state.leaderPlayerId]
        for (member in state.playerId2MemberMap.values) {
            if (!member.arrived) {
                continue
            }
            for ((uid, cnt) in member.unitId2CountMap) {
                mergedUnits[uid] = (mergedUnits[uid] ?: 0) + cnt
            }
        }
        // 3. 向出发分块派发集结主大军行军，随后清理索引并关闭集结 Actor
        if (leader != null && mergedUnits.isNotEmpty()) {
            val marchReq = SlgMarchCreateReq.newBuilder()
                .setMarchType(SlgMarchType.SlgMarchRallyStart)
                .setTargetX(state.targetX)
                .setTargetY(state.targetY)
                .setTargetObjId(state.targetObjId)
                .setTargetTroopId(state.targetTroopId)
                .setRallyId(state.rallyId)
                .addAllHeroIds(leader.heroSnapshots.map { it.heroId })
                .putAllUnitId2CountMap(mergedUnits)
                .build()
            val attrProto = game.rpc.proto.SlgBattleAttrProto.newBuilder()
                .setAtk(leader.attrSnapshot.atk)
                .setDef(leader.attrSnapshot.def)
                .setHp(leader.attrSnapshot.hp)
                .setMarchSpeedPct(leader.attrSnapshot.marchSpeedPct)
                .setGatherSpeedPct(leader.attrSnapshot.gatherSpeedPct)
                .setLoadCapPct(leader.attrSnapshot.loadCapPct)
                .setDmgUpPct(leader.attrSnapshot.dmgUpPct)
                .setDmgDownPct(leader.attrSnapshot.dmgDownPct)
                .setRageGainPct(leader.attrSnapshot.rageGainPct)
                .setCritRatePct(leader.attrSnapshot.critRatePct)
                .setCritDmgPct(leader.attrSnapshot.critDmgPct)
                .build()
            val heroProtos = leader.heroSnapshots.map { h ->
                game.rpc.proto.SlgHeroBattleProto.newBuilder()
                    .setHeroId(h.heroId)
                    .setLevel(h.level)
                    .setStar(h.star)
                    .setActiveSkillLv(h.activeSkillLv)
                    .setPassiveSkillLv(h.passiveSkillLv)
                    .build()
            }
            slgRegionService.dispatchRallyMainArmy(
                SlgCreateMarchAsk.newBuilder()
                    .setMapId(state.mapId)
                    .setPlayerId(leader.playerId)
                    .setNickname(leader.nickname)
                    .setGameNodeId(leader.gameNodeId)
                    .setGuildId(state.guildId)
                    .setGuildName(state.guildName)
                    .setHomeSectorId(leader.homeSectorId)
                    .setFromX(state.originX)
                    .setFromY(state.originY)
                    .setRequest(marchReq)
                    .setAttrSnapshot(attrProto)
                    .addAllHeroes(heroProtos)
                    .build(),
            )
        }
        rallyId2GuildIdMap.remove(state.rallyId)
        rallyId2StateSnapshotMap.remove(state.rallyId)
        actor.close()
    }

    /*
     功能：处理集结取消或停服安全解散，停止倒计时并清理内存索引。
     */
    suspend fun handleCancel(actor: SlgRallyActor, ask: SlgRallyCancelAsk) {
        val state = actor.state
        state.state = 3
        state.launchJob?.cancel()
        state.launchJob = null
        rallyId2GuildIdMap.remove(state.rallyId)
        rallyId2StateSnapshotMap.remove(state.rallyId)
        logger.info { "SLG 集结已解散: rallyId=${state.rallyId}, reason=${ask.reason}" }
        actor.close()
    }

    /*
     功能：停服时优雅解散所有待发集结。
     */
    suspend fun cancelAllRalliesForShutdown(reason: String) {
        val ids = rallyId2GuildIdMap.keys.toList()
        for (rallyId in ids) {
            runCatching {
                actorManagerService.callProto<SlgRallyActorId, SlgRallyCancelAsk, game.rpc.proto.SlgRallyCancelAnswer>(
                    SlgRallyActorId(rallyId),
                    SlgRallyCancelAsk.newBuilder().setRallyId(rallyId).setReason(reason).build(),
                )
            }
        }
    }

    private fun buildRallyInfo(state: SlgRallyActorState): SlgRallyInfo {
        // 1. 填充集结目标、总兵力、容量与发车倒计时基础字段
        val builder = SlgRallyInfo.newBuilder()
            .setRallyId(state.rallyId)
            .setGuildId(state.guildId)
            .setLeaderPlayerId(state.leaderPlayerId)
            .setLeaderName(state.leaderName)
            .setTargetObjId(state.targetObjId)
            .setTargetName(state.targetName)
            .setTargetX(state.targetX)
            .setTargetY(state.targetY)
            .setTotalTroops(state.playerId2MemberMap.values.sumOf { it.totalTroops })
            .setMaxTroops(state.maxTroops)
            .setLaunchTimeMs(state.launchTimeMs)
            .setState(state.state)
        // 2. 逐一追加各参战成员的主将、兵力与抵达状态列表
        for (member in state.playerId2MemberMap.values) {
            builder.addMembers(
                SlgRallyMemberInfo.newBuilder()
                    .setPlayerId(member.playerId)
                    .setNickname(member.nickname)
                    .setLeadHeroId(member.heroSnapshots.firstOrNull()?.heroId ?: 0)
                    .setTroops(member.totalTroops)
                    .setArrived(member.arrived)
                    .build(),
            )
        }
        return builder.build()
    }
}
