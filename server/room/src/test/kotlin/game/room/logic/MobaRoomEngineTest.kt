package game.room.logic

import game.room.modules.moba.actor.MobaRoomActor
import com.google.gson.JsonParser
import game.common.actor.Actor
import game.common.actor.ActorGroup
import game.common.actor.ActorManagerService
import game.common.actor.ActorRegistry
import game.common.modules.moba.MobaReplayArchiveService
import game.common.modules.moba.config.MobaConfigModule
import game.common.nacos.NodeId
import game.common.service.SingletonFactory
import game.common.xls.Tables
import game.proto.ErrorCode
import game.proto.MobaAiDifficulty
import game.proto.MobaCmdType
import game.proto.MobaEndReason
import game.proto.MobaFrameCmd
import game.proto.MobaFrameData
import game.proto.MobaFrameInputReq
import game.proto.MobaLoadProgressReq
import game.proto.MobaModeType
import game.proto.MobaPickHeroReq
import game.proto.MobaStateHashReq
import game.proto.MobaSurrenderReq
import game.proto.MobaSyncFramesReq
import game.proto.PlayerBrief
import game.room.modules.moba.manager.MobaConsensusManager
import game.room.modules.moba.manager.MobaLockstepTickManager
import game.room.modules.moba.manager.MobaReconnectManager
import game.room.modules.moba.manager.MobaReplayArchiveManager
import game.room.modules.moba.manager.MobaRoomActorManager
import game.room.modules.moba.manager.MobaRoomBroadcastManager
import game.room.modules.moba.manager.MobaRoomPhaseManager
import game.room.modules.moba.actor.MobaRoomActorId
import game.room.modules.moba.actor.MobaRoomActorState
import game.room.modules.moba.model.MobaRoomPhase
import game.rpc.proto.MobaRoomCreateAsk
import game.rpc.proto.MobaRoomSeatInitAsk
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class MobaRoomEngineTest {
    @BeforeTest
    fun setUp() {
        SingletonFactory.clear()
        SingletonFactory.register(
            listOf(
                ActorManagerService(),
                MobaReplayArchiveService,
                MobaRoomBroadcastManager,
                MobaRoomPhaseManager,
                MobaLockstepTickManager,
                MobaReconnectManager,
                MobaConsensusManager,
                MobaReplayArchiveManager,
                MobaRoomActorManager,
            ),
        )
        val tables = Tables { tableName ->
            val stream = checkNotNull(javaClass.classLoader.getResourceAsStream("config/json/$tableName.json"))
            stream.bufferedReader().use { reader ->
                JsonParser.parseReader(reader)
            }
        }
        MobaConfigModule.loadConfig(tables)
    }

    @AfterTest
    fun tearDown() {
        SingletonFactory.clear()
    }

    private fun createTestActor(
        roomId: Long,
        modeType: MobaModeType,
        humanPlayerIds: Map<Int, Long>,
    ): MobaRoomActor {
        val group = ActorGroup<MobaRoomActorId, MobaRoomActorState>(ActorRegistry())
        val actor = Actor(MobaRoomActorId(roomId), group)
        val seats = (0..9).map { seatIndex ->
            val team = if (seatIndex < 5) 1 else 2
            val roleSlot = (seatIndex % 5) + 1
            val humanId = humanPlayerIds[seatIndex]
            val isBot = humanId == null
            val brief = PlayerBrief.newBuilder()
                .setPlayerId(humanId ?: 0L)
                .setNickname(if (isBot) "AI-$seatIndex" else "Player-$humanId")
                .build()
            MobaRoomSeatInitAsk.newBuilder()
                .setSeat(seatIndex)
                .setTeam(team)
                .setRoleSlot(roleSlot)
                .setIsBot(isBot)
                .setGameNodeId(0)
                .setBrief(brief)
                .build()
        }
        val createResp = MobaRoomActorManager.handleMobaRoomCreate(
            actor,
            MobaRoomCreateAsk.newBuilder()
                .setRoomId(roomId)
                .setReplayId(roomId + 1000L)
                .setModeType(modeType)
                .setAiDifficulty(MobaAiDifficulty.MobaAiNormal)
                .addAllSeats(seats)
                .build(),
        )
        assertTrue(createResp.ok)
        return actor
    }

    @Test
    fun loadsMobaConfigModuleCorrectly() {
        assertEquals(3, MobaConfigModule.sortedModeList.size)
        assertEquals(10, MobaConfigModule.allHeroList.size)
        assertEquals(40, MobaConfigModule.skillId2SkillConfigMap.size)
        assertEquals(12, MobaConfigModule.sortedItemList.size)
        assertEquals(25, MobaConfigModule.heroSelectSec)
        assertEquals(15, MobaConfigModule.loadTimeoutSec)
        assertEquals(5, MobaConfigModule.disconnectAiSec)
        assertEquals(60, MobaConfigModule.allOfflineDestroySec)
        assertEquals(300, MobaConfigModule.surrenderMinSec)
        assertEquals(900, MobaConfigModule.suddenDeathSec)
        assertEquals(1500, MobaConfigModule.maxDurationSec)
        assertEquals(72, MobaConfigModule.replayRetentionHours)
    }

    @Test
    fun blindPickEnforcesUniquenessAndAdvancesToLoadingThenRunning() {
        val actor = createTestActor(
            roomId = 101L,
            modeType = MobaModeType.MobaModeCustom,
            humanPlayerIds = mapOf(0 to 1001L, 1 to 1002L),
        )
        val state = actor.state
        assertEquals(MobaRoomPhase.HERO_SELECT, state.phase)

        // 1001 选 101 德玛剑卫（不锁）
        val pick1 = MobaRoomPhaseManager.handlePickHero(
            actor,
            state,
            1001L,
            MobaPickHeroReq.newBuilder().setHeroId(101).setLockIn(false).build(),
        )
        assertEquals(ErrorCode.ErrOk, pick1.code)

        // 同队 1002 尝试重复选 101，应被拒
        val pickDup = MobaRoomPhaseManager.handlePickHero(
            actor,
            state,
            1002L,
            MobaPickHeroReq.newBuilder().setHeroId(101).setLockIn(false).build(),
        )
        assertEquals(ErrorCode.MobaHeroAlreadyPicked, pickDup.code)

        // 1001 锁定 101，1002 锁定 105 -> 全员锁定立即切入 LOADING
        assertEquals(
            ErrorCode.ErrOk,
            MobaRoomPhaseManager.handlePickHero(
                actor,
                state,
                1001L,
                MobaPickHeroReq.newBuilder().setHeroId(101).setLockIn(true).build(),
            ).code,
        )
        assertEquals(MobaRoomPhase.HERO_SELECT, state.phase)
        assertEquals(
            ErrorCode.ErrOk,
            MobaRoomPhaseManager.handlePickHero(
                actor,
                state,
                1002L,
                MobaPickHeroReq.newBuilder().setHeroId(105).setLockIn(true).build(),
            ).code,
        )
        assertEquals(MobaRoomPhase.LOADING, state.phase)
        // 蓝方 5 人英雄各不相同
        val blueHeroes = state.seats.filter { it.team == 1 }.map { it.heroId }
        assertEquals(5, blueHeroes.distinct().size)

        // 双方加载 100% 就绪 -> 立即开战进入 RUNNING
        assertEquals(
            ErrorCode.ErrOk,
            MobaRoomPhaseManager.handleLoadProgress(
                actor,
                state,
                1001L,
                MobaLoadProgressReq.newBuilder().setProgress(100).setReady(true).build(),
            ).code,
        )
        assertEquals(MobaRoomPhase.LOADING, state.phase)
        assertEquals(
            ErrorCode.ErrOk,
            MobaRoomPhaseManager.handleLoadProgress(
                actor,
                state,
                1002L,
                MobaLoadProgressReq.newBuilder().setProgress(100).setReady(true).build(),
            ).code,
        )
        assertEquals(MobaRoomPhase.RUNNING, state.phase)
        state.cancelAllTimers()
    }

    @Test
    fun lockstepTickSanitizesSeatRateLimitsAndHandlesDisconnectTakeoverAndCatchup() = runBlocking {
        val actor = createTestActor(
            roomId = 202L,
            modeType = MobaModeType.MobaModeCustom,
            humanPlayerIds = mapOf(0 to 2001L, 5 to 2002L),
        )
        val state = actor.state
        MobaRoomPhaseManager.enterLoading(actor, state)
        MobaRoomPhaseManager.startBattle(actor, state)
        state.cancelAllTimers()

        // 客户端企图伪造 seat=5 与权威指令 CmdAiTakeover
        val inputResp = MobaLockstepTickManager.handleSubmitFrameInput(
            state,
            2001L,
            MobaFrameInputReq.newBuilder()
                .addCmds(
                    MobaFrameCmd.newBuilder()
                        .setSeat(5)
                        .setCmdType(MobaCmdType.CmdMove)
                        .setParam1(50000)
                        .setParam2(60000)
                        .build(),
                )
                .addCmds(
                    MobaFrameCmd.newBuilder()
                        .setSeat(0)
                        .setCmdType(MobaCmdType.CmdAiTakeover)
                        .setParam1(1)
                        .build(),
                )
                .build(),
        )
        assertEquals(ErrorCode.ErrOk, inputResp.code)

        // 超过单帧 6 条限流
        val floodBuilder = MobaFrameInputReq.newBuilder()
        repeat(6) {
            floodBuilder.addCmds(MobaFrameCmd.newBuilder().setCmdType(MobaCmdType.CmdStop).build())
        }
        assertEquals(
            ErrorCode.MobaFrameInputTooFrequent,
            MobaLockstepTickManager.handleSubmitFrameInput(state, 2001L, floodBuilder.build()).code,
        )

        // 执行第 0 帧 Tick：仅 CmdMove 保留且 seat 被强制覆写为 0
        MobaLockstepTickManager.handleTick(actor, state.tickSeq)
        state.cancelAllTimers()
        assertEquals(0, state.currentFrame)
        assertEquals(1, state.sparseRecordedFrameList.size)
        val frame0 = state.sparseRecordedFrameList[0]
        assertEquals(0, frame0.frameIndex)
        assertEquals(1, frame0.cmds.size)
        assertEquals(0, frame0.cmds[0].seat)
        assertEquals(MobaCmdType.CmdMove, frame0.cmds[0].cmdType)

        // 执行第 1 帧空指令 Tick：不写入稀疏历史表
        MobaLockstepTickManager.handleTick(actor, state.tickSeq)
        state.cancelAllTimers()
        assertEquals(1, state.currentFrame)
        assertEquals(1, state.sparseRecordedFrameList.size)

        // 模拟 2001 断线满 5 秒 -> 自动注入 CmdAiTakeover(seat=0, param1=1)
        assertTrue(MobaReconnectManager.handlePlayerOffline(state, 2001L))
        state.findSeatByPlayerId(2001L)!!.disconnectAtMs = System.currentTimeMillis() - 6_000L
        MobaLockstepTickManager.handleTick(actor, state.tickSeq)
        state.cancelAllTimers()
        assertTrue(state.findSeatByPlayerId(2001L)!!.aiTakeover)
        val takeoverFrame = state.sparseRecordedFrameList.last()
        assertEquals(MobaCmdType.CmdAiTakeover, takeoverFrame.cmds[0].cmdType)
        assertEquals(1, takeoverFrame.cmds[0].param1)

        // 2001 重连并分页拉取历史帧追平 -> 下一拍自动注入 CmdAiTakeover(seat=0, param1=0)
        assertTrue(
            MobaReconnectManager.handlePlayerReconnect(
                state,
                2001L,
                NodeId(1),
                PlayerBrief.newBuilder().setPlayerId(2001L).setNickname("Player-2001").build(),
            ),
        )
        val syncResp = MobaReconnectManager.handleSyncFrames(
            state,
            2001L,
            MobaSyncFramesReq.newBuilder().setFromFrame(0).setBatchSize(500).build(),
        )
        assertEquals(ErrorCode.ErrOk, syncResp.code)
        assertFalse(syncResp.hasMore)
        assertEquals(2, syncResp.framesCount)
        assertTrue(state.findSeatByPlayerId(2001L)!!.pendingResumeFromAi)

        MobaLockstepTickManager.handleTick(actor, state.tickSeq)
        state.cancelAllTimers()
        assertFalse(state.findSeatByPlayerId(2001L)!!.aiTakeover)
        val resumeFrame = state.sparseRecordedFrameList.last()
        assertEquals(MobaCmdType.CmdAiTakeover, resumeFrame.cmds[0].cmdType)
        assertEquals(0, resumeFrame.cmds[0].param1)
    }

    @Test
    fun detectsDesyncHashAndSurrenderRulesAndGzipRoundTrip() = runBlocking {
        val actor = createTestActor(
            roomId = 303L,
            modeType = MobaModeType.MobaModeCustom,
            humanPlayerIds = mapOf(0 to 3001L, 5 to 3002L),
        )
        val state = actor.state
        MobaRoomPhaseManager.enterLoading(actor, state)
        MobaRoomPhaseManager.startBattle(actor, state)
        state.cancelAllTimers()

        // 两个客户端同帧上报不同哈希 -> 检出分歧
        MobaConsensusManager.handleStateHash(
            state,
            3001L,
            MobaStateHashReq.newBuilder().setFrameIndex(40).setStateHash(11111).build(),
        )
        assertFalse(40 in state.warnedDesyncFrameSet)
        MobaConsensusManager.handleStateHash(
            state,
            3002L,
            MobaStateHashReq.newBuilder().setFrameIndex(40).setStateHash(22222).build(),
        )
        assertTrue(40 in state.warnedDesyncFrameSet)

        // 约战房未满 5 分钟发起投降被拒
        state.currentFrame = 100
        val earlySurrender = MobaConsensusManager.handleSurrender(
            actor,
            state,
            3001L,
            MobaSurrenderReq.newBuilder().setAgree(true).build(),
        )
        assertEquals(ErrorCode.MobaSurrenderTooEarly, earlySurrender.code)

        // GZIP 稀疏帧压缩解压往返一致
        val sampleFrames = listOf(
            MobaFrameData.newBuilder()
                .setFrameIndex(10)
                .addCmds(MobaFrameCmd.newBuilder().setSeat(0).setCmdType(MobaCmdType.CmdMove).setParam1(12000).setParam2(34000).build())
                .build(),
            MobaFrameData.newBuilder()
                .setFrameIndex(250)
                .addCmds(MobaFrameCmd.newBuilder().setSeat(5).setCmdType(MobaCmdType.CmdCastSkill).setParam1(0).setParam2(80000).setParam3(80000).build())
                .build(),
        )
        val compressed = MobaReplayArchiveService.compressSparseFrames(sampleFrames)
        assertTrue(compressed.isNotEmpty())
        val restored = MobaReplayArchiveService.decompressSparseFrames(compressed)
        assertEquals(sampleFrames, restored)
    }
}
