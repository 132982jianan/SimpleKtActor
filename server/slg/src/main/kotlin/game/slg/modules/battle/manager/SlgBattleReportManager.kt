package game.slg.modules.battle.manager

import game.common.rpc.Cluster
import game.common.service.IService
import game.rpc.proto.CenterMailSendPlayerAsk
import game.slg.modules.battle.actor.SlgBattleActorState
import game.slg.modules.battle.model.SlgBattleReportData
import game.slg.modules.battle.model.SlgBattleReportUnitEntry
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/*
 功能：SLG 战斗战报归档管理器，战毕生成结构化 JSON 战报并通过 Center.MailService（mailCategory=1）推送给全体参战玩家。
 */
class SlgBattleReportManager : IService {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    /*
     功能：汇总战斗明细并生成结构化战报数据。
     */
    fun buildBattleReport(state: SlgBattleActorState, attackerWon: Boolean): SlgBattleReportData {
        // 1. 映射战斗类型中文标签
        val kindLabel = when (state.battleKind) {
            1 -> "野外讨伐"
            2 -> "野外野战"
            3 -> "攻城掠夺"
            else -> "据点争夺"
        }
        // 2. 汇总各参战单位的兵力战损、击杀、伤害与技能施放统计
        val entries = state.unitId2UnitMap.values.map { unit ->
            SlgBattleReportUnitEntry(
                entityId = unit.entityId,
                side = unit.side,
                ownerName = unit.ownerName,
                leadHeroId = unit.leadHeroId,
                unitClass = unit.unitClass,
                initTroops = unit.initTroops,
                remainTroops = unit.currentTroops,
                lightWounded = unit.lightWounded,
                heavyWounded = unit.heavyWounded,
                deadTroops = unit.deadTroops,
                kills = unit.totalKills,
                damageDealt = unit.totalDamageDealt,
                skillCasts = unit.skillCastCount,
            )
        }
        // 3. 封装战报主体与截断后的关键战报日志
        return SlgBattleReportData(
            battleId = state.battleId,
            mapId = state.mapId,
            battleKind = kindLabel,
            centerX = state.centerX,
            centerY = state.centerY,
            rounds = state.round,
            attackerWon = attackerWon,
            participants = entries,
            keyLogs = state.battleLogs.take(24),
        )
    }

    /*
     功能：将战报以结构化邮件（mailCategory=1 + extraJson）异步归档发送给所有参战真人玩家。
     */
    fun dispatchBattleReportMails(state: SlgBattleActorState, attackerWon: Boolean) {
        // 1. 生成结构化战报 JSON 并筛选去重后的参战真人玩家列表
        val report = buildBattleReport(state, attackerWon)
        val extraJson = json.encodeToString(report)
        val playerIds = state.unitId2UnitMap.values
            .filter { it.ownerPlayerId > 0L }
            .map { it.ownerPlayerId }
            .distinct()
        if (playerIds.isEmpty()) {
            return
        }
        // 2. 统计攻守残兵并拼接战报邮件标题与正文摘要
        val resultText = if (attackerWon) "攻方获胜" else "守方获胜"
        val title = "【SLG 战报】${report.battleKind}（${state.centerX},${state.centerY}）- $resultText"
        val atkRemain = state.unitId2UnitMap.values.filter { it.side == 1 }.sumOf { it.currentTroops }
        val defRemain = state.unitId2UnitMap.values.filter { it.side == 2 }.sumOf { it.currentTroops }
        val content = "战斗历时 ${state.round} 秒，$resultText。攻方残余兵力 $atkRemain，守方残余兵力 $defRemain。点击下方战报详情查看各部队战损与技能释放统计。"
        // 3. 通过 Center 邮件服务异步归档下发战报邮件
        Cluster.postCenter { centerStub ->
            centerStub.mailSendPlayer(
                CenterMailSendPlayerAsk.newBuilder()
                    .addAllTargetPlayerIds(playerIds)
                    .setTemplateKey("slg_battle_report")
                    .setTitle(title)
                    .setContent(content)
                    .setExpireDays(14)
                    .setShowOnly(true)
                    .setMailCategory(1)
                    .setExtraJson(extraJson)
                    .build(),
            )
        }
    }
}
