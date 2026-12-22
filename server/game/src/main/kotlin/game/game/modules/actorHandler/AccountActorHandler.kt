package game.game.modules.actorHandler

import game.game.modules.account.actor.AccountActor
import game.game.modules.player.actor.PlayerActor
import game.game.modules.session.actor.SessionActor
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.game.modules.account.AccountService
import game.game.modules.account.actor.AccountActorId
import game.game.modules.account.actor.AccountActorState
import game.rpc.proto.AccountCommitMigrateAnswer
import game.rpc.proto.AccountCommitMigrateAsk
import game.rpc.proto.AccountHeartbeatAnswer
import game.rpc.proto.AccountHeartbeatAsk
import game.rpc.proto.GameAccountLoginAnswer
import game.rpc.proto.GameAccountLoginAsk
import game.rpc.proto.GameAccountLogoutAnswer
import game.rpc.proto.GameAccountLogoutAsk
import game.rpc.proto.GameClientMsgAnswer
import game.rpc.proto.GameClientMsgAsk
import game.rpc.proto.GameKickAccountAnswer
import game.rpc.proto.GameKickAccountAsk

/*
 功能：AccountActor 的消息注册入口。
 */
class AccountActorHandler : IActorHandler {
    private val accountService: AccountService
        get() = SingletonFactory.getInst(AccountService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<AccountActorId, AccountActorState> {

            /*******************玩家请求*******************/

            //功能：（Game.SessionActor -> Game.AccountActor）为登录账号原子占位并绑定本地会话，重复登录时处理旧会话。
            protoRequestSpawn<GameAccountLoginAsk, GameAccountLoginAnswer> { actor, spawning ->
                accountService.handleAccountLogin(actor, this, spawning)
            }

            //功能：（Game.SessionActor -> Game.AccountActor）处理选服和角色登录，并将已登录角色的业务消息投递给 PlayerActor。
            protoRequest<GameClientMsgAsk, GameClientMsgAnswer> { actor ->
                accountService.dispatchAccountRequest(actor, this)
                GameClientMsgAnswer.newBuilder().setOk(true).build()
            }

            /*******************非玩家请求*******************/

            //功能：（Game.SessionActor -> Game.AccountActor）核对会话 ID 后将心跳转发至在线 PlayerActor。
            protoRequest<AccountHeartbeatAsk, AccountHeartbeatAnswer> { actor ->
                accountService.handleAccountHeartbeat(actor, this)
                AccountHeartbeatAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Game.SessionActor -> Game.AccountActor）核对本地会话 ID，释放对应账号占位并通知玩家下线。
            protoRequest<GameAccountLogoutAsk, GameAccountLogoutAnswer> { actor ->
                accountService.releaseAccountSession(actor, this)
                GameAccountLogoutAnswer.newBuilder().setOk(true).build()
            }

            //功能：（新 Game.AccountActor -> 旧 Game.AccountActor，或本机 Game.GameStart.stop -> Game.AccountActor）清理旧账号会话和占位，并通知 Game 踢下旧连接。
            protoRequest<GameKickAccountAsk, GameKickAccountAnswer> { actor ->
                accountService.performAccountLogout(actor, reason, message, kickClient = true)
                GameKickAccountAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Game.PlayerActor -> Game.AccountActor）永久迁服成功后原子改写账号当前归属区服 ID。
            protoRequest<AccountCommitMigrateAsk, AccountCommitMigrateAnswer> { actor ->
                accountService.handleAccountCommitMigrate(actor, this)
            }
        }
    }
}
