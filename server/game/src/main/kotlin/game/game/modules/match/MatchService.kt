package game.game.modules.match

import game.common.actor.Actor
import game.common.modules.match.config.MatchConfigModule
import game.common.nacos.NodeId
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.context.NodeContext
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.game.modules.player.model.PlayerActorId
import game.game.modules.rank.RankService
import game.proto.ErrorCode
import game.proto.GameType
import game.proto.MatchCancelResp
import game.proto.MatchStartResp
import game.proto.MatchSuccessPush
import game.rpc.proto.CenterCancelMatchAsk
import game.rpc.proto.CenterJoinMatchAsk
import game.rpc.proto.GameMatchSuccessAsk

object MatchService : IService {
    private val rankService: RankService
        get() = SingletonFactory.getInst(RankService::class.java)

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    /*
     功能：校验玩家状态并预扣入场费，匹配入队失败时退还豆子。
     */
    suspend fun handleMatchStart(player: Player) {
        val entryFee = MatchConfigModule.matchEntryFee
        if (player.roomId != null) {
            playerService.postToClient(
                player,
                MatchStartResp.newBuilder()
                    .setCode(ErrorCode.MatchAlreadyInRoom)
                    .setRemainBeans(player.dbPlayer.beans)
                    .build(),
            )
            return
        }
        if (player.isInAnyMatchQueue) {
            playerService.postToClient(
                player,
                MatchStartResp.newBuilder()
                    .setCode(ErrorCode.MatchAlreadyInQueue)
                    .setRemainBeans(player.dbPlayer.beans)
                    .build(),
            )
            return
        }
        if (player.dbPlayer.beans < entryFee) {
            playerService.postToClient(
                player,
                MatchStartResp.newBuilder()
                    .setCode(ErrorCode.BeanNotEnough)
                    .setRemainBeans(player.dbPlayer.beans)
                    .build(),
            )
            return
        }

        player.dbPlayer = player.dbPlayer.copy(beans = player.dbPlayer.beans - entryFee)

        val joinResp = Cluster.callCenter { stub ->
            stub.joinMatch(
                CenterJoinMatchAsk.newBuilder()
                    .setBrief(player.dbPlayer.toBrief(online = true))
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .build(),
            )
        }

        if (joinResp == null || joinResp.code != ErrorCode.ErrOk) {
            player.dbPlayer = player.dbPlayer.copy(beans = player.dbPlayer.beans + entryFee)

            playerService.postToClient(
                player,
                MatchStartResp.newBuilder()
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
            MatchStartResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setRemainBeans(player.dbPlayer.beans)
                .setQueueSize(joinResp.queueSize)
                .build(),
        )
        playerService.postPlayerInfoSync(player)
    }

    /*
     功能：请求取消匹配，仅在确认移出队列后退还入场费。
     */
    suspend fun handleMatchCancel(player: Player) {
        val cancelResp = Cluster.callCenter { stub ->
            stub.cancelMatch(
                CenterCancelMatchAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .build(),
            )
        }
        if (cancelResp == null) {
            playerService.postToClient(
                player,
                MatchCancelResp.newBuilder()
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
            player.dbPlayer = player.dbPlayer.copy(beans = player.dbPlayer.beans + MatchConfigModule.matchEntryFee)

            rankService.syncPlayerRank(player.dbPlayer)
            playerService.postPlayerInfoSync(player)
        }

        playerService.postToClient(
            player,
            MatchCancelResp.newBuilder()
                .setCode(cancelResp.code)
                .setRemainBeans(player.dbPlayer.beans)
                .build(),
        )
    }

    /*
     功能：将匹配成功的玩家绑定到房间并向客户端推送对局信息。
     */
    fun applyMatchAssignment(
        actor: Actor<PlayerActorId, Player>,
        req: GameMatchSuccessAsk,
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
            MatchSuccessPush.newBuilder()
                .setRoomId(req.roomId)
                .setOpponentId(req.opponentId)
                .setOpponentName(req.opponentName)
                .setMyColor(req.myColor)
                .build(),
        )
    }
}
