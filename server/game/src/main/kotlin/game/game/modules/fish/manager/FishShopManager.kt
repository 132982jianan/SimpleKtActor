package game.game.modules.fish.manager

import game.common.modules.fish.config.FishConfigModule
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
import game.game.modules.rank.RankService
import game.proto.ErrorCode
import game.proto.FishBuyBulletReq
import game.proto.FishBuyBulletResp
import game.proto.FishShopListResp
import game.proto.GameType
import game.rpc.proto.FishRoomAddSeatBulletsAsk

/*
 功能：捕鱼弹药商店管理器（货架查询与扣豆买弹：观战/大厅直接加主档，在座直充房间弹夹失败自动回退主档）。
 */
object FishShopManager : IService {
    private val fishProtoManager: FishProtoManager
        get() = SingletonFactory.getInst(FishProtoManager::class.java)

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private val rankService: RankService
        get() = SingletonFactory.getInst(RankService::class.java)

    /*
     功能：组装并返回捕鱼弹药商店货架与当前可用子弹和豆子余额。
     */
    fun handleFishShopList(playerActor: PlayerActor) {
        // 1. 按玩家是否在座选取托管弹夹或主档库存作为当前可用子弹数
        val playerActorState = playerActor.state
        val availableBullets = if (playerActorState.activeGameType == GameType.GameFishing && playerActorState.fishSeat >= 0) {
            playerActorState.fishEscrowBullets
        } else {
            playerActorState.dbPlayer.fishBullets
        }
        // 2. 组装商店货架及余额并返回客户端
        playerService.postToClient(
            playerActorState,
            FishShopListResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .addAllPacks(fishProtoManager.buildShopPackList())
                .setFishBullets(availableBullets)
                .setBeans(playerActorState.dbPlayer.beans)
                .build(),
        )
    }

    /*
     功能：在 PlayerActor 邮箱内串行扣除大厅豆子购买子弹包，在座时直充当前炮台弹夹（RPC 失败自动退回主档库存）。
     */
    suspend fun handleFishBuyBullet(playerActor: PlayerActor, fishBuyBulletReq: FishBuyBulletReq) {
        // 1. 校验子弹包配置存在且玩家豆子余额充足
        val playerActorState = playerActor.state
        val packConfig = FishConfigModule.getEnabledShopPack(fishBuyBulletReq.packId)
        if (packConfig == null) {
            playerService.postToClient(
                playerActorState,
                FishBuyBulletResp.newBuilder()
                    .setCode(ErrorCode.FishShopPackNotFound)
                    .setPackId(fishBuyBulletReq.packId)
                    .setRemainBeans(playerActorState.dbPlayer.beans)
                    .build(),
            )
            return
        }

        if (playerActorState.dbPlayer.beans < packConfig.costBeans) {
            playerService.postToClient(
                playerActorState,
                FishBuyBulletResp.newBuilder()
                    .setCode(ErrorCode.BeanNotEnough)
                    .setPackId(packConfig.packId)
                    .setRemainBeans(playerActorState.dbPlayer.beans)
                    .build(),
            )
            return
        }

        // 2. 扣除豆子并按是否在座决定直充房间炮台弹夹或存入主档库存（直充失败自动回退主档）
        // 先在 PlayerActor 串行扣除豆子
        playerActorState.dbPlayer = playerActorState.dbPlayer.withBeans(playerActorState.dbPlayer.beans - packConfig.costBeans)

        var creditedToSeat = false
        var totalBullets: Long
        val activeRoomId = playerActorState.roomId
        val activeRoomNodeId = playerActorState.roomNodeId

        if (playerActorState.activeGameType == GameType.GameFishing &&
            playerActorState.fishSeat >= 0 &&
            activeRoomId != null &&
            activeRoomNodeId != null
        ) {
            val fishRoomAddSeatBulletsAnswer = Cluster.callFishScene(activeRoomNodeId) { stub ->
                stub.addSeatBullets(
                    FishRoomAddSeatBulletsAsk.newBuilder()
                        .setRoomId(activeRoomId)
                        .setPlayerId(playerActorState.playerId)
                        .setAddedBullets(packConfig.bullets)
                        .setLatestBeans(playerActorState.dbPlayer.beans)
                        .build(),
                )
            }
            if (fishRoomAddSeatBulletsAnswer != null && fishRoomAddSeatBulletsAnswer.ok) {
                creditedToSeat = true
                playerActorState.fishEscrowBullets = fishRoomAddSeatBulletsAnswer.totalBullets
                totalBullets = fishRoomAddSeatBulletsAnswer.totalBullets
            } else {
                // 玩家恰在此时刚离开座位或节点抖动：自动安全存入主档，绝不丢弹
                playerActorState.dbPlayer = playerActorState.dbPlayer.withFishBullets(playerActorState.dbPlayer.fishBullets + packConfig.bullets)
                totalBullets = playerActorState.dbPlayer.fishBullets
            }
        } else {
            playerActorState.dbPlayer = playerActorState.dbPlayer.withFishBullets(playerActorState.dbPlayer.fishBullets + packConfig.bullets)
            totalBullets = playerActorState.dbPlayer.fishBullets
        }

        // 3. 立即存盘、同步资产与排行榜并返回买弹成功响应
        playerService.saveChangedProfile(playerActorState)
        rankService.syncPlayerRank(playerActorState.dbPlayer)
        playerService.postCenterUpdatePlayerBrief(playerActorState.dbPlayer, online = true)
        playerService.postPlayerInfoSync(playerActorState)

        playerService.postToClient(
            playerActorState,
            FishBuyBulletResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setPackId(packConfig.packId)
                .setAddedBullets(packConfig.bullets)
                .setTotalBullets(totalBullets)
                .setRemainBeans(playerActorState.dbPlayer.beans)
                .setCreditedToSeat(creditedToSeat)
                .build(),
        )
    }
}
