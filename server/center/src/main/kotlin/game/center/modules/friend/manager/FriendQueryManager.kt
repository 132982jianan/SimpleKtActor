package game.center.modules.friend.manager

import game.center.modules.friend.actor.FriendManagerActor
import game.center.modules.friend.actor.FriendManagerActorState
import game.center.modules.player.CenterPlayerService
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.db.DbPlayer
import game.common.modules.friend.config.FriendConfigModule
import game.common.mongo.Db
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.ErrorCode
import game.proto.FriendRecommendResp
import game.proto.FriendSearchReq
import game.proto.FriendSearchResp
import game.proto.PlayerBrief

/*
 功能：FriendManagerActor 生命周期与好友精准搜索/推荐好友管理器。
 */
object FriendQueryManager : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    // 跨模块玩家在线索引服务入口
    private val centerPlayerService: CenterPlayerService
        get() = SingletonFactory.getInst(CenterPlayerService::class.java)

    // 同模块好友关系 Actor 管理器（同模块 Manager 直接协作）
    private val friendActorManager: FriendActorManager
        get() = SingletonFactory.getInst(FriendActorManager::class.java)

    private fun ensureState(friendManagerActor: FriendManagerActor): FriendManagerActorState {
        if (!friendManagerActor.hasState()) {
            friendManagerActor.state = FriendManagerActorState()
        }
        return friendManagerActor.state
    }

    /*
     功能：按玩家 ID 或昵称搜索玩家并排除自己。
     */
    suspend fun handleFriendSearch(
        friendManagerActor: FriendManagerActor,
        selfId: Long,
        friendSearchReq: FriendSearchReq,
    ): FriendSearchResp {
        // 1. 清洗查询关键词，为空则直接返回空结果
        ensureState(friendManagerActor)
        val keyword = friendSearchReq.keyword.trim()
        if (keyword.isEmpty()) {
            return FriendSearchResp.newBuilder().setCode(ErrorCode.ErrOk).build()
        }

        // 2. 优先尝试按纯数字玩家 ID 精确匹配并排除自身
        val playerId2FoundBriefMap = linkedMapOf<Long, PlayerBrief>()
        val exactPlayerBrief = keyword.toLongOrNull()?.let { centerPlayerService.getOrLoadBrief(it) }
        if (exactPlayerBrief != null && exactPlayerBrief.playerId != selfId) {
            playerId2FoundBriefMap[exactPlayerBrief.playerId] = exactPlayerBrief
        }

        // 3. 按转义后的关键词对数据库昵称执行模糊匹配并去重汇总返回
        val escapedKeyword = Regex.escape(keyword)
        val matchedDbPlayers = Db.dbPlayer.searchRegex(DbPlayer::nickname, escapedKeyword, limit = 20)
        for (dbPlayer in matchedDbPlayers) {
            if (dbPlayer._id != selfId && dbPlayer._id !in playerId2FoundBriefMap) {
                playerId2FoundBriefMap[dbPlayer._id] = dbPlayer.toBrief(online = centerPlayerService.isOnline(dbPlayer._id))
            }
        }

        return FriendSearchResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .addAllResults(playerId2FoundBriefMap.values)
            .build()
    }

    /*
     功能：根据可推荐玩家和配置数量返回好友候选列表。
     */
    suspend fun handleFriendRecommend(friendManagerActor: FriendManagerActor, selfId: Long): FriendRecommendResp {
        // 1. 拉取当前玩家关系快照，构造需要排除的 ID 集合（自己、好友、双方申请）
        ensureState(friendManagerActor)
        val relationSnapshot = friendActorManager.callFriendActorRelationSnapshot(selfId)
        val excludeIds = hashSetOf(selfId)
        excludeIds.addAll(relationSnapshot.friendIdsList)
        excludeIds.addAll(relationSnapshot.sentApplyIdsList)
        excludeIds.addAll(relationSnapshot.receivedApplyIdsList)

        // 2. 优先从近期活跃玩家收集候选，不足配置数量时从数据库补齐
        val playerId2CandidateBriefMap = linkedMapOf<Long, PlayerBrief>()
        for (playerBrief in centerPlayerService.recentActivePlayers()) {
            if (playerBrief.playerId !in excludeIds) {
                playerId2CandidateBriefMap[playerBrief.playerId] = playerBrief
            }
        }

        if (playerId2CandidateBriefMap.size < FriendConfigModule.friendRecommendCount) {
            val allDbPlayers = Db.dbPlayer.findAll()
            for (dbPlayer in allDbPlayers) {
                if (dbPlayer._id !in excludeIds && dbPlayer._id !in playerId2CandidateBriefMap) {
                    playerId2CandidateBriefMap[dbPlayer._id] = dbPlayer.toBrief(online = centerPlayerService.isOnline(dbPlayer._id))
                    if (playerId2CandidateBriefMap.size >= FriendConfigModule.friendRecommendCount * 3) {
                        break
                    }
                }
            }
        }

        // 3. 随机打散后按在线优先排序并截取配置推荐条数返回
        val recommendedBriefs = playerId2CandidateBriefMap.values
            .shuffled()
            .sortedByDescending { it.online }
            .take(FriendConfigModule.friendRecommendCount)

        return FriendRecommendResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .addAllRecommends(recommendedBriefs)
            .build()
    }


}
