package game.game.modules.gomoku.manager

import game.common.context.NodeContext
import game.common.modules.gomoku.config.GomokuConfigModule
import game.common.nacos.NodeId
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
import game.game.modules.rank.RankService
import game.proto.ErrorCode
import game.proto.GameType
import game.proto.GomokuMatchCancelResp
import game.proto.GomokuMatchStartResp
import game.proto.GomokuMatchSuccessPush
import game.rpc.proto.CenterCancelGomokuMatchAsk
import game.rpc.proto.CenterJoinGomokuMatchAsk
import game.rpc.proto.GameGomokuMatchSuccessAsk

/*
 功能：Game 侧五子棋匹配入队、取消退款与匹配成功房间绑定管理器。
 */
object GomokuMatchManager : IService {
    private val rankService: RankService
        get() = SingletonFactory.getInst(RankService::class.java)

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    /*
     功能：校验玩家状态并预扣入场费，匹配入队失败时退还豆子。
     */
    suspend fun handleGomokuMatchStart(playerActor: PlayerActor) {
        // 1. 校验跨玩法房间/队列互斥以及入场费豆子余额
        val playerActorState = playerActor.state
        val entryFee = GomokuConfigModule.matchEntryFee
        if (playerActorState.roomId != null) {
            playerService.postToClient(
                playerActorState,
                GomokuMatchStartResp.newBuilder()
                    .setCode(ErrorCode.MatchAlreadyInRoom)
                    .setRemainBeans(playerActorState.dbPlayer.beans)
                    .build(),
            )
            return
        }
        if (playerActorState.isInAnyMatchQueue) {
            playerService.postToClient(
                playerActorState,
                GomokuMatchStartResp.newBuilder()
                    .setCode(ErrorCode.MatchAlreadyInQueue)
                    .setRemainBeans(playerActorState.dbPlayer.beans)
                    .build(),
            )
            return
        }
        if (playerActorState.dbPlayer.beans < entryFee) {
            playerService.postToClient(
                playerActorState,
                GomokuMatchStartResp.newBuilder()
                    .setCode(ErrorCode.BeanNotEnough)
                    .setRemainBeans(playerActorState.dbPlayer.beans)
                    .build(),
            )
            return
        }

        // 2. 预扣入场费并请求 Center 加入五子棋匹配队列，失败时退还入场费
        playerActorState.dbPlayer = playerActorState.dbPlayer.withBeans(playerActorState.dbPlayer.beans - entryFee)

        val centerJoinGomokuMatchAnswer = Cluster.callCenter { centerStub ->
            centerStub.joinGomokuMatch(
                CenterJoinGomokuMatchAsk.newBuilder()
                    .setBrief(playerActorState.dbPlayer.toBrief(online = true))
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .build(),
            )
        }

        if (centerJoinGomokuMatchAnswer == null || centerJoinGomokuMatchAnswer.code != ErrorCode.ErrOk) {
            playerActorState.dbPlayer = playerActorState.dbPlayer.withBeans(playerActorState.dbPlayer.beans + entryFee)
            playerService.postToClient(
                playerActorState,
                GomokuMatchStartResp.newBuilder()
                    .setCode(centerJoinGomokuMatchAnswer?.code ?: ErrorCode.ErrServerBusy)
                    .setRemainBeans(playerActorState.dbPlayer.beans)
                    .build(),
            )
            return
        }

        // 3. 入队成功后登记本地匹配态、刷新排行榜并同步客户端余额与队列响应
        if (playerActorState.roomId == null) {
            playerActorState.matchingGameType = GameType.GameGomoku
            playerActorState.matchingTierId = 0
        }
        rankService.syncPlayerRank(playerActorState.dbPlayer)
        playerService.postToClient(
            playerActorState,
            GomokuMatchStartResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setRemainBeans(playerActorState.dbPlayer.beans)
                .setQueueSize(centerJoinGomokuMatchAnswer.queueSize)
                .build(),
        )
        playerService.postPlayerInfoSync(playerActorState)
    }

    /*
     功能：请求取消五子棋匹配，仅在确认移出队列后退还入场费。
     */
    suspend fun handleGomokuMatchCancel(playerActor: PlayerActor) {
        // 1. 请求 Center 将玩家移出五子棋匹配队列
        val playerActorState = playerActor.state
        val centerCancelGomokuMatchAnswer = Cluster.callCenter { centerStub ->
            centerStub.cancelGomokuMatch(
                CenterCancelGomokuMatchAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .build(),
            )
        }
        if (centerCancelGomokuMatchAnswer == null) {
            playerService.postToClient(
                playerActorState,
                GomokuMatchCancelResp.newBuilder()
                    .setCode(ErrorCode.ErrServerBusy)
                    .setRemainBeans(playerActorState.dbPlayer.beans)
                    .build(),
            )
            return
        }

        // 2. 确认移出队列后清理匹配态、退还入场费并同步排行榜与资产
        if (centerCancelGomokuMatchAnswer.removed) {
            if (playerActorState.matchingGameType == GameType.GameGomoku) {
                playerActorState.matchingGameType = GameType.GameUnknown
                playerActorState.matchingTierId = 0
            }
            playerActorState.dbPlayer = playerActorState.dbPlayer.withBeans(playerActorState.dbPlayer.beans + GomokuConfigModule.matchEntryFee)
            rankService.syncPlayerRank(playerActorState.dbPlayer)
            playerService.postPlayerInfoSync(playerActorState)
        }

        // 3. 向客户端下发取消匹配响应
        playerService.postToClient(
            playerActorState,
            GomokuMatchCancelResp.newBuilder()
                .setCode(centerCancelGomokuMatchAnswer.code)
                .setRemainBeans(playerActorState.dbPlayer.beans)
                .build(),
        )
    }

    /*
     功能：将五子棋匹配成功的玩家绑定到房间并向客户端推送对局信息。
     */
    fun applyGomokuMatchAssignment(
        playerActor: PlayerActor,
        gameGomokuMatchSuccessAsk: GameGomokuMatchSuccessAsk,
    ) {
        // 1. 校验玩家 Actor 在线态，清理匹配态并绑定五子棋房间与 Room 节点
        if (!playerActor.hasState()) {
            return
        }
        val playerActorState = playerActor.state
        playerActorState.matchingGameType = GameType.GameUnknown
        playerActorState.matchingTierId = 0
        playerActorState.activeGameType = GameType.GameGomoku
        playerActorState.roomId = gameGomokuMatchSuccessAsk.roomId
        playerActorState.roomNodeId = NodeId(gameGomokuMatchSuccessAsk.roomNodeId)

        // 2. 向客户端推送五子棋匹配成功与执子颜色信息
        playerService.postToClient(
            playerActorState,
            GomokuMatchSuccessPush.newBuilder()
                .setRoomId(gameGomokuMatchSuccessAsk.roomId)
                .setOpponentId(gameGomokuMatchSuccessAsk.opponentId)
                .setOpponentName(gameGomokuMatchSuccessAsk.opponentName)
                .setMyColor(gameGomokuMatchSuccessAsk.myColor)
                .build(),
        )
    }
}
