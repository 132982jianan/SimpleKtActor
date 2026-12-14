package game.center.modules.actorHandler

import game.center.modules.auction.actor.AuctionActor
import game.center.modules.auction.AuctionService
import game.center.modules.auction.actor.AuctionActorId
import game.center.modules.auction.actor.AuctionActorState
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.ActorAnswer
import game.rpc.proto.AuctionFinishPayoutAsk
import game.rpc.proto.AuctionInitAsk
import game.rpc.proto.CenterAuctionBuyAnswer
import game.rpc.proto.CenterAuctionBuyAsk
import game.rpc.proto.CenterAuctionCancelAnswer
import game.rpc.proto.CenterAuctionCancelAsk
import game.rpc.proto.CenterAuctionClaimPendingAnswer
import game.rpc.proto.CenterAuctionClaimPendingAsk
import game.rpc.proto.CenterAuctionConfirmPendingAnswer
import game.rpc.proto.CenterAuctionConfirmPendingAsk
import game.rpc.proto.CenterAuctionCreateAnswer
import game.rpc.proto.CenterAuctionCreateAsk
import game.rpc.proto.CenterAuctionListAnswer
import game.rpc.proto.CenterAuctionListAsk

/*
 功能：AuctionActor 的消息注册入口。
 */
class AuctionActorHandler : IActorHandler {
    private val auctionService: AuctionService
        get() = SingletonFactory.getInst(AuctionService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<AuctionActorId, AuctionActorState> {

            /*******************玩家请求*******************/

            //功能：（Game.PlayerActor -> Center.AuctionActor）查询拍卖市场列表、我的挂单与公共成交记录。
            protoRequestSpawn<CenterAuctionListAsk, CenterAuctionListAnswer> { actor, _ ->
                auctionService.handleAuctionList(actor, this)
            }

            //功能：（Game.PlayerActor -> Center.AuctionActor）校验单人挂单上限并登记新上架积分商品。
            protoRequestSpawn<CenterAuctionCreateAsk, CenterAuctionCreateAnswer> { actor, _ ->
                auctionService.handleAuctionCreate(actor, this)
            }

            //功能：（Game.PlayerActor -> Center.AuctionActor）校验归属并主动下架在售商品。
            protoRequestSpawn<CenterAuctionCancelAsk, CenterAuctionCancelAnswer> { actor, _ ->
                auctionService.handleAuctionCancel(actor, this)
            }

            //功能：（Game.PlayerActor -> Center.AuctionActor）原子购买积分商品并落库公共成交记录。
            protoRequestSpawn<CenterAuctionBuyAsk, CenterAuctionBuyAnswer> { actor, _ ->
                auctionService.handleAuctionBuy(actor, this)
            }

            /*******************非玩家请求*******************/

            //功能：（Center.CenterStart.start -> Center.AuctionActor）启动时从 MongoDB 加载在售商品与最近公共成交记录。
            protoRequestSpawn<AuctionInitAsk, ActorAnswer> { actor, _ ->
                auctionService.handleAuctionInit(actor)
            }

            //功能：（Game.PlayerActor 登录同步 -> Center.AuctionActor）认领卖家离线期间尚未入账的成交收益。
            protoRequestSpawn<CenterAuctionClaimPendingAsk, CenterAuctionClaimPendingAnswer> { actor, _ ->
                auctionService.handleAuctionClaimPending(actor, this)
            }

            //功能：（Game.PlayerActor 登录同步 -> Center.AuctionActor）确认离线待结收益入账结果并更新数据库标记。
            protoRequestSpawn<CenterAuctionConfirmPendingAsk, CenterAuctionConfirmPendingAnswer> { actor, _ ->
                auctionService.handleAuctionConfirmPending(actor, this)
            }

            //功能：（Center.AuctionActorManager -> Center.AuctionActor）回写在线卖家收益派发结果并释放结算占用。
            protoRequestSpawn<AuctionFinishPayoutAsk, ActorAnswer> { actor, _ ->
                auctionService.handleAuctionFinishPayout(actor, this)
            }
        }
    }
}
