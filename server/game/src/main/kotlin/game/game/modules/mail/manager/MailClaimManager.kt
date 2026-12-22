package game.game.modules.mail.manager

import game.common.modules.item.config.ItemConfigModule
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.item.ItemService
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.game.modules.rank.RankService
import game.proto.ErrorCode
import game.proto.MailClaimReq
import game.proto.MailClaimResp
import game.rpc.proto.CenterMailClaimAsk
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：Game 侧邮件两阶段无锁安全领奖管理器，经 Center 标领后在 PlayerActor 内按 mailId 幂等入账全部统一道具奖励。
 */
object MailClaimManager : IService {
    private const val CLAIMED_ID_WINDOW_SIZE = 200

    private val itemService: ItemService
        get() = SingletonFactory.getInst(ItemService::class.java)

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private val rankService: RankService
        get() = SingletonFactory.getInst(RankService::class.java)

    private val logger = KotlinLogging.logger {}

    /*
     功能：执行两阶段无锁领奖：阶段一 Center 串行标领并返回合并附件 -> 阶段二 PlayerActor 按 mailId 幂等入账。
     */
    suspend fun handleMailClaim(player: Player, mailClaimReq: MailClaimReq) {
        // 1. 阶段一：请求 Center 串行标记邮件已领取并返回合并附件列表
        val centerMailClaimAnswer = Cluster.callCenter { centerStub ->
            centerStub.mailClaim(
                CenterMailClaimAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRequest(mailClaimReq)
                    .build(),
            )
        }
        if (centerMailClaimAnswer == null || !centerMailClaimAnswer.hasResponse()) {
            playerService.postToClient(player, MailClaimResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build())
            return
        }
        val mailClaimResp = centerMailClaimAnswer.response
        if (mailClaimResp.code != ErrorCode.ErrOk) {
            playerService.postToClient(player, mailClaimResp)
            return
        }

        // 2. 阶段二：在 PlayerActor 内按 mailId 幂等入账道具并立即存盘同步资产与排行榜
        val credited = applyClaimedRewardsIdempotently(player, mailClaimResp)
        if (credited) {
            playerService.saveChangedProfile(player)
            playerService.postPlayerInfoSync(player)
            playerService.postCenterUpdatePlayerBrief(player.dbPlayer, online = true)
            rankService.syncPlayerRank(player.dbPlayer)
        }
        // 3. 向客户端返回邮件领奖响应
        playerService.postToClient(player, mailClaimResp)
    }

    /*
     功能：在 PlayerActor 邮箱内按 mailId 窗口集合幂等入账邮件附件（纯本地状态操作，支持单测直接验证幂等防重）。
     */
    fun applyClaimedRewardsIdempotently(
        player: Player,
        mailClaimResp: MailClaimResp,
        pushClient: Boolean = true,
    ): Boolean {
        // 1. 过滤已入账的 mailId，全部重复时幂等拦截直接返回
        if (mailClaimResp.claimedMailIdsCount == 0) {
            return false
        }
        val existingClaimedSet = player.dbPlayer.claimedMailIds.toHashSet()
        val freshMailIds = mailClaimResp.claimedMailIdsList.filter { mailId -> mailId !in existingClaimedSet }
        if (freshMailIds.isEmpty()) {
            logger.warn {
                "检测到重复邮件领奖回包，已按 mailId 幂等拦截: playerId=${player.playerId}, mailIds=${mailClaimResp.claimedMailIdsList}"
            }
            return false
        }

        // 2. 将新领 mailId 写入滑动去重窗口
        val nextWindow = (player.dbPlayer.claimedMailIds + freshMailIds).takeLast(CLAIMED_ID_WINDOW_SIZE)
        player.dbPlayer = player.dbPlayer.copy(claimedMailIds = nextWindow)

        // 3. 合并校验有效配置道具并通过统一道具系统入账背包
        val itemId2CountMap = LinkedHashMap<Int, Long>()
        for (rewardItem in mailClaimResp.rewardsList) {
            if (rewardItem.itemId <= 0 || rewardItem.count <= 0L) {
                continue
            }
            if (ItemConfigModule.getItemConfig(rewardItem.itemId) == null) {
                logger.warn { "忽略未配置的邮件奖励道具: playerId=${player.playerId}, itemId=${rewardItem.itemId}" }
                continue
            }
            itemId2CountMap[rewardItem.itemId] = (itemId2CountMap[rewardItem.itemId] ?: 0L) + rewardItem.count
        }
        if (itemId2CountMap.isNotEmpty()) {
            itemService.addItems(player, itemId2CountMap, pushClient = pushClient)
        }
        logger.info {
            "邮件领奖入账完成: playerId=${player.playerId}, mailIds=$freshMailIds, items=$itemId2CountMap"
        }
        return true
    }
}
