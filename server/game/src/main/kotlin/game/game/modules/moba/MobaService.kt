package game.game.modules.moba

import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.moba.manager.MobaBattleProxyManager
import game.game.modules.moba.manager.MobaCustomLobbyProxyManager
import game.game.modules.moba.manager.MobaMatchProxyManager
import game.game.modules.moba.manager.MobaReplayManager
import game.game.modules.moba.manager.MobaSettleManager
import game.game.modules.player.actor.PlayerActor
import game.proto.ChatChannel
import game.proto.ChatSendReq
import game.proto.MobaCustomCreateReq
import game.proto.MobaCustomInviteReq
import game.proto.MobaCustomJoinReq
import game.proto.MobaCustomSettingReq
import game.proto.MobaCustomSwitchSeatReq
import game.proto.MobaFrameInputReq
import game.proto.MobaLoadProgressReq
import game.proto.MobaPickHeroReq
import game.proto.MobaReplayPlayReq
import game.proto.MobaReportResultReq
import game.proto.MobaStartBotReq
import game.proto.MobaStateHashReq
import game.proto.MobaSurrenderReq
import game.proto.MobaSyncFramesReq
import game.rpc.proto.GameMobaCustomLobbyLeftAsk
import game.rpc.proto.GameMobaInvitePushAsk
import game.rpc.proto.GameMobaMatchSuccessAsk
import game.rpc.proto.GameMobaSettleAnswer
import game.rpc.proto.GameMobaSettleAsk

/*
 功能：Game 节点 5v5 英雄峡谷（MOBA）领域唯一对外服务入口。
 */
object MobaService : IService {
    private val mobaMatchProxyManager: MobaMatchProxyManager
        get() = SingletonFactory.getInst(MobaMatchProxyManager::class.java)

    private val mobaCustomLobbyProxyManager: MobaCustomLobbyProxyManager
        get() = SingletonFactory.getInst(MobaCustomLobbyProxyManager::class.java)

    private val mobaBattleProxyManager: MobaBattleProxyManager
        get() = SingletonFactory.getInst(MobaBattleProxyManager::class.java)

    private val mobaSettleManager: MobaSettleManager
        get() = SingletonFactory.getInst(MobaSettleManager::class.java)

    private val mobaReplayManager: MobaReplayManager
        get() = SingletonFactory.getInst(MobaReplayManager::class.java)

    /*
     功能：处理查询英雄峡谷三模式配置、今日人机奖豆余次与排队人数请求。
     */
    suspend fun handleModeInfo(playerActor: PlayerActor) {
        mobaMatchProxyManager.handleModeInfo(playerActor)
    }

    /*
     功能：处理开启快速人机 1v9 对局请求。
     */
    suspend fun handleStartBot(playerActor: PlayerActor, mobaStartBotReq: MobaStartBotReq) {
        mobaMatchProxyManager.handleStartBot(playerActor, mobaStartBotReq)
    }

    /*
     功能：处理加入 5v5 真人公共匹配队列请求（含无锁预扣 50 豆）。
     */
    suspend fun handleMatchStart(playerActor: PlayerActor) {
        mobaMatchProxyManager.handleMatchStart(playerActor)
    }

    /*
     功能：处理取消 5v5 真人公共匹配请求（全额退还入场豆）。
     */
    suspend fun handleMatchCancel(playerActor: PlayerActor) {
        mobaMatchProxyManager.handleMatchCancel(playerActor)
    }

    /*
     功能：处理创建好友约战备战厅请求。
     */
    suspend fun handleCustomCreate(playerActor: PlayerActor, mobaCustomCreateReq: MobaCustomCreateReq) {
        mobaCustomLobbyProxyManager.handleCustomCreate(playerActor, mobaCustomCreateReq)
    }

    /*
     功能：处理邀请指定在线好友加入约战房请求。
     */
    suspend fun handleCustomInvite(playerActor: PlayerActor, mobaCustomInviteReq: MobaCustomInviteReq) {
        mobaCustomLobbyProxyManager.handleCustomInvite(playerActor, mobaCustomInviteReq)
    }

    /*
     功能：处理接受邀请或凭房号加入约战房请求。
     */
    suspend fun handleCustomJoin(playerActor: PlayerActor, mobaCustomJoinReq: MobaCustomJoinReq) {
        mobaCustomLobbyProxyManager.handleCustomJoin(playerActor, mobaCustomJoinReq)
    }

    /*
     功能：处理退出好友约战房请求。
     */
    suspend fun handleCustomLeave(playerActor: PlayerActor) {
        mobaCustomLobbyProxyManager.handleCustomLeave(playerActor)
    }

    /*
     功能：处理约战房内自由切换蓝红阵营席位请求。
     */
    suspend fun handleCustomSwitchSeat(playerActor: PlayerActor, mobaCustomSwitchSeatReq: MobaCustomSwitchSeatReq) {
        mobaCustomLobbyProxyManager.handleCustomSwitchSeat(playerActor, mobaCustomSwitchSeatReq)
    }

    /*
     功能：处理房主调整约战房 AI 难度、踢人或移交房主请求。
     */
    suspend fun handleCustomSetting(playerActor: PlayerActor, mobaCustomSettingReq: MobaCustomSettingReq) {
        mobaCustomLobbyProxyManager.handleCustomSetting(playerActor, mobaCustomSettingReq)
    }

    /*
     功能：处理房主启动好友约战（空位补 AI 进入盲选）请求。
     */
    suspend fun handleCustomStart(playerActor: PlayerActor) {
        mobaCustomLobbyProxyManager.handleCustomStart(playerActor)
    }

    /*
     功能：处理盲选阶段选择/锁定英雄与召唤师技能请求。
     */
    suspend fun handlePickHero(playerActor: PlayerActor, mobaPickHeroReq: MobaPickHeroReq) {
        mobaBattleProxyManager.handlePickHero(playerActor, mobaPickHeroReq)
    }

    /*
     功能：处理上报 3D 场景加载进度与就绪请求。
     */
    suspend fun handleLoadProgress(playerActor: PlayerActor, mobaLoadProgressReq: MobaLoadProgressReq) {
        mobaBattleProxyManager.handleLoadProgress(playerActor, mobaLoadProgressReq)
    }

    /*
     功能：处理局内提交确定性帧同步操作指令请求。
     */
    suspend fun handleFrameInput(playerActor: PlayerActor, mobaFrameInputReq: MobaFrameInputReq) {
        mobaBattleProxyManager.handleFrameInput(playerActor, mobaFrameInputReq)
    }

    /*
     功能：处理每 2 秒上报逻辑核状态哈希抽检请求。
     */
    suspend fun handleStateHash(playerActor: PlayerActor, mobaStateHashReq: MobaStateHashReq) {
        mobaBattleProxyManager.handleStateHash(playerActor, mobaStateHashReq)
    }

    /*
     功能：处理重连或丢包补帧的分页历史帧流拉取请求。
     */
    suspend fun handleSyncFrames(playerActor: PlayerActor, mobaSyncFramesReq: MobaSyncFramesReq) {
        mobaBattleProxyManager.handleSyncFrames(playerActor, mobaSyncFramesReq)
    }

    /*
     功能：处理发起投降、投降表决或快速人机主动认输请求。
     */
    suspend fun handleSurrender(playerActor: PlayerActor, mobaSurrenderReq: MobaSurrenderReq) {
        mobaBattleProxyManager.handleSurrender(playerActor, mobaSurrenderReq)
    }

    /*
     功能：处理客户端终局战果与 KDA 上报请求。
     */
    suspend fun handleReportResult(playerActor: PlayerActor, mobaReportResultReq: MobaReportResultReq) {
        mobaBattleProxyManager.handleReportResult(playerActor, mobaReportResultReq)
    }

    /*
     功能：处理查询本人 72 小时英雄峡谷对局历史摘要请求。
     */
    suspend fun handleReplayList(playerActor: PlayerActor) {
        mobaReplayManager.handleReplayList(playerActor)
    }

    /*
     功能：处理拉取单局英雄峡谷完整帧同步回放请求。
     */
    suspend fun handleReplayPlay(playerActor: PlayerActor, mobaReplayPlayReq: MobaReplayPlayReq) {
        mobaReplayManager.handleReplayPlay(playerActor, mobaReplayPlayReq)
    }

    /*
     功能：处理英雄峡谷房间或约战备战厅的聊天历史查询（支持全员与队内频道）。
     */
    suspend fun handleMobaRoomChatHistory(playerActor: PlayerActor, chatChannel: ChatChannel) {
        mobaBattleProxyManager.handleRoomChatHistory(playerActor, chatChannel)
    }

    /*
     功能：处理英雄峡谷房间或约战备战厅的聊天发送（支持全员与队内频道）。
     */
    suspend fun handleMobaRoomChatSend(playerActor: PlayerActor, chatSendReq: ChatSendReq) {
        mobaBattleProxyManager.handleRoomChatSend(playerActor, chatSendReq)
    }

    // ==================== PlayerActor 邮箱内非玩家通知处理 ====================

    /*
     功能：在 PlayerActor 邮箱内为玩家绑定匹配/人机/约战开局的英雄峡谷房间。
     */
    fun applyMobaMatchAssignment(playerActor: PlayerActor, gameMobaMatchSuccessAsk: GameMobaMatchSuccessAsk) {
        mobaMatchProxyManager.applyMobaMatchAssignment(playerActor, gameMobaMatchSuccessAsk)
    }

    /*
     功能：在 PlayerActor 邮箱内串行执行在线玩家的英雄峡谷终局结算。
     */
    suspend fun applyOnlineMobaSettlement(
        playerActor: PlayerActor,
        gameMobaSettleAsk: GameMobaSettleAsk,
    ): GameMobaSettleAnswer {
        return mobaSettleManager.applyOnlineMobaSettlement(playerActor, gameMobaSettleAsk)
    }

    /*
     功能：离线玩家英雄峡谷终局结算兜底落库。
     */
    suspend fun applyOfflineMobaSettlement(gameMobaSettleAsk: GameMobaSettleAsk): GameMobaSettleAnswer {
        return mobaSettleManager.applyOfflineMobaSettlement(gameMobaSettleAsk)
    }

    /*
     功能：在 PlayerActor 邮箱内向目标好友推送 5v5 约战邀请弹窗。
     */
    fun applyCustomInvitePush(playerActor: PlayerActor, gameMobaInvitePushAsk: GameMobaInvitePushAsk) {
        mobaCustomLobbyProxyManager.applyCustomInvitePush(playerActor, gameMobaInvitePushAsk)
    }

    /*
     功能：在 PlayerActor 邮箱内处理被请出或约战房解散，清理本地约战状态。
     */
    fun applyCustomLobbyLeft(playerActor: PlayerActor, gameMobaCustomLobbyLeftAsk: GameMobaCustomLobbyLeftAsk) {
        mobaCustomLobbyProxyManager.applyCustomLobbyLeft(playerActor, gameMobaCustomLobbyLeftAsk)
    }
}
