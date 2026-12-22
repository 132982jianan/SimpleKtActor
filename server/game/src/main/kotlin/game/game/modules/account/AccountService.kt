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
    suspend fun callAccountActorLogin(gameAccountLoginAsk: GameAccountLoginAsk): GameAccountLoginAnswer {
        return accountActorManager.callAccountActorLogin(gameAccountLoginAsk)
    }

    /*
     功能：受理账号断线或正常登出。
     */
    suspend fun callAccountActorLogout(gameAccountLogoutAsk: GameAccountLogoutAsk): GameAccountLogoutAnswer {
        return accountActorManager.callAccountActorLogout(gameAccountLogoutAsk)
    }

    /*
     功能：受理客户端上行消息并路由至选服或 PlayerService。
     */
    fun postAccountActorClientMsg(gameClientMsgAsk: GameClientMsgAsk): GameClientMsgAnswer {
        return accountActorManager.postAccountActorClientMsg(gameClientMsgAsk)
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
        accountActor: AccountActor,
        accountHeartbeatAsk: AccountHeartbeatAsk,
    ) {
        accountActorManager.handleHeartbeat(accountActor, accountHeartbeatAsk)
    }

    /*
     功能：跨 Game 互踢旧在线账号。
     */
    suspend fun callAccountActorKick(gameKickAccountAsk: GameKickAccountAsk): GameKickAccountAnswer {
        return accountActorManager.callAccountActorKick(gameKickAccountAsk)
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
        accountActor: AccountActor,
        playerLoginReq: PlayerLoginReq,
    ) {
        accountActorManager.handlePlayerLogin(accountActor, playerLoginReq)
    }

    /*
     功能：返回可进入的多区服列表（含本账号唯一角色的当前归属区服摘要）。
     */
    suspend fun handleSectorList(accountActorState: AccountActorState) {
        accountActorManager.handleSectorList(accountActorState)
    }

    /*
     功能：永久迁服成功后通知 AccountActor 原子改写账号所属区服。
     */
    suspend fun callAccountCommitMigrate(
        accountId: String,
        accountCommitMigrateAsk: AccountCommitMigrateAsk,
    ): AccountCommitMigrateAnswer {
        return accountActorManager.callAccountCommitMigrate(accountId, accountCommitMigrateAsk)
    }

    /*
     功能：在 AccountActor 邮箱内执行永久迁服的账号区服字段改写。
     */
    suspend fun handleAccountCommitMigrate(
        accountActor: AccountActor,
        accountCommitMigrateAsk: AccountCommitMigrateAsk,
    ): AccountCommitMigrateAnswer {
        return accountActorManager.handleCommitMigrate(accountActor, accountCommitMigrateAsk)
    }

    /*
     功能：在账号 Actor 邮箱内分发当前会话的玩家请求。
     */
    suspend fun dispatchAccountRequest(
        accountActor: AccountActor,
        gameClientMsgAsk: GameClientMsgAsk,
    ) {
        accountActorManager.handleClientMsg(accountActor, gameClientMsgAsk)
    }

    /*
     功能：校验账号登录并建立当前 Game 会话的账号绑定。
     */
    suspend fun handleAccountLogin(
        accountActor: AccountActor,
        gameAccountLoginAsk: GameAccountLoginAsk,
        spawning: Boolean,
    ): GameAccountLoginAnswer {
        return accountActorManager.handleLogin(accountActor, gameAccountLoginAsk, spawning)
    }

    /*
     功能：校验断开连接的会话，释放它持有的账号占位。
     */
    suspend fun releaseAccountSession(
        accountActor: AccountActor,
        gameAccountLogoutAsk: GameAccountLogoutAsk,
    ) {
        accountActorManager.handleLogout(accountActor, gameAccountLogoutAsk)
    }

    /*
     功能：等待玩家下线保存，释放账号占位并按退出原因处理连接。
     */
    suspend fun performAccountLogout(
        accountActor: AccountActor,
        reason: LogoutReason,
        message: String,
        kickClient: Boolean,
    ) {
        accountActorManager.performAccountLogout(accountActor, reason, message, kickClient)
    }
}
