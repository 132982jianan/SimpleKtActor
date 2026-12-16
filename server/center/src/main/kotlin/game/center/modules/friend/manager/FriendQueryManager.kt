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

    private fun ensureState(actor: FriendManagerActor): FriendManagerActorState {
        if (!actor.hasState()) {
            actor.state = FriendManagerActorState()
        }
        return actor.state
    }

    /*
     功能：按玩家 ID 或昵称搜索玩家并排除自己。
     */
    suspend fun handleFriendSearch(actor: FriendManagerActor, selfId: Long, request: FriendSearchReq): FriendSearchResp {
        ensureState(actor)
        val keyword = request.keyword.trim()
        if (keyword.isEmpty()) {
            return FriendSearchResp.newBuilder().setCode(ErrorCode.ErrOk).build()
        }

        val playerId2FoundBriefMap = linkedMapOf<Long, PlayerBrief>()
        val exactPlayerBrief = keyword.toLongOrNull()?.let { centerPlayerService.getOrLoadBrief(it) }
        if (exactPlayerBrief != null && exactPlayerBrief.playerId != selfId) {
            playerId2FoundBriefMap[exactPlayerBrief.playerId] = exactPlayerBrief
        }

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
    suspend fun handleFriendRecommend(actor: FriendManagerActor, selfId: Long): FriendRecommendResp {
        ensureState(actor)
        val relationSnapshot = friendActorManager.callFriendActorRelationSnapshot(selfId)
        val excludeIds = hashSetOf(selfId)
        excludeIds.addAll(relationSnapshot.friendIdsList)
        excludeIds.addAll(relationSnapshot.sentApplyIdsList)
        excludeIds.addAll(relationSnapshot.receivedApplyIdsList)

        val playerId2CandidateBriefMap = linkedMapOf<Long, PlayerBrief>()
        for (brief in centerPlayerService.recentActivePlayers()) {
            if (brief.playerId !in excludeIds) {
                playerId2CandidateBriefMap[brief.playerId] = brief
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
