package game.game.modules.gomoku.manager

import game.common.actor.Actor
import game.common.context.NodeContext
import game.common.modules.gomoku.config.GomokuConfigModule
import game.common.nacos.NodeId
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.game.modules.player.model.PlayerActorId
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
    suspend fun handleGomokuMatchStart(player: Player) {
        val entryFee = GomokuConfigModule.matchEntryFee
        if (player.roomId != null) {
            playerService.postToClient(
                player,
                GomokuMatchStartResp.newBuilder()
                    .setCode(ErrorCode.MatchAlreadyInRoom)
                    .setRemainBeans(player.dbPlayer.beans)
                    .build(),
            )
            return
        }
        if (player.isInAnyMatchQueue) {
            playerService.postToClient(
                player,
                GomokuMatchStartResp.newBuilder()
                    .setCode(ErrorCode.MatchAlreadyInQueue)
                    .setRemainBeans(player.dbPlayer.beans)
                    .build(),
            )
            return
        }
        if (player.dbPlayer.beans < entryFee) {
            playerService.postToClient(
                player,
                GomokuMatchStartResp.newBuilder()
                    .setCode(ErrorCode.BeanNotEnough)
                    .setRemainBeans(player.dbPlayer.beans)
                    .build(),
            )
            return
        }

        player.dbPlayer = player.dbPlayer.copy(beans = player.dbPlayer.beans - entryFee)

        val joinResp = Cluster.callCenter { stub ->
            stub.joinGomokuMatch(
                CenterJoinGomokuMatchAsk.newBuilder()
                    .setBrief(player.dbPlayer.toBrief(online = true))
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .build(),
            )
        }

        if (joinResp == null || joinResp.code != ErrorCode.ErrOk) {
            player.dbPlayer = player.dbPlayer.copy(beans = player.dbPlayer.beans + entryFee)
            playerService.postToClient(
                player,
                GomokuMatchStartResp.newBuilder()
                    .setCode(joinResp?.code ?: ErrorCode.ErrServerBusy)
                    .setRemainBeans(player.dbPlayer.beans)
                    .build(),
            )
            return
        }

        if (player.roomId == null) {
            player.matchingGameType = GameType.GameGomoku
            player.matchingTierId = 0
        }
        rankService.syncPlayerRank(player.dbPlayer)
        playerService.postToClient(
            player,
            GomokuMatchStartResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setRemainBeans(player.dbPlayer.beans)
                .setQueueSize(joinResp.queueSize)
                .build(),
        )
        playerService.postPlayerInfoSync(player)
    }

    /*
     功能：请求取消五子棋匹配，仅在确认移出队列后退还入场费。
     */
    suspend fun handleGomokuMatchCancel(player: Player) {
        val cancelResp = Cluster.callCenter { stub ->
            stub.cancelGomokuMatch(
                CenterCancelGomokuMatchAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .build(),
            )
        }
        if (cancelResp == null) {
            playerService.postToClient(
                player,
                GomokuMatchCancelResp.newBuilder()
                    .setCode(ErrorCode.ErrServerBusy)
                    .setRemainBeans(player.dbPlayer.beans)
                    .build(),
            )
            return
        }

        if (cancelResp.removed) {
            if (player.matchingGameType == GameType.GameGomoku) {
                player.matchingGameType = GameType.GameUnknown
                player.matchingTierId = 0
            }
            player.dbPlayer = player.dbPlayer.copy(beans = player.dbPlayer.beans + GomokuConfigModule.matchEntryFee)
            rankService.syncPlayerRank(player.dbPlayer)
            playerService.postPlayerInfoSync(player)
        }

        playerService.postToClient(
            player,
            GomokuMatchCancelResp.newBuilder()
                .setCode(cancelResp.code)
                .setRemainBeans(player.dbPlayer.beans)
                .build(),
        )
    }

    /*
     功能：将五子棋匹配成功的玩家绑定到房间并向客户端推送对局信息。
     */
    fun applyGomokuMatchAssignment(
        actor: Actor<PlayerActorId, Player>,
        req: GameGomokuMatchSuccessAsk,
    ) {
        if (!actor.hasState()) {
            return
        }
        val state = actor.state
        state.matchingGameType = GameType.GameUnknown
        state.matchingTierId = 0
        state.activeGameType = GameType.GameGomoku
        state.roomId = req.roomId
        state.roomNodeId = NodeId(req.roomNodeId)

        playerService.postToClient(
            state,
            GomokuMatchSuccessPush.newBuilder()
                .setRoomId(req.roomId)
                .setOpponentId(req.opponentId)
                .setOpponentName(req.opponentName)
                .setMyColor(req.myColor)
                .build(),
        )
    }
}
