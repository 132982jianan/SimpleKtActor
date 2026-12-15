package game.slg.modules.rally

import game.common.actor.ActorManagerService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.SlgRallyInfo
import game.rpc.proto.SlgCreateRallyAnswer
import game.rpc.proto.SlgCreateRallyAsk
import game.rpc.proto.SlgJoinRallyAnswer
import game.rpc.proto.SlgJoinRallyAsk
import game.rpc.proto.SlgRallyCancelAsk
import game.rpc.proto.SlgRallyMemberArrivedAsk
import game.rpc.proto.SlgRallyTickAsk
import game.slg.modules.rally.actor.SlgRallyActor
import game.slg.modules.rally.actor.SlgRallyActorId
import game.slg.modules.rally.manager.SlgRallyManager

/*
 功能：SLG 联盟集结域对外唯一门面服务。
 */
class SlgRallyService : IService {
    private val rallyManager: SlgRallyManager
        get() = SingletonFactory.getInst(SlgRallyManager::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    /*
     功能：返回当前活跃集结总数。
     */
    fun getActiveRallyCount(): Int {
        return rallyManager.getActiveRallyCount()
    }

    /*
     功能：查询指定联盟当前活跃集结列表。
     */
    fun listRalliesByGuild(guildId: Long): List<SlgRallyInfo> {
        return rallyManager.listRalliesByGuild(guildId)
    }

    /*
     功能：统计指定玩家当前参与的活跃集结数。
     */
    fun countPlayerActiveRallies(playerId: Long): Int {
        return rallyManager.countPlayerActiveRallies(playerId)
    }

    /*
     功能：发起一场联盟集结。
     */
    suspend fun createRally(ask: SlgCreateRallyAsk): SlgCreateRallyAnswer {
        return rallyManager.createRally(ask)
    }

    /*
     功能：申请加入指定联盟集结。
     */
    suspend fun joinRally(ask: SlgJoinRallyAsk): SlgJoinRallyAnswer {
        return rallyManager.joinRally(ask)
    }

    /*
     功能：通知 SlgRallyActor 成员汇合部队已抵达队长主城。
     */
    fun postMemberArrived(rallyId: Long, playerId: Long, troopId: Long) {
        actorManagerService.postProto(
            SlgRallyActorId(rallyId),
            SlgRallyMemberArrivedAsk.newBuilder()
                .setRallyId(rallyId)
                .setPlayerId(playerId)
                .setTroopId(troopId)
                .build(),
        )
    }

    /*
     功能：在 SlgRallyActor 邮箱内处理成员加入请求。
     */
    suspend fun handleJoinRallyInActor(actor: SlgRallyActor, ask: SlgJoinRallyAsk): SlgJoinRallyAnswer {
        return rallyManager.handleJoinRallyInActor(actor, ask)
    }

    /*
     功能：在 SlgRallyActor 邮箱内处理成员汇合抵达。
     */
    suspend fun handleMemberArrived(actor: SlgRallyActor, ask: SlgRallyMemberArrivedAsk) {
        rallyManager.handleMemberArrived(actor, ask)
    }

    /*
     功能：在 SlgRallyActor 邮箱内处理集结倒计时发车。
     */
    suspend fun handleLaunchTick(actor: SlgRallyActor, ask: SlgRallyTickAsk) {
        rallyManager.handleLaunchTick(actor, ask)
    }

    /*
     功能：在 SlgRallyActor 邮箱内处理集结解散。
     */
    suspend fun handleCancel(actor: SlgRallyActor, ask: SlgRallyCancelAsk) {
        rallyManager.handleCancel(actor, ask)
    }

    /*
     功能：停服时解散所有待发集结。
     */
    suspend fun cancelAllRalliesForShutdown(reason: String) {
        rallyManager.cancelAllRalliesForShutdown(reason)
    }
}
