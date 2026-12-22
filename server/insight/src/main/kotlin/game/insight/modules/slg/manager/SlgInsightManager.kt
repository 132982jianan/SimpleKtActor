package game.insight.modules.slg.manager

import game.common.nacos.NodeId
import game.common.nacos.NodeKind
import game.common.rpc.Cluster
import game.common.service.IService
import game.insight.modules.slg.model.SlgClusterStatusResponse
import game.insight.modules.slg.model.SlgGmGrantRequest
import game.insight.modules.slg.model.SlgGmGrantResponse
import game.insight.modules.slg.model.SlgKvkPhaseRequest
import game.insight.modules.slg.model.SlgKvkPhaseResponse
import game.insight.modules.slg.model.SlgMapNodeStatsResponse
import game.rpc.proto.CenterSlgKvkAdminAdvanceAsk
import game.rpc.proto.CenterSlgKvkGetInfoAsk
import game.rpc.proto.GameAdminGrantSlgItemsAsk
import game.rpc.proto.SlgAdminMapControlAsk

/*
 功能：Insight SLG 运维管理器，提供全集群 SLG 地图节点负载聚合、KvK 阶段热控与玩家道具/资源直发能力。
 */
class SlgInsightManager : IService {

    /*
     功能：聚合查询全部健康 SLG 大地图节点负载及 Center 跨服 KvK 赛季信息。
     */
    suspend fun getClusterStatus(): SlgClusterStatusResponse {
        // 1. 向 Center 查询跨服 KvK 当前赛季与阶段信息
        val centerSlgKvkGetInfoAnswer = Cluster.callCenter { stub ->
            stub.slgKvkGetInfo(CenterSlgKvkGetInfoAsk.newBuilder().setPlayerId(0L).build())
        }
        // 2. 遍历全部健康 SLG 节点，采集各区服大地图与跨服战场负载指标
        val slgNodes = Cluster.getNodeSubscriber(NodeKind.slg).getAllClients().keys
        val mapStatsList = ArrayList<SlgMapNodeStatsResponse>()
        for (nodeId in slgNodes) {
            val mapId = if (nodeId.id == 4) 10001 else nodeId.id
            val slgAdminMapControlAnswer = Cluster.callSlgMap(nodeId) { stub ->
                stub.adminMapControl(
                    SlgAdminMapControlAsk.newBuilder()
                        .setMapId(mapId)
                        .setAction(1)
                        .build(),
                )
            }
            if (slgAdminMapControlAnswer != null) {
                mapStatsList.add(
                    SlgMapNodeStatsResponse(
                        slgNodeId = nodeId.id,
                        mapId = mapId,
                        cityCount = slgAdminMapControlAnswer.cityCount,
                        troopCount = slgAdminMapControlAnswer.troopCount,
                        battleCount = slgAdminMapControlAnswer.battleCount,
                        rallyCount = slgAdminMapControlAnswer.rallyCount,
                        watcherCount = slgAdminMapControlAnswer.watcherCount,
                        message = slgAdminMapControlAnswer.message,
                    ),
                )
            }
        }
        // 3. 汇总 KvK 状态与按节点排序的地图负载返回
        return SlgClusterStatusResponse(
            seasonId = centerSlgKvkGetInfoAnswer?.seasonId ?: 1,
            kvkPhase = centerSlgKvkGetInfoAnswer?.phase ?: 0,
            kvkMapId = centerSlgKvkGetInfoAnswer?.kvkMapId ?: 10001,
            maps = mapStatsList.sortedBy { it.slgNodeId },
        )
    }

    /*
     功能：调用 Center 手动推进或重置跨服 KvK 赛季阶段。
     */
    suspend fun updateKvkPhase(slgKvkPhaseRequest: SlgKvkPhaseRequest): SlgKvkPhaseResponse {
        // 1. 调用 Center 推进或重置 KvK 赛季阶段
        val centerSlgKvkAdminAdvanceAnswer = Cluster.callCenter { stub ->
            stub.slgKvkAdminAdvancePhase(
                CenterSlgKvkAdminAdvanceAsk.newBuilder()
                    .setTargetPhase(slgKvkPhaseRequest.targetPhase)
                    .setOperator("insight")
                    .build(),
            )
        }
        // 2. 转换 RPC 响应或返回 Center 不可用错误
        return if (centerSlgKvkAdminAdvanceAnswer != null) {
            SlgKvkPhaseResponse(
                ok = centerSlgKvkAdminAdvanceAnswer.ok,
                currentPhase = centerSlgKvkAdminAdvanceAnswer.newPhase,
                seasonId = 1,
                message = centerSlgKvkAdminAdvanceAnswer.message,
            )
        } else {
            SlgKvkPhaseResponse(
                ok = false,
                currentPhase = 0,
                seasonId = 0,
                message = "Center 节点不可用",
            )
        }
    }

    /*
     功能：向指定玩家发放 SLG 资源、加速道具、护盾或迁服令/跨服通行证。
     */
    suspend fun grantItems(slgGmGrantRequest: SlgGmGrantRequest): SlgGmGrantResponse {
        // 1. 校验玩家 ID 与发放道具表非空
        if (slgGmGrantRequest.playerId <= 0L || slgGmGrantRequest.items.isEmpty()) {
            return SlgGmGrantResponse(ok = false, message = "参数 playerId 或 items 无效")
        }
        // 2. 组装发放请求并转发至 Game 节点执行
        val gameAdminGrantSlgItemsAsk = GameAdminGrantSlgItemsAsk.newBuilder()
            .setPlayerId(slgGmGrantRequest.playerId)
            .putAllItems(slgGmGrantRequest.items)
            .build()
        val gameAdminGrantSlgItemsAnswer = Cluster.callGame(NodeId(1)) { stub ->
            stub.adminGrantSlgItems(gameAdminGrantSlgItemsAsk)
        }
        // 3. 返回发放结果或节点不可用提示
        return if (gameAdminGrantSlgItemsAnswer != null) {
            SlgGmGrantResponse(ok = gameAdminGrantSlgItemsAnswer.ok, message = gameAdminGrantSlgItemsAnswer.message)
        } else {
            SlgGmGrantResponse(ok = false, message = "Game 节点不可用")
        }
    }
}
