package game.common.modules.gameTime.manager

import game.common.modules.gameTime.model.NodeTimeSyncResult
import game.common.nacos.NodeKind
import game.common.rpc.Cluster
import game.common.service.IService
import game.rpc.proto.DaemonUpdateGameTimeAsk

/*
 功能：全集群分布式时钟偏移广播管理器，通过 Daemon gRPC 同步至所有存活节点。
 */
object GameTimeBroadcastManager : IService {
    /*
     功能：向集群全部节点广播目标时间偏移量并汇总各节点同步结果。
     */
    suspend fun callAllDaemonUpdateGameTime(
        offsetMillis: Long,
        forceReset: Boolean,
    ): List<NodeTimeSyncResult> {
        val updateTimeRequest = DaemonUpdateGameTimeAsk.newBuilder()
            .setOffsetMillis(offsetMillis)
            .setForceReset(forceReset)
            .build()

        val syncResults = mutableListOf<NodeTimeSyncResult>()
        // Game 的玩家跨天事件会向 Center 读取当日好友额度，先将时间送达 Center。
        for (kind in listOf(NodeKind.center) + (NodeKind.entries - NodeKind.center)) {
            val nodeId2SyncResultMap = Cluster.callAllDaemon(kind) { stub ->
                stub.updateGameTime(updateTimeRequest)
            }
            for ((nodeId, rpcResult) in nodeId2SyncResultMap) {
                val syncResponse = rpcResult.getOrNull()
                if (syncResponse != null) {
                    syncResults.add(
                        NodeTimeSyncResult(
                            nodeKind = kind.name,
                            nodeId = nodeId.id,
                            reachable = true,
                            applied = syncResponse.applied,
                            currentOffsetMillis = syncResponse.currentOffsetMillis,
                            currentGameTimeMillis = syncResponse.currentGameTimeMillis,
                            message = syncResponse.message,
                        ),
                    )
                } else {
                    syncResults.add(
                        NodeTimeSyncResult(
                            nodeKind = kind.name,
                            nodeId = nodeId.id,
                            reachable = false,
                            applied = false,
                            currentOffsetMillis = -1L,
                            currentGameTimeMillis = -1L,
                            message = rpcResult.exceptionOrNull()?.message ?: "节点不可达",
                        ),
                    )
                }
            }
        }
        return syncResults.sortedWith(compareBy({ it.nodeKind }, { it.nodeId }))
    }
}
