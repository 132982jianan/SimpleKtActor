package game.game.modules.moba

import game.common.actor.Actor
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.moba.manager.MobaBattleProxyManager
import game.game.modules.moba.manager.MobaCustomLobbyProxyManager
import game.game.modules.moba.manager.MobaMatchProxyManager
import game.game.modules.moba.manager.MobaReplayManager
import game.game.modules.moba.manager.MobaSettleManager
import game.game.modules.player.model.Player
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
    suspend fun handleModeInfo(player: Player) {
        mobaMatchProxyManager.handleModeInfo(player)
    }

    /*
     功能：处理开启快速人机 1v9 对局请求。
     */
    suspend fun handleStartBot(player: Player, mobaStartBotReq: MobaStartBotReq) {
        mobaMatchProxyManager.handleStartBot(player, mobaStartBotReq)
    }

    /*
     功能：处理加入 5v5 真人公共匹配队列请求（含无锁预扣 50 豆）。
     */
    suspend fun handleMatchStart(player: Player) {
        mobaMatchProxyManager.handleMatchStart(player)
    }

    /*
     功能：处理取消 5v5 真人公共匹配请求（全额退还入场豆）。
     */
    suspend fun handleMatchCancel(player: Player) {
        mobaMatchProxyManager.handleMatchCancel(player)
    }

    /*
     功能：处理创建好友约战备战厅请求。
     */
    suspend fun handleCustomCreate(player: Player, mobaCustomCreateReq: MobaCustomCreateReq) {
        mobaCustomLobbyProxyManager.handleCustomCreate(player, mobaCustomCreateReq)
    }

    /*
     功能：处理邀请指定在线好友加入约战房请求。
     */
    suspend fun handleCustomInvite(player: Player, mobaCustomInviteReq: MobaCustomInviteReq) {
        mobaCustomLobbyProxyManager.handleCustomInvite(player, mobaCustomInviteReq)
    }

    /*
     功能：处理接受邀请或凭房号加入约战房请求。
     */
    suspend fun handleCustomJoin(player: Player, mobaCustomJoinReq: MobaCustomJoinReq) {
        mobaCustomLobbyProxyManager.handleCustomJoin(player, mobaCustomJoinReq)
    }

    /*
     功能：处理退出好友约战房请求。
     */
    suspend fun handleCustomLeave(player: Player) {
        mobaCustomLobbyProxyManager.handleCustomLeave(player)
    }

    /*
     功能：处理约战房内自由切换蓝红阵营席位请求。
     */
    suspend fun handleCustomSwitchSeat(player: Player, mobaCustomSwitchSeatReq: MobaCustomSwitchSeatReq) {
        mobaCustomLobbyProxyManager.handleCustomSwitchSeat(player, mobaCustomSwitchSeatReq)
    }

    /*
     功能：处理房主调整约战房 AI 难度、踢人或移交房主请求。
     */
    suspend fun handleCustomSetting(player: Player, mobaCustomSettingReq: MobaCustomSettingReq) {
        mobaCustomLobbyProxyManager.handleCustomSetting(player, mobaCustomSettingReq)
    }

    /*
     功能：处理房主启动好友约战（空位补 AI 进入盲选）请求。
     */
    suspend fun handleCustomStart(player: Player) {
        mobaCustomLobbyProxyManager.handleCustomStart(player)
    }

    /*
     功能：处理盲选阶段选择/锁定英雄与召唤师技能请求。
     */
    suspend fun handlePickHero(player: Player, mobaPickHeroReq: MobaPickHeroReq) {
        mobaBattleProxyManager.handlePickHero(player, mobaPickHeroReq)
    }

    /*
     功能：处理上报 3D 场景加载进度与就绪请求。
     */
    suspend fun handleLoadProgress(player: Player, mobaLoadProgressReq: MobaLoadProgressReq) {
        mobaBattleProxyManager.handleLoadProgress(player, mobaLoadProgressReq)
    }

    /*
     功能：处理局内提交确定性帧同步操作指令请求。
     */
    suspend fun handleFrameInput(player: Player, mobaFrameInputReq: MobaFrameInputReq) {
        mobaBattleProxyManager.handleFrameInput(player, mobaFrameInputReq)
    }

    /*
     功能：处理每 2 秒上报逻辑核状态哈希抽检请求。
     */
    suspend fun handleStateHash(player: Player, mobaStateHashReq: MobaStateHashReq) {
        mobaBattleProxyManager.handleStateHash(player, mobaStateHashReq)
    }

    /*
     功能：处理重连或丢包补帧的分页历史帧流拉取请求。
     */
    suspend fun handleSyncFrames(player: Player, mobaSyncFramesReq: MobaSyncFramesReq) {
        mobaBattleProxyManager.handleSyncFrames(player, mobaSyncFramesReq)
    }

    /*
     功能：处理发起投降、投降表决或快速人机主动认输请求。
     */
    suspend fun handleSurrender(player: Player, mobaSurrenderReq: MobaSurrenderReq) {
        mobaBattleProxyManager.handleSurrender(player, mobaSurrenderReq)
    }

    /*
     功能：处理客户端终局战果与 KDA 上报请求。
     */
    suspend fun handleReportResult(player: Player, mobaReportResultReq: MobaReportResultReq) {
        mobaBattleProxyManager.handleReportResult(player, mobaReportResultReq)
    }

    /*
     功能：处理查询本人 72 小时英雄峡谷对局历史摘要请求。
     */
    suspend fun handleReplayList(player: Player) {
        mobaReplayManager.handleReplayList(player)
    }

    /*
     功能：处理拉取单局英雄峡谷完整帧同步回放请求。
     */
    suspend fun handleReplayPlay(player: Player, mobaReplayPlayReq: MobaReplayPlayReq) {
        mobaReplayManager.handleReplayPlay(player, mobaReplayPlayReq)
    }

    /*
     功能：处理英雄峡谷房间或约战备战厅的聊天历史查询（支持全员与队内频道）。
     */
    suspend fun handleMobaRoomChatHistory(player: Player, chatChannel: ChatChannel) {
        mobaBattleProxyManager.handleRoomChatHistory(player, chatChannel)
    }

    /*
     功能：处理英雄峡谷房间或约战备战厅的聊天发送（支持全员与队内频道）。
     */
    suspend fun handleMobaRoomChatSend(player: Player, chatSendReq: ChatSendReq) {
        mobaBattleProxyManager.handleRoomChatSend(player, chatSendReq)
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
