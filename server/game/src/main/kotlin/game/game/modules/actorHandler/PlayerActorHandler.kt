package game.game.modules.actorHandler

import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.game.modules.auction.AuctionService
import game.game.modules.ddz.DdzService
import game.game.modules.fish.FishService
import game.game.modules.guild.GuildService
import game.game.modules.match.MatchService
import game.game.modules.mj.MjService
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.game.modules.player.model.PlayerActorId
import game.game.modules.room.RoomService
import game.rpc.proto.ActorAnswer
import game.rpc.proto.GameAuctionSellerPayoutAnswer
import game.rpc.proto.GameAuctionSellerPayoutAsk
import game.rpc.proto.GameDdzMatchSuccessAnswer
import game.rpc.proto.GameDdzMatchSuccessAsk
import game.rpc.proto.GameDdzSettleAnswer
import game.rpc.proto.GameDdzSettleAsk
import game.rpc.proto.GameFishRewardBatchAnswer
import game.rpc.proto.GameFishRewardBatchAsk
import game.rpc.proto.GameFishSeatLeaveSettleAnswer
import game.rpc.proto.GameFishSeatLeaveSettleAsk
import game.rpc.proto.GameGuildChangedAnswer
import game.rpc.proto.GameGuildChangedAsk
import game.rpc.proto.GameMatchSuccessAnswer
import game.rpc.proto.GameMatchSuccessAsk
import game.rpc.proto.GameMjMatchSuccessAnswer
import game.rpc.proto.GameMjMatchSuccessAsk
import game.rpc.proto.GameMjSettleAnswer
import game.rpc.proto.GameMjSettleAsk
import game.rpc.proto.GamePushPlayerAnswer
import game.rpc.proto.GamePushPlayerAsk
import game.rpc.proto.GameSettleAnswer
import game.rpc.proto.GameSettleAsk
import game.rpc.proto.PlayerCheckDayAsk
import game.rpc.proto.PlayerClientMsgAsk
import game.rpc.proto.PlayerHeartbeatAsk
import game.rpc.proto.PlayerLoginAsk
import game.rpc.proto.PlayerLogoutAsk
import game.rpc.proto.PlayerSaveProfileAsk

/*
 功能：PlayerActor 的消息注册入口。
 */
class PlayerActorHandler : IActorHandler {
    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private val roomService: RoomService
        get() = SingletonFactory.getInst(RoomService::class.java)

    private val matchService: MatchService
        get() = SingletonFactory.getInst(MatchService::class.java)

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

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<PlayerActorId, Player> {

            /*******************玩家请求*******************/

            //功能：（账号 Actor 转发角色登录）加载或创建玩家档案，绑定会话并检查是否需要恢复未结束对局。
            protoRequestSpawn<PlayerLoginAsk, ActorAnswer> { actor, spawning ->
                playerService.handlePlayerLogin(actor, this, spawning)
                ActorAnswer.newBuilder().setOk(true).build()
            }

            //功能：（账号 Actor 转发）按消息号处理领豆、匹配、排行等请求，或转交相应的房间及社交服务。
            protoRequest<PlayerClientMsgAsk, ActorAnswer> { actor ->
                playerService.dispatchPlayerRequest(actor, this)
                ActorAnswer.newBuilder().setOk(true).build()
            }

            /*******************非玩家请求*******************/

            //功能：（Game.PlayerDailyResetManager -> Game.PlayerActor）检查自然零点或 GM 调时后的玩家业务日。
            protoRequest<PlayerCheckDayAsk, ActorAnswer> { actor ->
                if (actor.hasState()) {
                    playerService.checkPlayerDay(actor.state)
                }
                ActorAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Game.AccountActor -> Game.PlayerActor）转发客户端心跳，在玩家邮箱内驱动分钟级心跳检测。
            protoRequest<PlayerHeartbeatAsk, ActorAnswer> { actor ->
                if (actor.hasState()) {
                    playerService.handlePlayerHeartbeat(actor.state)
                }
                ActorAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Game.PlayerSaveManager -> Game.PlayerActor）在玩家邮箱内保存自上次成功存盘以来的档案变更。
            protoRequest<PlayerSaveProfileAsk, ActorAnswer> { actor ->
                playerService.saveChangedProfile(actor.state)
                ActorAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Game.AccountActor -> Game.PlayerActor）同步玩家离线状态，通知相关节点并结束 PlayerActor。
            protoRequest<PlayerLogoutAsk, ActorAnswer> { actor ->
                playerService.saveAndLogoutPlayer(actor)
                ActorAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Center.ChatActor、Center.FriendActor、Center.GuildActor 或 Room.RoomActor -> Game.PlayerActor）通过玩家绑定的本地会话向客户端转发指定消息。
            protoRequest<GamePushPlayerAsk, GamePushPlayerAnswer> { actor ->
                if (actor.hasState()) {
                    playerService.postBytesToClient(actor.state, msgId, body)
                }
                GamePushPlayerAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Center.MatchActor -> Game.PlayerActor）为在线玩家绑定匹配成功的房间并通知客户端。
            protoRequest<GameMatchSuccessAsk, GameMatchSuccessAnswer> { actor ->
                matchService.applyMatchAssignment(actor, this)
                GameMatchSuccessAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Room.RoomActor -> Game.PlayerActor）更新在线玩家的豆子、积分和战绩，并同步结算结果。
            protoRequest<GameSettleAsk, GameSettleAnswer> { actor ->
                roomService.applyGameSettlement(actor, this)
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
        }
    }
}
