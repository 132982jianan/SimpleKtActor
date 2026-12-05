package game.center.modules.auction

import game.center.modules.auction.manager.AuctionActorManager
import game.center.modules.auction.model.AuctionActorId
import game.center.modules.auction.model.AuctionActorState
import game.common.actor.Actor
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.ActorAnswer
import game.rpc.proto.AuctionFinishPayoutAsk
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
 功能：Center 拍卖行领域唯一对外服务入口，对外转发至 AuctionActorManager 执行串行裁决与持久化。
 */
object AuctionService : IService {
    private val auctionActorManager: AuctionActorManager
        get() = SingletonFactory.getInst(AuctionActorManager::class.java)

    /*
     功能：Center 启动时从 MongoDB 初始化 AuctionActor 的在售商品与成交历史缓存。
     */
    suspend fun callAuctionActorInitFromDatabase() {
        auctionActorManager.callAuctionActorInitFromDatabase()
    }

    /*
     功能：向 AuctionActor 查询拍卖市场、我的挂单与公共成交记录。
     */
    suspend fun callAuctionActorList(request: CenterAuctionListAsk): CenterAuctionListAnswer {
        return auctionActorManager.callAuctionActorList(request)
    }

    /*
     功能：向 AuctionActor 登记上架积分商品。
     */
    suspend fun callAuctionActorCreate(request: CenterAuctionCreateAsk): CenterAuctionCreateAnswer {
        return auctionActorManager.callAuctionActorCreate(request)
    }

    /*
     功能：向 AuctionActor 申请下架卖家自己的在售商品。
     */
    suspend fun callAuctionActorCancel(request: CenterAuctionCancelAsk): CenterAuctionCancelAnswer {
        return auctionActorManager.callAuctionActorCancel(request)
    }

    /*
     功能：向 AuctionActor 原子购买商品并在成交后触发在线卖家自动到账派发。
     */
    suspend fun callAuctionActorBuy(request: CenterAuctionBuyAsk): CenterAuctionBuyAnswer {
        return auctionActorManager.callAuctionActorBuy(request)
    }

    /*
     功能：向 AuctionActor 认领卖家离线期间尚未入账的成交收益列表。
     */
    suspend fun callAuctionActorClaimPending(request: CenterAuctionClaimPendingAsk): CenterAuctionClaimPendingAnswer {
        return auctionActorManager.callAuctionActorClaimPending(request)
    }

    /*
     功能：向 AuctionActor 确认离线收益入账结果。
     */
    suspend fun callAuctionActorConfirmPending(request: CenterAuctionConfirmPendingAsk): CenterAuctionConfirmPendingAnswer {
        return auctionActorManager.callAuctionActorConfirmPending(request)
    }

    /*
     功能：在 AuctionActor 邮箱内加载 MongoDB 拍卖行状态。
     */
    suspend fun handleAuctionInit(actor: Actor<AuctionActorId, AuctionActorState>): ActorAnswer {
        return auctionActorManager.handleAuctionInit(actor)
    }

    /*
     功能：在 AuctionActor 邮箱内处理查询拍卖行列表与成交记录。
     */
    suspend fun handleAuctionList(
        actor: Actor<AuctionActorId, AuctionActorState>,
        request: CenterAuctionListAsk,
    ): CenterAuctionListAnswer {
        return auctionActorManager.handleAuctionList(actor, request)
    }

    /*
     功能：在 AuctionActor 邮箱内处理上架积分商品。
     */
    suspend fun handleAuctionCreate(
        actor: Actor<AuctionActorId, AuctionActorState>,
        request: CenterAuctionCreateAsk,
    ): CenterAuctionCreateAnswer {
        return auctionActorManager.handleAuctionCreate(actor, request)
    }

    /*
     功能：在 AuctionActor 邮箱内处理主动下架商品。
     */
    suspend fun handleAuctionCancel(
        actor: Actor<AuctionActorId, AuctionActorState>,
        request: CenterAuctionCancelAsk,
    ): CenterAuctionCancelAnswer {
        return auctionActorManager.handleAuctionCancel(actor, request)
    }

    /*
     功能：在 AuctionActor 邮箱内处理一口价购买积分商品。
     */
    suspend fun handleAuctionBuy(
        actor: Actor<AuctionActorId, AuctionActorState>,
        request: CenterAuctionBuyAsk,
    ): CenterAuctionBuyAnswer {
        return auctionActorManager.handleAuctionBuy(actor, request)
    }

    /*
     功能：在 AuctionActor 邮箱内处理玩家登录认领离线未结算收益。
     */
    suspend fun handleAuctionClaimPending(
        actor: Actor<AuctionActorId, AuctionActorState>,
        request: CenterAuctionClaimPendingAsk,
    ): CenterAuctionClaimPendingAnswer {
        return auctionActorManager.handleAuctionClaimPending(actor, request)
    }

    /*
     功能：在 AuctionActor 邮箱内处理离线收益入账确认。
     */
    suspend fun handleAuctionConfirmPending(
        actor: Actor<AuctionActorId, AuctionActorState>,
        request: CenterAuctionConfirmPendingAsk,
    ): CenterAuctionConfirmPendingAnswer {
        return auctionActorManager.handleAuctionConfirmPending(actor, request)
    }

    /*
     功能：在 AuctionActor 邮箱内处理在线收益派发结果回写。
     */
    suspend fun handleAuctionFinishPayout(
        actor: Actor<AuctionActorId, AuctionActorState>,
        request: AuctionFinishPayoutAsk,
    ): ActorAnswer {
        return auctionActorManager.handleAuctionFinishPayout(actor, request)
    }
}
