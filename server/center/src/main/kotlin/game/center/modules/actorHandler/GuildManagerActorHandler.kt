package game.center.modules.actorHandler

import game.center.modules.guild.actor.GuildActor
import game.center.modules.guild.actor.GuildManagerActor
import game.common.actor.Actor
import game.center.modules.guild.GuildService
import game.center.modules.guild.actor.GuildManagerActorId
import game.center.modules.guild.actor.GuildManagerActorState
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.ActorAnswer
import game.rpc.proto.CenterGuildCreateAnswer
import game.rpc.proto.CenterGuildCreateAsk
import game.rpc.proto.CenterGuildListAnswer
import game.rpc.proto.CenterGuildListAsk
import game.rpc.proto.GuildCommitJoinAnswer
import game.rpc.proto.GuildCommitJoinAsk
import game.rpc.proto.GuildManagerInitAsk
import game.rpc.proto.GuildManagerSyncAnswer
import game.rpc.proto.GuildManagerSyncAsk
import game.rpc.proto.GuildPlayerLookupAnswer
import game.rpc.proto.GuildPlayerLookupAsk
import game.rpc.proto.GuildRecordApplyAnswer
import game.rpc.proto.GuildRecordApplyAsk

/*
 功能：GuildManagerActor 的消息注册入口。
 */
class GuildManagerActorHandler : IActorHandler {
    private val guildService: GuildService
        get() = SingletonFactory.getInst(GuildService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<GuildManagerActorId, GuildManagerActorState> {

            /*******************玩家请求*******************/

            //功能：（Game.PlayerActor -> Center.GuildManagerActor）创建公会。
            protoRequestSpawn<CenterGuildCreateAsk, CenterGuildCreateAnswer> { actor, _ ->
                if (!actor.hasState()) {
                    actor.state = GuildManagerActorState()
                }
                val response = guildService.handleGuildCreate(actor.state, playerId, request)
                CenterGuildCreateAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Center.GuildManagerActor）获取公会列表或搜索。
            protoRequestSpawn<CenterGuildListAsk, CenterGuildListAnswer> { actor, _ ->
                if (!actor.hasState()) {
                    actor.state = GuildManagerActorState()
                }
                val response = guildService.handleGuildList(actor.state, playerId, request)
                CenterGuildListAnswer.newBuilder().setResponse(response).build()
            }

            /*******************非玩家请求*******************/

            //功能：（Center.CenterStart.start -> Center.GuildManagerActor）读取数据库重建公会索引，并拉起已有公会的 Actor。
            protoRequestSpawn<GuildManagerInitAsk, ActorAnswer> { actor, _ ->
                guildService.handleGuildManagerInitIndex(actor)
            }

            //功能：（Game.PlayerActor -> Center.GuildService -> Center.GuildManagerActor）查询玩家所属公会的 ID 和名称，供上线同步及公会消息路由使用。
            protoRequestSpawn<GuildPlayerLookupAsk, GuildPlayerLookupAnswer> { actor, spawning ->
                guildService.handleGuildManagerLookupPlayerGuild(actor, this, spawning)
            }

            //功能：（Center.GuildActor -> Center.GuildManagerActor）校验玩家和目标公会，在全局索引中登记待审批的入会申请。
            protoRequestSpawn<GuildRecordApplyAsk, GuildRecordApplyAnswer> { actor, spawning ->
                guildService.handleGuildManagerRecordApply(actor, this, spawning)
            }

            //功能：（Center.GuildActor -> Center.GuildManagerActor）串行裁决入会资格，更新玩家归属并清理其他公会的待审批申请。
            protoRequestSpawn<GuildCommitJoinAsk, GuildCommitJoinAnswer> { actor, spawning ->
                guildService.handleGuildManagerCommitJoin(actor, this, spawning)
            }

            //功能：（Center.GuildActor -> Center.GuildManagerActor）将公会资料、成员离开或公会解散等变更同步到全局索引。
            protoRequestSpawn<GuildManagerSyncAsk, GuildManagerSyncAnswer> { actor, spawning ->
                guildService.handleGuildManagerSyncIndex(actor, this, spawning)
            }
        }
    }
}
