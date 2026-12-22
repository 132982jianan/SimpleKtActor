package game.center.rpc

import game.center.modules.guild.actor.GuildManagerActor
import game.center.modules.auction.AuctionService
import game.center.modules.ballmatch.BallMatchService
import game.center.modules.ballroommgr.BallRoomRouteService
import game.center.modules.chat.ChatService
import game.center.modules.ddzmatch.DdzMatchService
import game.center.modules.ddzroommgr.DdzRoomRouteService
import game.center.modules.fishroommgr.FishRoomRouteService
import game.center.modules.friend.FriendService
import game.center.modules.gomokumatch.GomokuMatchService
import game.center.modules.gomokuroommgr.GomokuRoomRouteService
import game.center.modules.guild.GuildService
import game.center.modules.mail.MailService
import game.center.modules.mjmatch.MjMatchService
import game.center.modules.mjroommgr.MjRoomRouteService
import game.center.modules.mobamatch.MobaMatchService
import game.center.modules.mobaroommgr.MobaRoomRouteService
import game.center.modules.player.CenterPlayerService
import game.center.modules.slgkvk.SlgKvkService
import game.center.modules.slgroute.SlgMapRouteService
import game.common.nacos.NodeId
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.GameType
import game.rpc.proto.BallRoomMgrQueryPlayerAsk
import game.rpc.proto.CenterAuctionBuyAnswer
import game.rpc.proto.CenterBallMatchCancelAnswer
import game.rpc.proto.CenterBallMatchCancelAsk
import game.rpc.proto.CenterBallMatchStartAnswer
import game.rpc.proto.CenterBallMatchStartAsk
import game.rpc.proto.CenterBallPlayerLeftRoomAnswer
import game.rpc.proto.CenterBallPlayerLeftRoomAsk
import game.rpc.proto.CenterBallRoomFinishedAnswer
import game.rpc.proto.CenterBallRoomFinishedAsk
import game.rpc.proto.CenterBallTierStatsAnswer
import game.rpc.proto.CenterBallTierStatsAsk
import game.rpc.proto.CenterAuctionBuyAsk
import game.rpc.proto.CenterAuctionCancelAnswer
import game.rpc.proto.CenterAuctionCancelAsk
import game.rpc.proto.CenterAuctionClaimPendingAnswer
import game.rpc.proto.CenterAuctionClaimPendingAsk
import game.rpc.proto.CenterAuctionConfirmPendingAnswer
import game.rpc.proto.CenterAuctionConfirmPendingAsk
import game.rpc.proto.CenterAuctionCreateAnswer
import game.rpc.proto.CenterAuctionCreateAsk
import game.rpc.proto.CenterSlgGuildHelpOpAnswer
import game.rpc.proto.CenterSlgGuildHelpOpAsk
import game.rpc.proto.CenterSlgGuildTechDonateAnswer
import game.rpc.proto.CenterSlgGuildTechDonateAsk
import game.rpc.proto.CenterSlgKvkAdminAdvanceAnswer
import game.rpc.proto.CenterSlgKvkAdminAdvanceAsk
import game.rpc.proto.CenterSlgKvkGetInfoAnswer
import game.rpc.proto.CenterSlgKvkGetInfoAsk
import game.rpc.proto.CenterSlgKvkReportScoreAnswer
import game.rpc.proto.CenterSlgKvkReportScoreAsk
import game.rpc.proto.CenterSlgMigrateSyncAnswer
import game.rpc.proto.CenterSlgMigrateSyncAsk
import game.rpc.proto.CenterSlgRegisterMapNodeAnswer
import game.rpc.proto.CenterSlgRegisterMapNodeAsk
import game.rpc.proto.CenterSlgResolveMapNodeAnswer
import game.rpc.proto.CenterSlgResolveMapNodeAsk
import game.rpc.proto.CenterAuctionListAnswer
import game.rpc.proto.CenterAuctionListAsk
import game.rpc.proto.CenterCancelDdzMatchAnswer
import game.rpc.proto.CenterCancelDdzMatchAsk
import game.rpc.proto.CenterCancelGomokuMatchAnswer
import game.rpc.proto.CenterCancelGomokuMatchAsk
import game.rpc.proto.CenterCancelMjMatchAnswer
import game.rpc.proto.CenterCancelMjMatchAsk
import game.rpc.proto.CenterChatHistoryAnswer
import game.rpc.proto.CenterChatHistoryAsk
import game.rpc.proto.CenterChatSendAnswer
import game.rpc.proto.CenterChatSendAsk
import game.rpc.proto.CenterDdzQueueStatsAnswer
import game.rpc.proto.CenterDdzQueueStatsAsk
import game.rpc.proto.CenterDdzRoomFinishedAnswer
import game.rpc.proto.CenterDdzRoomFinishedAsk
import game.rpc.proto.CenterEnterFishRoomAnswer
import game.rpc.proto.CenterEnterFishRoomAsk
import game.rpc.proto.CenterFishRoomClosedAnswer
import game.rpc.proto.CenterFishRoomClosedAsk
import game.rpc.proto.CenterFishRoomListAnswer
import game.rpc.proto.CenterFishRoomListAsk
import game.rpc.proto.CenterFishTierStatsAnswer
import game.rpc.proto.CenterFishTierStatsAsk
import game.rpc.proto.CenterFriendApplyAnswer
import game.rpc.proto.CenterFriendApplyAsk
import game.rpc.proto.CenterFriendApplyListAnswer
import game.rpc.proto.CenterFriendApplyListAsk
import game.rpc.proto.CenterFriendClaimGiftAnswer
import game.rpc.proto.CenterFriendClaimGiftAsk
import game.rpc.proto.CenterFriendDeleteAnswer
import game.rpc.proto.CenterFriendDeleteAsk
import game.rpc.proto.CenterFriendHandleApplyAnswer
import game.rpc.proto.CenterFriendHandleApplyAsk
import game.rpc.proto.CenterFriendListAnswer
import game.rpc.proto.CenterFriendListAsk
import game.rpc.proto.CenterFriendOneKeyClaimAnswer
import game.rpc.proto.CenterFriendOneKeyClaimAsk
import game.rpc.proto.CenterFriendOneKeySendAnswer
import game.rpc.proto.CenterFriendOneKeySendAsk
import game.rpc.proto.CenterFriendRecommendAnswer
import game.rpc.proto.CenterFriendRecommendAsk
import game.rpc.proto.CenterFriendSearchAnswer
import game.rpc.proto.CenterFriendSearchAsk
import game.rpc.proto.CenterFriendSendGiftAnswer
import game.rpc.proto.CenterFriendSendGiftAsk
import game.rpc.proto.CenterGuildApplyAnswer
import game.rpc.proto.CenterGuildApplyAsk
import game.rpc.proto.CenterGuildChatHistoryAnswer
import game.rpc.proto.CenterGuildChatHistoryAsk
import game.rpc.proto.CenterGuildChatSendAnswer
import game.rpc.proto.CenterGuildChatSendAsk
import game.rpc.proto.CenterGuildCreateAnswer
import game.rpc.proto.CenterGuildCreateAsk
import game.rpc.proto.CenterGuildDisbandAnswer
import game.rpc.proto.CenterGuildDisbandAsk
import game.rpc.proto.CenterGuildHandleApplyAnswer
import game.rpc.proto.CenterGuildHandleApplyAsk
import game.rpc.proto.CenterGuildInfoAnswer
import game.rpc.proto.CenterGuildInfoAsk
import game.rpc.proto.CenterGuildKickAnswer
import game.rpc.proto.CenterGuildKickAsk
import game.rpc.proto.CenterGuildLeaveAnswer
import game.rpc.proto.CenterGuildLeaveAsk
import game.rpc.proto.CenterGuildListAnswer
import game.rpc.proto.CenterGuildListAsk
import game.rpc.proto.CenterGuildSetRoleAnswer
import game.rpc.proto.CenterGuildSetRoleAsk
import game.rpc.proto.CenterGuildTransferAnswer
import game.rpc.proto.CenterGuildTransferAsk
import game.rpc.proto.CenterGuildUpdateNoticeAnswer
import game.rpc.proto.CenterGuildUpdateNoticeAsk
import game.rpc.proto.CenterGuildUpdateSettingAnswer
import game.rpc.proto.CenterGuildUpdateSettingAsk
import game.rpc.proto.CenterJoinDdzMatchAnswer
import game.rpc.proto.CenterJoinDdzMatchAsk
import game.rpc.proto.CenterJoinGomokuMatchAnswer
import game.rpc.proto.CenterJoinGomokuMatchAsk
import game.rpc.proto.CenterJoinMjMatchAnswer
import game.rpc.proto.CenterJoinMjMatchAsk
import game.rpc.proto.CenterMailClaimAnswer
import game.rpc.proto.CenterMailClaimAsk
import game.rpc.proto.CenterMailCleanExpiredAnswer
import game.rpc.proto.CenterMailCleanExpiredAsk
import game.rpc.proto.CenterMailDeleteAnswer
import game.rpc.proto.CenterMailDeleteAsk
import game.rpc.proto.CenterMailDeleteGlobalAnswer
import game.rpc.proto.CenterMailDeleteGlobalAsk
import game.rpc.proto.CenterMailListAnswer
import game.rpc.proto.CenterMailListAsk
import game.rpc.proto.CenterMailListGlobalAnswer
import game.rpc.proto.CenterMailListGlobalAsk
import game.rpc.proto.CenterMailLockAnswer
import game.rpc.proto.CenterMailLockAsk
import game.rpc.proto.CenterMailMarkAnswer
import game.rpc.proto.CenterMailMarkAsk
import game.rpc.proto.CenterMailReadAnswer
import game.rpc.proto.CenterMailReadAsk
import game.rpc.proto.CenterMailSendGlobalAnswer
import game.rpc.proto.CenterMailSendGlobalAsk
import game.rpc.proto.CenterMailSendPlayerAnswer
import game.rpc.proto.CenterMailSendPlayerAsk
import game.rpc.proto.CenterMailSummaryAnswer
import game.rpc.proto.CenterMailSummaryAsk
import game.rpc.proto.CenterMjQueueStatsAnswer
import game.rpc.proto.CenterMjQueueStatsAsk
import game.rpc.proto.CenterMjRoomFinishedAnswer
import game.rpc.proto.CenterMjRoomFinishedAsk
import game.rpc.proto.CenterMobaCustomChatHistoryAnswer
import game.rpc.proto.CenterMobaCustomChatHistoryAsk
import game.rpc.proto.CenterMobaCustomChatSendAnswer
import game.rpc.proto.CenterMobaCustomChatSendAsk
import game.rpc.proto.CenterMobaCustomCreateAnswer
import game.rpc.proto.CenterMobaCustomCreateAsk
import game.rpc.proto.CenterMobaCustomInviteAnswer
import game.rpc.proto.CenterMobaCustomInviteAsk
import game.rpc.proto.CenterMobaCustomJoinAnswer
import game.rpc.proto.CenterMobaCustomJoinAsk
import game.rpc.proto.CenterMobaCustomLeaveAnswer
import game.rpc.proto.CenterMobaCustomLeaveAsk
import game.rpc.proto.CenterMobaCustomSettingAnswer
import game.rpc.proto.CenterMobaCustomSettingAsk
import game.rpc.proto.CenterMobaCustomStartAnswer
import game.rpc.proto.CenterMobaCustomStartAsk
import game.rpc.proto.CenterMobaCustomSwitchSeatAnswer
import game.rpc.proto.CenterMobaCustomSwitchSeatAsk
import game.rpc.proto.CenterMobaMatchCancelAnswer
import game.rpc.proto.CenterMobaMatchCancelAsk
import game.rpc.proto.CenterMobaMatchStartAnswer
import game.rpc.proto.CenterMobaMatchStartAsk
import game.rpc.proto.CenterMobaModeStatsAnswer
import game.rpc.proto.CenterMobaModeStatsAsk
import game.rpc.proto.CenterMobaRoomFinishedAnswer
import game.rpc.proto.CenterMobaRoomFinishedAsk
import game.rpc.proto.CenterMobaStartBotAnswer
import game.rpc.proto.CenterMobaStartBotAsk
import game.rpc.proto.CenterPlayerOfflineAnswer
import game.rpc.proto.CenterPlayerOfflineAsk
import game.rpc.proto.CenterPlayerOnlineAnswer
import game.rpc.proto.CenterPlayerOnlineAsk
import game.rpc.proto.CenterGomokuRoomFinishedAnswer
import game.rpc.proto.CenterGomokuRoomFinishedAsk
import game.rpc.proto.CenterRpcServiceGrpcKt
import game.rpc.proto.CenterSyncFishRoomStatsAnswer
import game.rpc.proto.CenterSyncFishRoomStatsAsk
import game.rpc.proto.CenterUpdateBriefAnswer
import game.rpc.proto.CenterUpdateBriefAsk
import game.rpc.proto.DdzRoomMgrQueryPlayerAsk
import game.rpc.proto.FishRoomMgrQueryPlayerAsk
import game.rpc.proto.GomokuRoomMgrQueryPlayerAsk
import game.rpc.proto.MjRoomMgrQueryPlayerAsk
import game.rpc.proto.MobaRoomMgrQueryPlayerAsk

/*
 功能：Center 节点 gRPC 服务端实现，经 SingletonFactory 零 Bean 转换直接委托给各领域唯一 XxxService。
 */
class CenterRpcImpl : CenterRpcServiceGrpcKt.CenterRpcServiceCoroutineImplBase(), IService {
    private val centerPlayerService: CenterPlayerService
        get() = SingletonFactory.getInst(CenterPlayerService::class.java)

    private val gomokuRoomRouteService: GomokuRoomRouteService
        get() = SingletonFactory.getInst(GomokuRoomRouteService::class.java)

    private val gomokuMatchService: GomokuMatchService
        get() = SingletonFactory.getInst(GomokuMatchService::class.java)

    private val chatService: ChatService
        get() = SingletonFactory.getInst(ChatService::class.java)

    private val friendService: FriendService
        get() = SingletonFactory.getInst(FriendService::class.java)

    private val guildService: GuildService
        get() = SingletonFactory.getInst(GuildService::class.java)

    private val auctionService: AuctionService
        get() = SingletonFactory.getInst(AuctionService::class.java)

    private val ddzMatchService: DdzMatchService
        get() = SingletonFactory.getInst(DdzMatchService::class.java)

    private val ddzRoomRouteService: DdzRoomRouteService
        get() = SingletonFactory.getInst(DdzRoomRouteService::class.java)

    private val mjMatchService: MjMatchService
        get() = SingletonFactory.getInst(MjMatchService::class.java)

    private val mjRoomRouteService: MjRoomRouteService
        get() = SingletonFactory.getInst(MjRoomRouteService::class.java)

    private val fishRoomRouteService: FishRoomRouteService
        get() = SingletonFactory.getInst(FishRoomRouteService::class.java)

    private val mobaMatchService: MobaMatchService
        get() = SingletonFactory.getInst(MobaMatchService::class.java)

    private val mobaRoomRouteService: MobaRoomRouteService
        get() = SingletonFactory.getInst(MobaRoomRouteService::class.java)

    private val mailService: MailService
        get() = SingletonFactory.getInst(MailService::class.java)

    private val ballMatchService: BallMatchService
        get() = SingletonFactory.getInst(BallMatchService::class.java)

    private val ballRoomRouteService: BallRoomRouteService
        get() = SingletonFactory.getInst(BallRoomRouteService::class.java)

    /*
     功能：受理玩家上线登记，查询五子棋/斗地主/麻将未结束房间路由与所属公会信息并返回。
     */
    override suspend fun playerOnline(request: CenterPlayerOnlineAsk): CenterPlayerOnlineAnswer {
        // 1. 登记玩家在线会话并查询其所属公会归属
        val gameNodeId = NodeId(request.gameNodeId)
        centerPlayerService.onOnline(request.brief, gameNodeId)

        val gomokuRoomQuery = gomokuRoomRouteService.callGomokuRoomMgrActorQueryPlayerRoom(
            GomokuRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(request.brief.playerId).build(),
        )
        val guildLookup = guildService.callGuildManagerActorLookupPlayerGuild(request.brief.playerId)

        // 2. 按五子棋/斗地主/麻将/捕鱼/MOBA/球球顺序查找未结束的活跃房间路由用于断线重连
        var inRoom = false
        var roomId = 0L
        var roomNodeId = 0
        var activeGameType = GameType.GameUnknown

        if (gomokuRoomQuery.inRoom) {
            inRoom = true
            roomId = gomokuRoomQuery.roomId
            roomNodeId = gomokuRoomQuery.roomNodeId
            activeGameType = GameType.GameGomoku
        } else {
            val ddzRoomQuery = ddzRoomRouteService.callDdzRoomMgrActorQueryPlayerRoom(
                DdzRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(request.brief.playerId).build(),
            )
            if (ddzRoomQuery.inRoom) {
                inRoom = true
                roomId = ddzRoomQuery.roomId
                roomNodeId = ddzRoomQuery.roomNodeId
                activeGameType = GameType.GameDdz
            } else {
                val mjRoomQuery = mjRoomRouteService.callMjRoomMgrActorQueryPlayerRoom(
                    MjRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(request.brief.playerId).build(),
                )
                if (mjRoomQuery.inRoom) {
                    inRoom = true
                    roomId = mjRoomQuery.roomId
                    roomNodeId = mjRoomQuery.roomNodeId
                    activeGameType = GameType.GameMahjong
                } else {
                    val fishRoomQuery = fishRoomRouteService.callFishRoomMgrActorQueryPlayerRoom(
                        FishRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(request.brief.playerId).build(),
                    )
                    if (fishRoomQuery.inRoom) {
                        inRoom = true
                        roomId = fishRoomQuery.roomId
                        roomNodeId = fishRoomQuery.roomNodeId
                        activeGameType = GameType.GameFishing
                    } else {
                        val mobaRoomQuery = mobaRoomRouteService.callMobaRoomMgrActorQueryPlayerRoom(
                            MobaRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(request.brief.playerId).build(),
                        )
                        if (mobaRoomQuery.inRoom) {
                            inRoom = true
                            roomId = mobaRoomQuery.roomId
                            roomNodeId = mobaRoomQuery.roomNodeId
                            activeGameType = GameType.GameMoba
                        } else {
                            val ballRoomQuery = ballRoomRouteService.callBallRoomMgrActorQueryPlayerRoom(
                                BallRoomMgrQueryPlayerAsk.newBuilder().setPlayerId(request.brief.playerId).build(),
                            )
                            if (ballRoomQuery.inRoom) {
                                inRoom = true
                                roomId = ballRoomQuery.roomId
                                roomNodeId = ballRoomQuery.roomNodeId
                                activeGameType = GameType.GameBall
                            }
                        }
                    }
                }
            }
        }

        // 3. 汇总活跃房间路由与公会信息返回给 Game 节点
        return CenterPlayerOnlineAnswer.newBuilder()
            .setInRoom(inRoom)
            .setRoomId(roomId)
            .setRoomNodeId(roomNodeId)
            .setGuildId(guildLookup.guildId)
            .setGuildName(guildLookup.guildName)
            .setGameType(activeGameType)
            .build()
    }

    /*
     功能：受理玩家下线登记，同步清理五子棋/斗地主/麻将匹配队列并返回是否需退还五子棋入场豆。
     */
    override suspend fun playerOffline(request: CenterPlayerOfflineAsk): CenterPlayerOfflineAnswer {
        // 1. 注销玩家在线会话并依次将其从各玩法匹配队列与约战备战厅中移出
        centerPlayerService.onOffline(request.playerId, NodeId(request.gameNodeId))
        val centerCancelGomokuMatchAnswer = gomokuMatchService.callGomokuMatchActorCancelMatch(
            CenterCancelGomokuMatchAsk.newBuilder().setPlayerId(request.playerId).build(),
        )
        ddzMatchService.callDdzMatchActorCancelMatch(
            CenterCancelDdzMatchAsk.newBuilder().setPlayerId(request.playerId).build(),
        )
        mjMatchService.callMjMatchActorCancelMatch(
            CenterCancelMjMatchAsk.newBuilder().setPlayerId(request.playerId).build(),
        )
        val centerMobaMatchCancelAnswer = mobaMatchService.callMobaMatchActorCancelMatch(
            CenterMobaMatchCancelAsk.newBuilder().setPlayerId(request.playerId).build(),
        )
        mobaRoomRouteService.callCustomLeave(
            CenterMobaCustomLeaveAsk.newBuilder().setPlayerId(request.playerId).build(),
        )
        val centerBallMatchCancelAnswer = ballMatchService.callBallMatchActorCancelMatch(
            CenterBallMatchCancelAsk.newBuilder().setPlayerId(request.playerId).build(),
        )
        // 2. 汇总各玩法退队与应退资产信息返回给 Game 节点执行退豆补偿
        return CenterPlayerOfflineAnswer.newBuilder()
            .setOk(true)
            .setRemovedFromGomokuMatch(centerCancelGomokuMatchAnswer.removed)
            .setRemovedFromMobaMatch(centerMobaMatchCancelAnswer.removed)
            .setMobaMatchRefundBeans(centerMobaMatchCancelAnswer.refundBeans)
            .setRemovedFromBallMatch(centerBallMatchCancelAnswer.removed)
            .setBallMatchRefundBeans(centerBallMatchCancelAnswer.refundBeans)
            .setBallMatchRefundBoost(centerBallMatchCancelAnswer.refundBoost)
            .build()
    }

    /*
     功能：受理 Game 同步的玩家档案摘要更新请求，刷新 Center 内存缓存。
     */
    override suspend fun updatePlayerBrief(request: CenterUpdateBriefAsk): CenterUpdateBriefAnswer {
        centerPlayerService.updateBrief(request.brief)
        return CenterUpdateBriefAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：受理玩家加入五子棋快速匹配队列请求。
     */
    override suspend fun joinGomokuMatch(request: CenterJoinGomokuMatchAsk): CenterJoinGomokuMatchAnswer {
        return gomokuMatchService.callGomokuMatchActorJoinMatch(request)
    }

    /*
     功能：受理玩家取消五子棋快速匹配请求并移出队列。
     */
    override suspend fun cancelGomokuMatch(request: CenterCancelGomokuMatchAsk): CenterCancelGomokuMatchAnswer {
        return gomokuMatchService.callGomokuMatchActorCancelMatch(request)
    }

    /*
     功能：受理 Room 节点五子棋终局通知并清理房间路由索引。
     */
    override suspend fun gomokuRoomFinished(request: CenterGomokuRoomFinishedAsk): CenterGomokuRoomFinishedAnswer {
        return gomokuRoomRouteService.callGomokuRoomMgrActorFinishRoom(request)
    }

    /*
     功能：查询斗地主各场次当前排队人数。
     */
    override suspend fun ddzQueueStats(request: CenterDdzQueueStatsAsk): CenterDdzQueueStatsAnswer {
        return ddzMatchService.callDdzMatchActorQueueStats(request)
    }

    /*
     功能：受理玩家加入斗地主指定场次 3 人匹配队列。
     */
    override suspend fun joinDdzMatch(request: CenterJoinDdzMatchAsk): CenterJoinDdzMatchAnswer {
        return ddzMatchService.callDdzMatchActorJoinMatch(request)
    }

    /*
     功能：受理玩家取消斗地主匹配并移出队列。
     */
    override suspend fun cancelDdzMatch(request: CenterCancelDdzMatchAsk): CenterCancelDdzMatchAnswer {
        return ddzMatchService.callDdzMatchActorCancelMatch(request)
    }

    /*
     功能：受理 Room 节点斗地主终局通知并清理房间路由索引。
     */
    override suspend fun ddzRoomFinished(request: CenterDdzRoomFinishedAsk): CenterDdzRoomFinishedAnswer {
        return ddzRoomRouteService.callDdzRoomMgrActorFinishRoom(request)
    }

    /*
     功能：查询经典麻将各场次当前排队人数。
     */
    override suspend fun mjQueueStats(request: CenterMjQueueStatsAsk): CenterMjQueueStatsAnswer {
        return mjMatchService.callMjMatchActorQueueStats(request)
    }

    /*
     功能：受理玩家加入经典麻将指定场次 4 人匹配队列。
     */
    override suspend fun joinMjMatch(request: CenterJoinMjMatchAsk): CenterJoinMjMatchAnswer {
        return mjMatchService.callMjMatchActorJoinMatch(request)
    }

    /*
     功能：受理玩家取消经典麻将匹配并移出队列。
     */
    override suspend fun cancelMjMatch(request: CenterCancelMjMatchAsk): CenterCancelMjMatchAnswer {
        return mjMatchService.callMjMatchActorCancelMatch(request)
    }

    /*
     功能：受理 Room 节点经典麻将终局通知并清理房间路由索引。
     */
    override suspend fun mjRoomFinished(request: CenterMjRoomFinishedAsk): CenterMjRoomFinishedAnswer {
        return mjRoomRouteService.callMjRoomMgrActorFinishRoom(request)
    }

    /*
     功能：查询各捕鱼场次当前活跃房间数与总人数。
     */
    override suspend fun fishTierStats(request: CenterFishTierStatsAsk): CenterFishTierStatsAnswer {
        return fishRoomRouteService.callFishRoomMgrActorTierStats(request)
    }

    /*
     功能：查询指定捕鱼场次的活跃房间摘要列表。
     */
    override suspend fun fishRoomList(request: CenterFishRoomListAsk): CenterFishRoomListAnswer {
        return fishRoomRouteService.callFishRoomMgrActorRoomList(request)
    }

    /*
     功能：快速分配或校验指定捕鱼房间并登记玩家路由。
     */
    override suspend fun enterFishRoom(request: CenterEnterFishRoomAsk): CenterEnterFishRoomAnswer {
        return fishRoomRouteService.callFishRoomMgrActorEnterRoom(request)
    }

    /*
     功能：同步 Room 上报的捕鱼房间人数变动与离房玩家路由清理。
     */
    override suspend fun syncFishRoomStats(request: CenterSyncFishRoomStatsAsk): CenterSyncFishRoomStatsAnswer {
        return fishRoomRouteService.callFishRoomMgrActorSyncStats(request)
    }

    /*
     功能：受理捕鱼房间空房回收或停服注销路由通知。
     */
    override suspend fun fishRoomClosed(request: CenterFishRoomClosedAsk): CenterFishRoomClosedAnswer {
        return fishRoomRouteService.callFishRoomMgrActorRoomClosed(request)
    }

    /*
     功能：受理好友单人送礼请求，校验每日送礼上限并投递礼物给目标好友。
     */
    override suspend fun friendSendGift(request: CenterFriendSendGiftAsk): CenterFriendSendGiftAnswer {
        return friendService.callFriendActorSendGift(request)
    }

    /*
     功能：受理好友单人领礼请求，核销待领礼物并返回本次领取份数。
     */
    override suspend fun friendClaimGift(request: CenterFriendClaimGiftAsk): CenterFriendClaimGiftAnswer {
        return friendService.callFriendActorClaimGift(request)
    }

    /*
     功能：受理好友一键领礼请求，按当日剩余领礼额度批量领取全部待领礼物。
     */
    override suspend fun friendOneKeyClaim(request: CenterFriendOneKeyClaimAsk): CenterFriendOneKeyClaimAnswer {
        return friendService.callFriendActorOneKeyClaim(request)
    }

    /*
     功能：受理好友一键送礼请求，按当日剩余送礼额度批量向未送礼好友送礼。
     */
    override suspend fun friendOneKeySend(request: CenterFriendOneKeySendAsk): CenterFriendOneKeySendAnswer {
        return friendService.callFriendActorOneKeySend(request)
    }

    /*
     功能：受理读取世界频道或好友私聊历史聊天记录请求。
     */
    override suspend fun chatHistory(request: CenterChatHistoryAsk): CenterChatHistoryAnswer {
        return chatService.callChatActorHistory(request)
    }

    /*
     功能：受理发送世界频道或好友私聊聊天消息请求。
     */
    override suspend fun chatSend(request: CenterChatSendAsk): CenterChatSendAnswer {
        return chatService.callChatActorSend(request)
    }

    /*
     功能：受理发起好友申请请求。
     */
    override suspend fun friendApply(request: CenterFriendApplyAsk): CenterFriendApplyAnswer {
        return friendService.callFriendActorApply(request)
    }

    /*
     功能：受理获取待审批好友申请列表请求。
     */
    override suspend fun friendApplyList(request: CenterFriendApplyListAsk): CenterFriendApplyListAnswer {
        return friendService.callFriendActorApplyList(request)
    }

    /*
     功能：受理删除好友请求并双向解除好友关系。
     */
    override suspend fun friendDelete(request: CenterFriendDeleteAsk): CenterFriendDeleteAnswer {
        return friendService.callFriendActorDelete(request)
    }

    /*
     功能：受理审批好友申请请求（同意或拒绝）。
     */
    override suspend fun friendHandleApply(request: CenterFriendHandleApplyAsk): CenterFriendHandleApplyAnswer {
        return friendService.callFriendActorHandleApply(request)
    }

    /*
     功能：受理查询好友列表、今日送领额度及实时在线状态请求。
     */
    override suspend fun friendList(request: CenterFriendListAsk): CenterFriendListAnswer {
        return friendService.callFriendActorList(request)
    }

    /*
     功能：受理获取推荐好友列表请求。
     */
    override suspend fun friendRecommend(request: CenterFriendRecommendAsk): CenterFriendRecommendAnswer {
        return friendService.callFriendManagerActorRecommend(request)
    }

    /*
     功能：受理按 ID 或昵称精准搜索玩家请求。
     */
    override suspend fun friendSearch(request: CenterFriendSearchAsk): CenterFriendSearchAnswer {
        return friendService.callFriendManagerActorSearch(request)
    }

    /*
     功能：受理读取所属公会近期聊天历史请求。
     */
    override suspend fun guildChatHistory(request: CenterGuildChatHistoryAsk): CenterGuildChatHistoryAnswer {
        return guildService.callGuildActorChatHistory(request)
    }

    /*
     功能：受理发送公会频道聊天消息请求。
     */
    override suspend fun guildChatSend(request: CenterGuildChatSendAsk): CenterGuildChatSendAnswer {
        return guildService.callGuildActorChatSend(request)
    }

    /*
     功能：受理申请加入指定公会请求。
     */
    override suspend fun guildApply(request: CenterGuildApplyAsk): CenterGuildApplyAnswer {
        return guildService.callGuildActorApply(request)
    }

    /*
     功能：受理创建新公会请求。
     */
    override suspend fun guildCreate(request: CenterGuildCreateAsk): CenterGuildCreateAnswer {
        return guildService.callGuildManagerActorCreate(request)
    }

    /*
     功能：受理会长解散公会请求。
     */
    override suspend fun guildDisband(request: CenterGuildDisbandAsk): CenterGuildDisbandAnswer {
        return guildService.callGuildActorDisband(request)
    }

    /*
     功能：受理公会审批入会申请请求（经 GuildManagerActor 原子裁决防并发多入会）。
     */
    override suspend fun guildHandleApply(request: CenterGuildHandleApplyAsk): CenterGuildHandleApplyAnswer {
        return guildService.callGuildActorHandleApply(request)
    }

    /*
     功能：受理查询玩家所属公会完整详情请求。
     */
    override suspend fun guildInfo(request: CenterGuildInfoAsk): CenterGuildInfoAnswer {
        return guildService.callGuildActorInfo(request)
    }

    /*
     功能：受理踢出指定公会成员请求。
     */
    override suspend fun guildKick(request: CenterGuildKickAsk): CenterGuildKickAnswer {
        return guildService.callGuildActorKick(request)
    }

    /*
     功能：受理成员主动退出公会请求。
     */
    override suspend fun guildLeave(request: CenterGuildLeaveAsk): CenterGuildLeaveAnswer {
        return guildService.callGuildActorLeave(request)
    }

    /*
     功能：受理获取全服公会列表或按名称搜索公会请求。
     */
    override suspend fun guildList(request: CenterGuildListAsk): CenterGuildListAnswer {
        return guildService.callGuildManagerActorList(request)
    }

    /*
     功能：受理设置公会成员职级（副会长/普通成员）请求。
     */
    override suspend fun guildSetRole(request: CenterGuildSetRoleAsk): CenterGuildSetRoleAnswer {
        return guildService.callGuildActorSetRole(request)
    }

    /*
     功能：受理公会会长转让职权请求。
     */
    override suspend fun guildTransfer(request: CenterGuildTransferAsk): CenterGuildTransferAnswer {
        return guildService.callGuildActorTransfer(request)
    }

    /*
     功能：受理修改公会公告请求。
     */
    override suspend fun guildUpdateNotice(request: CenterGuildUpdateNoticeAsk): CenterGuildUpdateNoticeAnswer {
        return guildService.callGuildActorUpdateNotice(request)
    }

    /*
     功能：受理修改公会设置（如自动加入开关）请求。
     */
    override suspend fun guildUpdateSetting(request: CenterGuildUpdateSettingAsk): CenterGuildUpdateSettingAnswer {
        return guildService.callGuildActorUpdateSetting(request)
    }

    /*
     功能：受理查询拍卖市场在售列表、我的挂单与公共成交记录请求。
     */
    override suspend fun auctionList(request: CenterAuctionListAsk): CenterAuctionListAnswer {
        return auctionService.callAuctionActorList(request)
    }

    /*
     功能：受理登记上架拍卖行积分商品请求。
     */
    override suspend fun auctionCreate(request: CenterAuctionCreateAsk): CenterAuctionCreateAnswer {
        return auctionService.callAuctionActorCreate(request)
    }

    /*
     功能：受理卖家下架自己在售拍卖商品请求。
     */
    override suspend fun auctionCancel(request: CenterAuctionCancelAsk): CenterAuctionCancelAnswer {
        return auctionService.callAuctionActorCancel(request)
    }

    /*
     功能：受理买家原子购买他人拍卖积分商品请求。
     */
    override suspend fun auctionBuy(request: CenterAuctionBuyAsk): CenterAuctionBuyAnswer {
        return auctionService.callAuctionActorBuy(request)
    }

    /*
     功能：受理卖家登录时拉取离线期间未结算拍卖收益请求。
     */
    override suspend fun auctionClaimPendingPayout(request: CenterAuctionClaimPendingAsk): CenterAuctionClaimPendingAnswer {
        return auctionService.callAuctionActorClaimPending(request)
    }

    /*
     功能：受理 Game 确认卖家离线收益已入账（或释放结算占用）请求。
     */
    override suspend fun auctionConfirmPendingPayout(request: CenterAuctionConfirmPendingAsk): CenterAuctionConfirmPendingAnswer {
        return auctionService.callAuctionActorConfirmPending(request)
    }

    // ==================== 5v5 英雄峡谷匹配、约战房与路由 ====================

    /*
     功能：受理查询 5v5 真人公共匹配当前排队人数请求。
     */
    override suspend fun mobaModeStats(request: CenterMobaModeStatsAsk): CenterMobaModeStatsAnswer {
        return mobaMatchService.callMobaMatchActorModeStats()
    }

    /*
     功能：受理开启快速人机 1v9 对局请求。
     */
    override suspend fun mobaStartBotGame(request: CenterMobaStartBotAsk): CenterMobaStartBotAnswer {
        return mobaRoomRouteService.callMobaRoomMgrActorStartBotGame(request)
    }

    /*
     功能：受理加入 5v5 真人公共匹配队列请求。
     */
    override suspend fun mobaMatchStart(request: CenterMobaMatchStartAsk): CenterMobaMatchStartAnswer {
        return mobaMatchService.callMobaMatchActorJoinMatch(request)
    }

    /*
     功能：受理取消 5v5 真人公共匹配请求。
     */
    override suspend fun mobaMatchCancel(request: CenterMobaMatchCancelAsk): CenterMobaMatchCancelAnswer {
        return mobaMatchService.callMobaMatchActorCancelMatch(request)
    }

    /*
     功能：受理创建好友约战备战厅请求。
     */
    override suspend fun mobaCustomCreate(request: CenterMobaCustomCreateAsk): CenterMobaCustomCreateAnswer {
        return mobaRoomRouteService.callCustomCreate(request)
    }

    /*
     功能：受理邀请指定在线好友加入约战房请求。
     */
    override suspend fun mobaCustomInvite(request: CenterMobaCustomInviteAsk): CenterMobaCustomInviteAnswer {
        return mobaRoomRouteService.callCustomInvite(request)
    }

    /*
     功能：受理接受邀请或凭房号加入约战房请求。
     */
    override suspend fun mobaCustomJoin(request: CenterMobaCustomJoinAsk): CenterMobaCustomJoinAnswer {
        return mobaRoomRouteService.callCustomJoin(request)
    }

    /*
     功能：受理退出约战房请求。
     */
    override suspend fun mobaCustomLeave(request: CenterMobaCustomLeaveAsk): CenterMobaCustomLeaveAnswer {
        return mobaRoomRouteService.callCustomLeave(request)
    }

    /*
     功能：受理约战房内换边换座请求。
     */
    override suspend fun mobaCustomSwitchSeat(request: CenterMobaCustomSwitchSeatAsk): CenterMobaCustomSwitchSeatAnswer {
        return mobaRoomRouteService.callCustomSwitchSeat(request)
    }

    /*
     功能：受理房主调整约战房 AI 难度、踢人或移交房主请求。
     */
    override suspend fun mobaCustomSetting(request: CenterMobaCustomSettingAsk): CenterMobaCustomSettingAnswer {
        return mobaRoomRouteService.callCustomSetting(request)
    }

    /*
     功能：受理房主启动好友约战对局请求。
     */
    override suspend fun mobaCustomStart(request: CenterMobaCustomStartAsk): CenterMobaCustomStartAnswer {
        return mobaRoomRouteService.callCustomStart(request)
    }

    /*
     功能：受理读取好友约战备战厅聊天历史请求。
     */
    override suspend fun mobaCustomChatHistory(request: CenterMobaCustomChatHistoryAsk): CenterMobaCustomChatHistoryAnswer {
        return mobaRoomRouteService.callCustomChatHistory(request)
    }

    /*
     功能：受理发送好友约战备战厅全员聊天请求。
     */
    override suspend fun mobaCustomChatSend(request: CenterMobaCustomChatSendAsk): CenterMobaCustomChatSendAnswer {
        return mobaRoomRouteService.callCustomChatSend(request)
    }

    /*
     功能：受理 Room 通知英雄峡谷对局结束并注销路由索引请求。
     */
    override suspend fun mobaRoomFinished(request: CenterMobaRoomFinishedAsk): CenterMobaRoomFinishedAnswer {
        return mobaRoomRouteService.callMobaRoomMgrActorRoomFinished(request)
    }

    /*
     功能：受理拉取个人收件箱邮件列表请求（含自动合并新增全服邮件）。
     */
    override suspend fun mailList(request: CenterMailListAsk): CenterMailListAnswer {
        return mailService.callMailList(request)
    }

    /*
     功能：受理玩家登录查询邮箱红点摘要请求。
     */
    override suspend fun mailSummary(request: CenterMailSummaryAsk): CenterMailSummaryAnswer {
        return mailService.callMailSummary(request)
    }

    /*
     功能：受理标记邮件已读请求。
     */
    override suspend fun mailRead(request: CenterMailReadAsk): CenterMailReadAnswer {
        return mailService.callMailRead(request)
    }

    /*
     功能：受理切换邮件锁定/解锁状态请求。
     */
    override suspend fun mailLock(request: CenterMailLockAsk): CenterMailLockAnswer {
        return mailService.callMailLock(request)
    }

    /*
     功能：受理切换邮件收藏星标状态请求。
     */
    override suspend fun mailMark(request: CenterMailMarkAsk): CenterMailMarkAnswer {
        return mailService.callMailMark(request)
    }

    /*
     功能：受理邮件单封或一键领取附件请求。
     */
    override suspend fun mailClaim(request: CenterMailClaimAsk): CenterMailClaimAnswer {
        return mailService.callMailClaim(request)
    }

    /*
     功能：受理邮件单删或一键删除请求。
     */
    override suspend fun mailDelete(request: CenterMailDeleteAsk): CenterMailDeleteAnswer {
        return mailService.callMailDelete(request)
    }

    /*
     功能：受理系统或运维定向发件请求。
     */
    override suspend fun mailSendPlayer(request: CenterMailSendPlayerAsk): CenterMailSendPlayerAnswer {
        return mailService.callMailSendPlayer(request)
    }

    /*
     功能：受理运维发布全服邮件模板请求。
     */
    override suspend fun mailSendGlobal(request: CenterMailSendGlobalAsk): CenterMailSendGlobalAnswer {
        return mailService.callMailSendGlobal(request)
    }

    /*
     功能：受理运维查询有效全服邮件模板列表请求。
     */
    override suspend fun mailListGlobal(request: CenterMailListGlobalAsk): CenterMailListGlobalAnswer {
        return mailService.callMailListGlobal(request)
    }

    /*
     功能：受理运维撤回指定全服邮件模板请求。
     */
    override suspend fun mailDeleteGlobal(request: CenterMailDeleteGlobalAsk): CenterMailDeleteGlobalAnswer {
        return mailService.callMailDeleteGlobal(request)
    }

    /*
     功能：受理 GM 回拨逻辑时钟前的过期邮件清理请求。
     */
    override suspend fun mailCleanExpired(request: CenterMailCleanExpiredAsk): CenterMailCleanExpiredAnswer {
        return mailService.callMailCleanExpired(request)
    }

    /*
     功能：受理查询球球大作战各场次排队人数与在玩人数请求。
     */
    override suspend fun ballTierStats(request: CenterBallTierStatsAsk): CenterBallTierStatsAnswer {
        return ballMatchService.callBallMatchActorTierStats(request)
    }

    /*
     功能：受理玩家加入球球大作战指定场次匹配队列请求。
     */
    override suspend fun ballMatchStart(request: CenterBallMatchStartAsk): CenterBallMatchStartAnswer {
        return ballMatchService.callBallMatchActorJoinMatch(request)
    }

    /*
     功能：受理玩家取消球球大作战匹配请求。
     */
    override suspend fun ballMatchCancel(request: CenterBallMatchCancelAsk): CenterBallMatchCancelAnswer {
        return ballMatchService.callBallMatchActorCancelMatch(request)
    }

    /*
     功能：受理玩家主动离开球球房间时的路由注销请求。
     */
    override suspend fun ballPlayerLeftRoom(request: CenterBallPlayerLeftRoomAsk): CenterBallPlayerLeftRoomAnswer {
        return ballRoomRouteService.callBallRoomMgrActorPlayerLeftRoom(request)
    }

    /*
     功能：受理 Room 通知球球大作战对局结束并注销全房路由请求。
     */
    override suspend fun ballRoomFinished(request: CenterBallRoomFinishedAsk): CenterBallRoomFinishedAnswer {
        return ballRoomRouteService.callBallRoomMgrActorRoomFinished(request)
    }

    private val slgMapRouteService: SlgMapRouteService
        get() = SingletonFactory.getInst(SlgMapRouteService::class.java)

    private val slgKvkService: SlgKvkService
        get() = SingletonFactory.getInst(SlgKvkService::class.java)

    /*
     功能：受理 SLG 地图节点注册或注销 mapId -> slgNodeId 映射。
     */
    override suspend fun slgRegisterMapNode(request: CenterSlgRegisterMapNodeAsk): CenterSlgRegisterMapNodeAnswer {
        return slgMapRouteService.callRegisterMapNode(request)
    }

    /*
     功能：按 mapId 解析当前承载该大地图的 SLG 节点 ID。
     */
    override suspend fun slgResolveMapNode(request: CenterSlgResolveMapNodeAsk): CenterSlgResolveMapNodeAnswer {
        return slgMapRouteService.callResolveMapNode(request)
    }

    /*
     功能：查询跨服 KvK 赛程阶段与三域阵营积分。
     */
    override suspend fun slgKvkGetInfo(request: CenterSlgKvkGetInfoAsk): CenterSlgKvkGetInfoAnswer {
        return slgKvkService.callGetInfo(request)
    }

    /*
     功能：上报跨服 KvK 击杀或王座占领积分。
     */
    override suspend fun slgKvkReportScore(request: CenterSlgKvkReportScoreAsk): CenterSlgKvkReportScoreAnswer {
        return slgKvkService.callReportScore(request)
    }

    /*
     功能：受理 Insight 运维手动推进或切换跨服 KvK 赛程阶段。
     */
    override suspend fun slgKvkAdminAdvancePhase(request: CenterSlgKvkAdminAdvanceAsk): CenterSlgKvkAdminAdvanceAnswer {
        return slgKvkService.callAdminAdvancePhase(request)
    }

    /*
     功能：受理 SLG 联盟帮助队列列表、发起求助或一键帮助盟友。
     */
    override suspend fun slgGuildHelpOp(request: CenterSlgGuildHelpOpAsk): CenterSlgGuildHelpOpAnswer {
        return guildService.callGuildActorSlgHelpOp(request)
    }

    /*
     功能：受理 SLG 联盟科技资源捐献。
     */
    override suspend fun slgGuildTechDonate(request: CenterSlgGuildTechDonateAsk): CenterSlgGuildTechDonateAnswer {
        return guildService.callGuildActorSlgTechDonate(request)
    }

    /*
     功能：受理永久迁服后的排行榜切换与聊天区服上下文同步。
     */
    override suspend fun slgMigrateSyncRankAndChat(request: CenterSlgMigrateSyncAsk): CenterSlgMigrateSyncAnswer {
        return slgMapRouteService.handleMigrateSyncRankAndChat(request)
    }
}
