package game.game.modules.actorHandler

import game.common.actor.Actor
import game.game.modules.account.actor.AccountActor
import game.game.modules.player.actor.PlayerActor
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.game.modules.auction.AuctionService
import game.game.modules.ball.BallService
import game.game.modules.ddz.DdzService
import game.game.modules.fish.FishService
import game.game.modules.gomoku.GomokuService
import game.game.modules.guild.GuildService
import game.game.modules.mj.MjService
import game.game.modules.moba.MobaService
import game.game.modules.slg.SlgService
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActorId
import game.game.modules.player.actor.PlayerActorState
import game.rpc.proto.GameAuctionSellerPayoutAnswer
import game.rpc.proto.GameAuctionSellerPayoutAsk
import game.rpc.proto.GameBallMatchSuccessAnswer
import game.rpc.proto.GameBallMatchSuccessAsk
import game.rpc.proto.GameBallSettleAnswer
import game.rpc.proto.GameBallSettleAsk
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
import game.rpc.proto.PlayerCheckDayAnswer
import game.rpc.proto.PlayerCheckDayAsk
import game.rpc.proto.PlayerClientMsgAnswer
import game.rpc.proto.PlayerClientMsgAsk
import game.rpc.proto.PlayerHeartbeatAnswer
import game.rpc.proto.PlayerHeartbeatAsk
import game.rpc.proto.PlayerLoginAnswer
import game.rpc.proto.PlayerLoginAsk
import game.rpc.proto.PlayerLogoutAnswer
import game.rpc.proto.PlayerLogoutAsk
import game.rpc.proto.PlayerSaveProfileAnswer
import game.rpc.proto.PlayerSaveProfileAsk

/*
 功能：PlayerActor 的消息注册入口。
 */
class PlayerActorHandler : IActorHandler {
    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private val gomokuService: GomokuService
        get() = SingletonFactory.getInst(GomokuService::class.java)

    private val guildService: GuildService
        get() = SingletonFactory.getInst(GuildService::class.java)

    private val auctionService: AuctionService
        get() = SingletonFactory.getInst(AuctionService::class.java)

    private val ddzService: DdzService
        get() = SingletonFactory.getInst(DdzService::class.java)

    private val mjService: MjService
        get() = SingletonFactory.getInst(MjService::class.java)

    private val fishService: FishService
        get() = SingletonFactory.getInst(FishService::class.java)

    private val mobaService: MobaService
        get() = SingletonFactory.getInst(MobaService::class.java)

    private val ballService: BallService
        get() = SingletonFactory.getInst(BallService::class.java)

    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<PlayerActorId, PlayerActorState> {

            /*******************玩家请求*******************/

            //功能：（Game.AccountActor -> Game.PlayerActor）角色登录时加载或创建玩家档案，绑定会话并检查是否需要恢复未结束对局。
            protoRequestSpawn<PlayerLoginAsk, PlayerLoginAnswer> { actor, spawning ->
                playerService.handlePlayerLogin(actor, this, spawning)
                PlayerLoginAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Game.SessionActor / Game.AccountActor -> Game.PlayerActor）按消息号处理领豆、匹配、排行等请求，或转交相应的房间及社交服务。
            protoRequest<PlayerClientMsgAsk, PlayerClientMsgAnswer> { actor ->
                playerService.dispatchPlayerRequest(actor, this)
                PlayerClientMsgAnswer.newBuilder().setOk(true).build()
            }

            /*******************非玩家请求*******************/

            //功能：（Game.PlayerDailyResetManager -> Game.PlayerActor）检查自然零点或 GM 调时后的玩家业务日。
            protoRequest<PlayerCheckDayAsk, PlayerCheckDayAnswer> { actor ->
                if (actor.hasState()) {
                    playerService.checkPlayerDay(actor.state.player)
                }
                PlayerCheckDayAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Game.SessionActor / Game.AccountActor -> Game.PlayerActor）转发客户端心跳，在玩家邮箱内驱动分钟级心跳检测。
            protoRequest<PlayerHeartbeatAsk, PlayerHeartbeatAnswer> { actor ->
                if (actor.hasState()) {
                    playerService.handlePlayerHeartbeat(actor.state.player)
                }
                PlayerHeartbeatAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Game.PlayerSaveManager -> Game.PlayerActor）在玩家邮箱内保存自上次成功存盘以来的档案变更。
            protoRequest<PlayerSaveProfileAsk, PlayerSaveProfileAnswer> { actor ->
                playerService.saveChangedProfile(actor.state.player)
                PlayerSaveProfileAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Game.AccountActor -> Game.PlayerActor）同步玩家离线状态，通知相关节点并结束 PlayerActor。
            protoRequest<PlayerLogoutAsk, PlayerLogoutAnswer> { actor ->
                playerService.saveAndLogoutPlayer(actor)
                PlayerLogoutAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Center.ChatActor、Center.FriendActor、Center.GuildActor 或 Room 各玩法 Actor -> Game.PlayerActor）通过玩家绑定的本地会话向客户端转发指定消息。
            protoRequest<GamePushPlayerAsk, GamePushPlayerAnswer> { actor ->
                if (actor.hasState()) {
                    playerService.postBytesToClient(actor.state.player, msgId, body)
                }
                GamePushPlayerAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Center.GomokuMatchActor -> Game.PlayerActor）为在线玩家绑定匹配成功的五子棋房间并通知客户端。
            protoRequest<GameGomokuMatchSuccessAsk, GameGomokuMatchSuccessAnswer> { actor ->
                gomokuService.applyGomokuMatchAssignment(actor, this)
                GameGomokuMatchSuccessAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Room.GomokuRoomActor -> Game.PlayerActor）更新在线玩家的豆子、积分和五子棋战绩，并同步结算结果。
            protoRequest<GameGomokuSettleAsk, GameGomokuSettleAnswer> { actor ->
                gomokuService.applyOnlineGomokuSettlement(actor, this)
            }

            //功能：（Center.GuildManagerActor -> Game.PlayerActor）更新玩家档案中的公会归属并同步给客户端。
            protoRequest<GameGuildChangedAsk, GameGuildChangedAnswer> { actor ->
                guildService.syncPlayerGuild(actor, this)
                GameGuildChangedAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Center.AuctionActorManager -> Game.PlayerActor）为在线卖家自动入账拍卖成交豆子收益、刷新任务与榜单并推送提示。
            protoRequest<GameAuctionSellerPayoutAsk, GameAuctionSellerPayoutAnswer> { actor ->
                auctionService.handleAuctionSellerPayout(actor, this)
            }

            //功能：（Center.DdzMatchActor -> Game.PlayerActor）为在线玩家绑定匹配成功的斗地主房间并通知客户端。
            protoRequest<GameDdzMatchSuccessAsk, GameDdzMatchSuccessAnswer> { actor ->
                ddzService.applyDdzMatchAssignment(actor, this)
                GameDdzMatchSuccessAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Room.DdzRoomActor -> Game.PlayerActor）执行斗地主两阶段结算，更新豆子、积分、斗地主战绩并触发任务事件。
            protoRequest<GameDdzSettleAsk, GameDdzSettleAnswer> { actor ->
                ddzService.applyOnlineDdzSettlement(actor, this)
            }

            //功能：（Center.MjMatchActor -> Game.PlayerActor）为在线玩家绑定匹配成功的麻将房间并通知客户端。
            protoRequest<GameMjMatchSuccessAsk, GameMjMatchSuccessAnswer> { actor ->
                mjService.applyMjMatchAssignment(actor, this)
                GameMjMatchSuccessAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Room.MjRoomActor -> Game.PlayerActor）执行麻将两阶段结算，更新豆子、积分、麻将战绩并触发任务事件。
            protoRequest<GameMjSettleAsk, GameMjSettleAnswer> { actor ->
                mjService.applyOnlineMjSettlement(actor, this)
            }

            //功能：（Room.FishSceneActor -> Game.PlayerActor）批量入账捕鱼豆子收益与战绩，刷新豆子榜并推进捕鱼任务。
            protoRequest<GameFishRewardBatchAsk, GameFishRewardBatchAnswer> { actor ->
                fishService.applyOnlineFishRewardBatch(actor, this)
            }

            //功能：（Room.FishSceneActor -> Game.PlayerActor）执行捕鱼挂机、断线超时或停服离座退弹结清并下发战报。
            protoRequest<GameFishSeatLeaveSettleAsk, GameFishSeatLeaveSettleAnswer> { actor ->
                fishService.applyOnlineFishSeatLeaveSettle(actor, this)
            }

            //功能：（Center.MobaMatchActor / Center.MobaRoomMgrActor -> Game.PlayerActor）绑定英雄峡谷对局房间并通知客户端。
            protoRequest<GameMobaMatchSuccessAsk, GameMobaMatchSuccessAnswer> { actor ->
                mobaService.applyMobaMatchAssignment(actor, this)
                GameMobaMatchSuccessAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Room.MobaRoomActor -> Game.PlayerActor）执行英雄峡谷终局结算，更新豆子、积分、战绩与任务。
            protoRequest<GameMobaSettleAsk, GameMobaSettleAnswer> { actor ->
                mobaService.applyOnlineMobaSettlement(actor, this)
            }

            //功能：（Center.MobaRoomMgrActor -> Game.PlayerActor）向在线好友推送 5v5 约战邀请弹窗。
            protoRequest<GameMobaInvitePushAsk, GameMobaInvitePushAnswer> { actor ->
                mobaService.applyCustomInvitePush(actor, this)
                GameMobaInvitePushAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Center.MobaRoomMgrActor -> Game.PlayerActor）通知玩家被请出或约战房解散，清空本地约战状态。
            protoRequest<GameMobaCustomLobbyLeftAsk, GameMobaCustomLobbyLeftAnswer> { actor ->
                mobaService.applyCustomLobbyLeft(actor, this)
                GameMobaCustomLobbyLeftAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Center.BallMatchActor -> Game.PlayerActor）为在线玩家绑定球球大作战房间并推送开局通知。
            protoRequest<GameBallMatchSuccessAsk, GameBallMatchSuccessAnswer> { actor ->
                ballService.applyBallMatchAssignment(actor, this)
                GameBallMatchSuccessAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Room.BallRoomActor -> Game.PlayerActor）执行球球大作战在线终局结算或异常停服退费。
            protoRequest<GameBallSettleAsk, GameBallSettleAnswer> { actor ->
                ballService.applyOnlineBallSettlement(actor, this)
            }

            //功能：（Slg.SlgRegionActor -> Game.PlayerActor）SLG 部队凯旋归城，返还剩余兵力、释放英雄并入账采集资源与掉落。
            protoRequest<GameSlgTroopReturnAsk, GameSlgTroopReturnAnswer> { actor ->
                slgService.applyOnlineTroopReturn(actor, this)
            }

            //功能：（Slg.SlgBattleActor -> Game.PlayerActor）SLG 实时战斗结算，将重伤兵按医院容量入库并累计击杀与经验。
            protoRequest<GameSlgBattleSettleAsk, GameSlgBattleSettleAnswer> { actor ->
                slgService.applyOnlineBattleSettle(actor, this)
            }

            //功能：（Slg.SlgBattleActor -> Game.PlayerActor）SLG 主城被敌军攻破掠夺非保护资源并同步城墙耐久与燃烧状态。
            protoRequest<GameSlgCityPlunderedAsk, GameSlgCityPlunderedAnswer> { actor ->
                slgService.applyCityPlundered(actor, this)
            }

            //功能：（Center.GuildActor -> Game.PlayerActor）SLG 盟友帮助点击生效，缩短指定内城队列剩余时间。
            protoRequest<GameSlgGuildHelpAppliedAsk, GameSlgGuildHelpAppliedAnswer> { actor ->
                slgService.applyGuildHelp(actor, this)
            }

            //功能：（Center.SlgKvkSupervisorActor -> Game.PlayerActor）SLG 跨服 KvK 结算期强制返乡恢复本服主城状态。
            protoRequest<GameSlgKvkForceReturnAsk, GameSlgKvkForceReturnAnswer> { actor ->
                slgService.applyKvkForceReturn(actor, this)
            }

            //功能：（Insight.SlgGmGrantController -> Game.PlayerActor）运维向在线玩家直接发放 SLG 资源或道具。
            protoRequest<GameAdminGrantSlgItemsAsk, GameAdminGrantSlgItemsAnswer> { actor ->
                slgService.applyAdminGrantItems(actor, this)
            }
        }
    }
}
