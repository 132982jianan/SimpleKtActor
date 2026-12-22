package game.game.modules.moba.manager

import game.common.db.DbMobaReplay
import game.common.db.model.MobaPlayerStats
import game.common.modules.moba.config.MobaConfigModule
import game.common.service.IService
import game.common.time.GameClock
import game.proto.MobaAiDifficulty
import game.proto.MobaEndReason
import game.proto.MobaMatchInitInfo
import game.proto.MobaModeItem
import game.proto.MobaModeType
import game.proto.MobaReplaySummary

/*
 功能：英雄峡谷 Game 侧协议组装管理器（组装模式货架与 72h 回放摘要/详情）。
 */
object MobaProtoManager : IService {
    /*
     功能：组装 3 种英雄峡谷模式展示项列表。
     */
    fun buildModeItems(): List<MobaModeItem> {
        // 1. 遍历排序后的 MOBA 模式配置并映射为客户端展示项协议
        return MobaConfigModule.sortedModeList.map { cfg ->
            // 2. 解析模式枚举并填充入场豆、奖励、积分与人数门槛字段
            val modeEnum = MobaModeType.forNumber(cfg.modeId) ?: MobaModeType.MobaModeUnknown
            MobaModeItem.newBuilder()
                .setModeType(modeEnum)
                .setName(cfg.name)
                .setDesc(cfg.desc)
                .setEntryFeeBeans(cfg.entryFeeBeans)
                .setWinRewardBeans(cfg.winRewardBeans)
                .setDailyRewardLimit(cfg.dailyRewardLimit)
                .setScoreWinDelta(cfg.scoreWinDelta)
                .setScoreLoseDelta(cfg.scoreLoseDelta)
                .setMvpBonusScore(cfg.mvpBonusScore)
                .setPvpMinHumans(cfg.pvpMinHumans)
                .setEnabled(cfg.enabled)
                .build()
        }
    }

    /*
     功能：计算玩家今日快速人机鼓励豆剩余可领次数（按上海业务日判定，回拨不清空当日计数）。
     */
    fun computeBotRewardRemaining(stats: MobaPlayerStats): Int {
        val botCfg = MobaConfigModule.getModeConfig(MobaConfigModule.MODE_BOT) ?: return 0
        val limit = botCfg.dailyRewardLimit
        if (limit <= 0) {
            return 0
        }
        val todayKey = GameClock.currentDayKey()
        val usedToday = if (stats.lastBotRewardDay == todayKey) stats.botRewardCountToday else 0
        return (limit - usedToday).coerceAtLeast(0)
    }

    /*
     功能：将持久化 DbMobaReplay 组装为本人视角的 72h 回放摘要项。
     */
    fun buildReplaySummary(replay: DbMobaReplay, playerId: Long): MobaReplaySummary {
        // 1. 定位本人结算项并统计蓝红双方总击杀数
        val mySettle = replay.settleList.firstOrNull { !it.isBot && it.playerId == playerId }
        val blueKills = replay.settleList.filter { it.team == 1 }.sumOf { it.kills }
        val redKills = replay.settleList.filter { it.team == 2 }.sumOf { it.kills }
        val myTeam = mySettle?.team ?: 1
        // 2. 组装本人视角的回放摘要协议
        return MobaReplaySummary.newBuilder()
            .setReplayId(replay._id)
            .setModeType(MobaModeType.forNumber(replay.modeType) ?: MobaModeType.MobaModeUnknown)
            .setWinnerTeam(replay.winnerTeam)
            .setEndReason(MobaEndReason.forNumber(replay.endReason) ?: MobaEndReason.MobaEndUnknown)
            .setDurationSec(replay.durationSec)
            .setFinishedAtMs(replay.finishedAt.toEpochMilliseconds())
            .setMyTeam(myTeam)
            .setMyHeroId(mySettle?.heroId ?: 101)
            .setMyWon(myTeam == replay.winnerTeam)
            .setMyKills(mySettle?.kills ?: 0)
            .setMyDeaths(mySettle?.deaths ?: 0)
            .setMyAssists(mySettle?.assists ?: 0)
            .setMyMvp(mySettle?.isMvp ?: false)
            .setBlueKills(blueKills)
            .setRedKills(redKills)
            .build()
    }

    /*
     功能：将持久化 DbMobaReplay 组装为确定性开局快照 MobaMatchInitInfo（不暴露额外敏感信息）。
     */
    fun buildReplayMatchInit(replay: DbMobaReplay): MobaMatchInitInfo {
        return MobaMatchInitInfo.newBuilder()
            .setRoomId(0L)
            .setReplayId(replay._id)
            .setModeType(MobaModeType.forNumber(replay.modeType) ?: MobaModeType.MobaModeUnknown)
            .setAiDifficulty(MobaAiDifficulty.forNumber(replay.aiDifficulty) ?: MobaAiDifficulty.MobaAiNormal)
            .setMatchSeed(replay.matchSeed)
            .setTickMs(replay.tickMs)
            .setConfigVersion(replay.configVersion)
            .addAllSeats(replay.seats.sortedBy { it.seat }.map { it.toProto() })
            .build()
    }
}
