package game.slg.modules.world.model

import game.common.db.DbSlgMapObj
import game.common.db.DbSlgTroop

/**
 * SLG 节点重启后经过停服时长补偿与异常自愈后的全图恢复报告。
 */
data class SlgRecoveryReport(
    val recoveredObjs: List<DbSlgMapObj>,
    val recoveredTroops: List<DbSlgTroop>,
    val instantReturnedTroops: List<DbSlgTroop>,
    val deletedObjIds: List<Long>,
    val crashRecoveredFightingCount: Int,
    val offlineGatherCompensatedCount: Int,
    val offlineMarchCompensatedCount: Int,
)
