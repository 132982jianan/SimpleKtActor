package game.game.rpc

import game.game.modules.player.actor.PlayerActor
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.account.AccountService
import game.game.modules.player.PlayerService
import game.rpc.proto.GameAuctionSellerPayoutAnswer
import game.rpc.proto.GameAuctionSellerPayoutAsk
import game.rpc.proto.GameBallMatchSuccessAnswer
import game.rpc.proto.GameBallMatchSuccessAsk
import game.rpc.proto.GameBallSettleAnswer
import game.rpc.proto.GameBallSettleAsk
import game.rpc.proto.GameBatchPushAnswer
import game.rpc.proto.GameBatchPushAsk
import game.rpc.proto.GameBroadcastAnswer
import game.rpc.proto.GameBroadcastAsk
import game.rpc.proto.GameDdzMatchSuccessAnswer
import game.rpc.proto.GameDdzMatchSuccessAsk
import game.rpc.proto.GameDdzSettleAnswer
import game.rpc.proto.GameDdzSettleAsk
import game.rpc.proto.GameFishRewardBatchAnswer
import game.rpc.proto.GameFishRewardBatchAsk
import game.rpc.proto.GameFishSeatLeaveSettleAnswer
import game.rpc.proto.GameFishSeatLeaveSettleAsk
import game.rpc.proto.GameGomokuMatchSuccessAnswer
import game.rpc.proto.GameGomokuMatchSuccessAsk
import game.rpc.proto.GameGomokuSettleAnswer
import game.rpc.proto.GameGomokuSettleAsk
import game.rpc.proto.GameGuildChangedAnswer
import game.rpc.proto.GameGuildChangedAsk
import game.rpc.proto.GameKickAccountAnswer
import game.rpc.proto.GameKickAccountAsk
import game.rpc.proto.GameMjMatchSuccessAnswer
import game.rpc.proto.GameMjMatchSuccessAsk
import game.rpc.proto.GameMjSettleAnswer
import game.rpc.proto.GameMjSettleAsk
import game.rpc.proto.GameMobaCustomLobbyLeftAnswer
import game.rpc.proto.GameMobaCustomLobbyLeftAsk
import game.rpc.proto.GameMobaInvitePushAnswer
import game.rpc.proto.GameMobaInvitePushAsk
import game.rpc.proto.GameMobaMatchSuccessAnswer
import game.rpc.proto.GameMobaMatchSuccessAsk
import game.rpc.proto.GameMobaSettleAnswer
import game.rpc.proto.GameMobaSettleAsk
import game.rpc.proto.GamePushPlayerAnswer
import game.rpc.proto.GamePushPlayerAsk
import game.rpc.proto.GameAdminGrantSlgItemsAnswer
import game.rpc.proto.GameAdminGrantSlgItemsAsk
import game.rpc.proto.GameRpcServiceGrpcKt
import game.rpc.proto.GameSlgBattleSettleAnswer
import game.rpc.proto.GameSlgBattleSettleAsk
import game.rpc.proto.GameSlgCityPlunderedAnswer
import game.rpc.proto.GameSlgCityPlunderedAsk
import game.rpc.proto.GameSlgGuildHelpAppliedAnswer
import game.rpc.proto.GameSlgGuildHelpAppliedAsk
import game.rpc.proto.GameSlgKvkForceReturnAnswer
import game.rpc.proto.GameSlgKvkForceReturnAsk
import game.rpc.proto.GameSlgTroopReturnAnswer
import game.rpc.proto.GameSlgTroopReturnAsk

/*
 功能：Game 节点 gRPC 服务端实现，经 SingletonFactory 零 Bean 转换直接透传 Protobuf 至 AccountService / PlayerService。
 */
class GameRpcImpl : GameRpcServiceGrpcKt.GameRpcServiceCoroutineImplBase(), IService {
    private val accountService: AccountService
        get() = SingletonFactory.getInst(AccountService::class.java)

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    /*
     功能：受理跨 Game 互踢旧账号占位请求，踢掉本节点上的旧账号连接。
     */
    override suspend fun kickAccount(request: GameKickAccountAsk): GameKickAccountAnswer {
        return accountService.callAccountActorKick(request)
    }

    /*
     功能：受理 Center 或 Room 向指定在线玩家推送客户端下行消息的请求。
     */
    override suspend fun pushToPlayer(request: GamePushPlayerAsk): GamePushPlayerAnswer {
        return playerService.postPlayerActorPush(request)
    }

    /*
     功能：受理向本 Game 节点全部在线玩家广播客户端下行消息的请求（如世界聊天）。
     */
    override suspend fun broadcastOnline(request: GameBroadcastAsk): GameBroadcastAnswer {
        return playerService.postAllPlayerActorBroadcast(request)
    }

    /*
     功能：受理 Room 聚合批量推送客户端下行消息的请求（用于捕鱼 20Hz 场景广播）。
     */
    override suspend fun batchPushClientMsg(request: GameBatchPushAsk): GameBatchPushAnswer {
        return playerService.postPlayerActorBatchPush(request)
    }

    /*
     功能：受理 Center 五子棋匹配成功通知，为在线玩家绑定五子棋对局房间并推送客户端。
     */
    override suspend fun notifyGomokuMatchSuccess(request: GameGomokuMatchSuccessAsk): GameGomokuMatchSuccessAnswer {
        return playerService.callPlayerActorGomokuMatchSuccess(request)
    }

    /*
     功能：受理 Room 五子棋对局终局结算通知（在线走 PlayerActor，离线走 GomokuService 兜底落库）。
     */
    override suspend fun notifyGomokuGameSettle(request: GameGomokuSettleAsk): GameGomokuSettleAnswer {
        return playerService.callPlayerActorOrOfflineGomokuGameSettle(request)
    }

    /*
     功能：受理 Center 玩家公会归属变更通知，同步更新在线 PlayerActor 或离线玩家文档。
     */
    override suspend fun notifyGuildChanged(request: GameGuildChangedAsk): GameGuildChangedAnswer {
        return playerService.postPlayerActorOrOfflineGuildChanged(request)
    }

    /*
     功能：受理 Center 拍卖成交卖家收益到账通知，为在线卖家自动入账豆子并推送提示。
     */
    override suspend fun notifyAuctionSellerPayout(request: GameAuctionSellerPayoutAsk): GameAuctionSellerPayoutAnswer {
        return playerService.callPlayerActorAuctionSellerPayout(request)
    }

    /*
     功能：受理 Center 斗地主匹配成功通知，为在线玩家绑定斗地主房间并推送客户端。
     */
    override suspend fun notifyDdzMatchSuccess(request: GameDdzMatchSuccessAsk): GameDdzMatchSuccessAnswer {
        return playerService.callPlayerActorDdzMatchSuccess(request)
    }

    /*
     功能：受理 Room 斗地主终局两阶段结算通知（在线走 PlayerActor，离线走兜底落库）。
     */
    override suspend fun notifyDdzGameSettle(request: GameDdzSettleAsk): GameDdzSettleAnswer {
        return playerService.callPlayerActorOrOfflineDdzGameSettle(request)
    }

    /*
     功能：受理 Center 经典麻将匹配成功通知，为在线玩家绑定麻将房间并推送客户端。
     */
    override suspend fun notifyMjMatchSuccess(request: GameMjMatchSuccessAsk): GameMjMatchSuccessAnswer {
        return playerService.callPlayerActorMjMatchSuccess(request)
    }

    /*
     功能：受理 Room 经典麻将终局两阶段结算通知（在线走 PlayerActor，离线走兜底落库）。
     */
    override suspend fun notifyMjGameSettle(request: GameMjSettleAsk): GameMjSettleAnswer {
        return playerService.callPlayerActorOrOfflineMjGameSettle(request)
    }

    /*
     功能：受理 Room 捕鱼周期批量收益回写通知（在线走 PlayerActor，离线走兜底落库）。
     */
    override suspend fun notifyFishRewardBatch(request: GameFishRewardBatchAsk): GameFishRewardBatchAnswer {
        return playerService.callPlayerActorOrOfflineFishRewardBatch(request)
    }

    /*
     功能：受理 Room 捕鱼离座退弹与收益结清通知（在线走 PlayerActor，离线走兜底落库）。
     */
    override suspend fun notifyFishSeatLeaveSettle(request: GameFishSeatLeaveSettleAsk): GameFishSeatLeaveSettleAnswer {
        return playerService.callPlayerActorOrOfflineFishSeatLeaveSettle(request)
    }

    /*
     功能：受理 Center 英雄峡谷匹配/人机/约战开局通知，为在线玩家绑定 MOBA 房间并推送客户端。
     */
    override suspend fun notifyMobaMatchSuccess(request: GameMobaMatchSuccessAsk): GameMobaMatchSuccessAnswer {
        return playerService.callPlayerActorMobaMatchSuccess(request)
    }

    /*
     功能：受理 Room 英雄峡谷终局结算通知（在线走 PlayerActor，离线走 MobaService 兜底落库）。
     */
    override suspend fun notifyMobaGameSettle(request: GameMobaSettleAsk): GameMobaSettleAnswer {
        return playerService.callPlayerActorOrOfflineMobaGameSettle(request)
    }

    /*
     功能：受理 Center 向在线好友推送 5v5 好友约战邀请弹窗通知。
     */
    override suspend fun pushMobaCustomInvite(request: GameMobaInvitePushAsk): GameMobaInvitePushAnswer {
        return playerService.postPlayerActorMobaCustomInvite(request)
    }

    /*
     功能：受理 Center 通知玩家离开或被请出好友约战备战厅，清理本地约战态。
     */
    override suspend fun notifyMobaCustomLobbyLeft(request: GameMobaCustomLobbyLeftAsk): GameMobaCustomLobbyLeftAnswer {
        return playerService.postPlayerActorMobaCustomLobbyLeft(request)
    }

    /*
     功能：受理 Center 球球大作战匹配成功通知并绑定房间。
     */
    override suspend fun notifyBallMatchSuccess(request: GameBallMatchSuccessAsk): GameBallMatchSuccessAnswer {
        return playerService.callPlayerActorBallMatchSuccess(request)
    }

    /*
     功能：受理 Room 球球大作战终局结算通知（在线走 PlayerActor，不在线返回 online=false 交由 Room 邮寄补发）。
     */
    override suspend fun notifyBallGameSettle(request: GameBallSettleAsk): GameBallSettleAnswer {
        return playerService.callPlayerActorBallGameSettle(request)
    }

    /*
     功能：受理 SLG 部队凯旋归城回写通知（在线走 PlayerActor，离线直接安全落库兜底）。
     */
    override suspend fun notifySlgTroopReturn(request: GameSlgTroopReturnAsk): GameSlgTroopReturnAnswer {
        return playerService.callPlayerActorOrOfflineSlgTroopReturn(request)
    }

    /*
     功能：受理 SLG 实时战斗结算通知（在线走 PlayerActor，离线直接安全落库兜底）。
     */
    override suspend fun notifySlgBattleSettle(request: GameSlgBattleSettleAsk): GameSlgBattleSettleAnswer {
        return playerService.callPlayerActorOrOfflineSlgBattleSettle(request)
    }

    /*
     功能：受理 SLG 主城被敌军攻破掠夺与城墙燃烧同步通知。
     */
    override suspend fun notifySlgCityPlundered(request: GameSlgCityPlunderedAsk): GameSlgCityPlunderedAnswer {
        return playerService.callPlayerActorSlgCityPlundered(request)
    }

    /*
     功能：受理 Center 盟友帮助减时生效通知。
     */
    override suspend fun notifySlgGuildHelpApplied(request: GameSlgGuildHelpAppliedAsk): GameSlgGuildHelpAppliedAnswer {
        return playerService.callPlayerActorSlgGuildHelpApplied(request)
    }

    /*
     功能：受理 Center 跨服 KvK 结算期强制返乡通知。
     */
    override suspend fun notifySlgKvkForceReturn(request: GameSlgKvkForceReturnAsk): GameSlgKvkForceReturnAnswer {
        return playerService.callPlayerActorSlgKvkForceReturn(request)
    }

    /*
     功能：受理 Insight 运维向在线玩家发放 SLG 资源或道具请求。
     */
    override suspend fun adminGrantSlgItems(request: GameAdminGrantSlgItemsAsk): GameAdminGrantSlgItemsAnswer {
        return playerService.callPlayerActorAdminGrantSlgItems(request)
    }
}
