package game.game.modules.account

import game.game.modules.account.actor.AccountActor
import game.game.modules.player.actor.PlayerActor
import game.common.actor.Actor
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.account.manager.AccountActorManager
import game.game.modules.account.actor.AccountActorId
import game.game.modules.account.actor.AccountActorState
import game.proto.LogoutReason
import game.proto.PlayerLoginReq
import game.rpc.proto.AccountCommitMigrateAnswer
import game.rpc.proto.AccountCommitMigrateAsk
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
 功能：Game 账号领域的唯一对外服务入口，全部通信采用 Protobuf。
 */
object AccountService : IService {
    // 账号 Actor 生命周期与占位互踢管理器
    private val accountActorManager: AccountActorManager
        get() = SingletonFactory.getInst(AccountActorManager::class.java)

    /*
     功能：受理账号登录占位与跨服互踢。
     */
    suspend fun callAccountActorLogin(request: GameAccountLoginAsk): GameAccountLoginAnswer {
        return accountActorManager.callAccountActorLogin(request)
    }

    /*
     功能：受理账号断线或正常登出。
     */
    suspend fun callAccountActorLogout(request: GameAccountLogoutAsk): GameAccountLogoutAnswer {
        return accountActorManager.callAccountActorLogout(request)
    }

    /*
     功能：受理客户端上行消息并路由至选服或 PlayerService。
     */
    fun postAccountActorClientMsg(request: GameClientMsgAsk): GameClientMsgAnswer {
        return accountActorManager.postAccountActorClientMsg(request)
    }

    /*
     功能：收到已登录会话的心跳时，异步通知对应 AccountActor 转发给在线玩家。
     */
    fun postAccountActorHeartbeat(accountId: String, sessionId: Long) {
        accountActorManager.postAccountActorHeartbeat(accountId, sessionId)
    }

    /*
     功能：在 AccountActor 邮箱内校验会话并将心跳转发给已登录的 PlayerActor。
     */
    fun handleAccountHeartbeat(
        actor: AccountActor,
        req: AccountHeartbeatAsk,
    ) {
        accountActorManager.handleHeartbeat(actor, req)
    }

    /*
     功能：跨 Game 互踢旧在线账号。
     */
    suspend fun callAccountActorKick(request: GameKickAccountAsk): GameKickAccountAnswer {
        return accountActorManager.callAccountActorKick(request)
    }

    /*
     功能：停服时优雅关闭本节点全部在线账号与玩家会话。
     */
    suspend fun callAllAccountActorShutdown() {
        accountActorManager.callAllAccountActorShutdown()
    }

    /*
     功能：校验所选区服并通过玩家 Actor 登录角色。
     */
    suspend fun handlePlayerLogin(
        actor: AccountActor,
        request: PlayerLoginReq,
    ) {
        accountActorManager.handlePlayerLogin(actor, request)
    }

    /*
     功能：返回可进入的多区服列表（含本账号唯一角色的当前归属区服摘要）。
     */
    suspend fun handleSectorList(state: AccountActorState) {
        accountActorManager.handleSectorList(state)
    }

    /*
     功能：永久迁服成功后通知 AccountActor 原子改写账号所属区服。
     */
    suspend fun callAccountCommitMigrate(
        accountId: String,
        request: AccountCommitMigrateAsk,
    ): AccountCommitMigrateAnswer {
        return accountActorManager.callAccountCommitMigrate(accountId, request)
    }

    /*
     功能：在 AccountActor 邮箱内执行永久迁服的账号区服字段改写。
     */
    suspend fun handleAccountCommitMigrate(
        actor: AccountActor,
        request: AccountCommitMigrateAsk,
    ): AccountCommitMigrateAnswer {
        return accountActorManager.handleCommitMigrate(actor, request)
    }

    /*
     功能：在账号 Actor 邮箱内分发当前会话的玩家请求。
     */
    suspend fun dispatchAccountRequest(
        actor: AccountActor,
        req: GameClientMsgAsk,
    ) {
        accountActorManager.handleClientMsg(actor, req)
    }

    /*
     功能：校验账号登录并建立当前 Game 会话的账号绑定。
     */
    suspend fun handleAccountLogin(
        actor: AccountActor,
        req: GameAccountLoginAsk,
        spawning: Boolean,
    ): GameAccountLoginAnswer {
        return accountActorManager.handleLogin(actor, req, spawning)
    }

    /*
     功能：校验断开连接的会话，释放它持有的账号占位。
     */
    suspend fun releaseAccountSession(
        actor: AccountActor,
        req: GameAccountLogoutAsk,
    ) {
        accountActorManager.handleLogout(actor, req)
    }

    /*
     功能：等待玩家下线保存，释放账号占位并按退出原因处理连接。
     */
    suspend fun performAccountLogout(
        actor: AccountActor,
        reason: LogoutReason,
        message: String,
        kickClient: Boolean,
    ) {
        accountActorManager.performAccountLogout(actor, reason, message, kickClient)
    }
}
