package game.game.modules.chat

import game.common.modules.event.EventService
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.ball.BallService
import game.game.modules.ddz.DdzService
import game.game.modules.event.model.PlayerSyncModuleDataEventData
import game.game.modules.fish.FishService
import game.game.modules.gomoku.GomokuService
import game.game.modules.guild.GuildService
import game.game.modules.mj.MjService
import game.game.modules.moba.MobaService
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
import game.game.modules.player.actor.PlayerActorState
import game.proto.ChatChannel
import game.proto.ChatHistoryReq
import game.proto.ChatHistoryResp
import game.proto.ChatSendReq
import game.proto.ChatSendResp
import game.proto.ErrorCode
import game.proto.GameType
import game.proto.WorldChatHistoryPush
import game.rpc.proto.CenterChatHistoryAsk
import game.rpc.proto.CenterChatSendAsk

/*
 功能：聊天领域入口服务，按频道将聊天历史与发送请求路由至对应房间服、公会或 Center 服务。
 */
object ChatService : IService {
    private val eventService: EventService
        get() = SingletonFactory.getInst(EventService::class.java)

    override fun onInit() {
        eventService.register(PlayerSyncModuleDataEventData::class.java, this, ::onPlayerSyncModuleData)
    }

    private suspend fun onPlayerSyncModuleData(playerSyncModuleDataEventData: PlayerSyncModuleDataEventData) {
        if (playerSyncModuleDataEventData.login) {
            val playerActorState = playerSyncModuleDataEventData.playerActorState
            val chatHistoryReq = ChatHistoryReq.newBuilder().setChannel(ChatChannel.ChatWorld).build()
            playerService.postToClient(
                playerActorState,
                WorldChatHistoryPush.newBuilder()
                    .setHistory(queryCenterHistory(playerActorState, chatHistoryReq))
                    .build(),
            )
        }
    }

    private val guildService: GuildService
        get() = SingletonFactory.getInst(GuildService::class.java)

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private val gomokuService: GomokuService
        get() = SingletonFactory.getInst(GomokuService::class.java)

    private val ddzService: DdzService
        get() = SingletonFactory.getInst(DdzService::class.java)

    private val mjService: MjService
        get() = SingletonFactory.getInst(MjService::class.java)

    private val fishService: FishService
        get() = SingletonFactory.getInst(FishService::class.java)

    private val mobaService: MobaService
        get() = SingletonFactory.getInst(MobaService::class.java)

    private val ballService: BallService
        get() = SingletonFactory.getInst(BallService::class.java)

    /*
     功能：通过 Center 的 ChatHistory RPC 处理读取世界或私聊聊天历史，将结果返回当前玩家。
     */
    suspend fun handleChatHistory(playerActor: PlayerActor, chatHistoryReq: ChatHistoryReq) {
        // 1. 按频道将房间、队伍与公会聊天历史查询路由至对应子服务
        val playerActorState = playerActor.state
        when (chatHistoryReq.channel) {
            ChatChannel.ChatRoom -> {
                when (playerActorState.activeGameType) {
                    GameType.GameDdz -> {
                        ddzService.handleDdzRoomChatHistory(playerActor)
                    }
                    GameType.GameMahjong -> {
                        mjService.handleMjRoomChatHistory(playerActor)
                    }
                    GameType.GameFishing -> {
                        fishService.handleFishRoomChatHistory(playerActor)
                    }
                    GameType.GameMoba -> {
                        mobaService.handleMobaRoomChatHistory(playerActor, ChatChannel.ChatRoom)
                    }
                    GameType.GameBall -> {
                        ballService.handleBallRoomChatHistory(playerActor)
                    }
                    else -> {
                        gomokuService.handleGomokuRoomChatHistory(playerActor)
                    }
                }
                return
            }
            ChatChannel.ChatTeam -> {
                mobaService.handleMobaRoomChatHistory(playerActor, ChatChannel.ChatTeam)
                return
            }
            ChatChannel.ChatGuild -> {
                guildService.handleGuildChatHistory(playerActor)
                return
            }
            else -> {
                // 世界频道和好友私聊由 Center 的 ChatActor 处理。
            }
        }

        // 2. 世界与私聊频道统一向 Center 拉取历史记录并回发客户端
        playerService.postToClient(playerActorState, queryCenterHistory(playerActorState, chatHistoryReq))
    }

    private suspend fun queryCenterHistory(playerActorState: PlayerActorState, chatHistoryReq: ChatHistoryReq): ChatHistoryResp {
        return Cluster.callCenter { stub ->
            stub.chatHistory(
                CenterChatHistoryAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(chatHistoryReq)
                    .build(),
            )
        }?.response ?: ChatHistoryResp.newBuilder().setCode(ErrorCode.ErrServerBusy).setChannel(chatHistoryReq.channel).build()
    }

    /*
     功能：通过 Center 的 ChatSend RPC 处理发送世界或私聊聊天消息，将结果返回当前玩家。
     */
    suspend fun handleChatSend(playerActor: PlayerActor, chatSendReq: ChatSendReq) {
        // 1. 按频道将房间、队伍与公会聊天发送请求路由至对应子服务
        val playerActorState = playerActor.state
        when (chatSendReq.channel) {
            ChatChannel.ChatRoom -> {
                when (playerActorState.activeGameType) {
                    GameType.GameDdz -> {
                        ddzService.handleDdzRoomChatSend(playerActor, chatSendReq)
                    }
                    GameType.GameMahjong -> {
                        mjService.handleMjRoomChatSend(playerActor, chatSendReq)
                    }
                    GameType.GameFishing -> {
                        fishService.handleFishRoomChatSend(playerActor, chatSendReq)
                    }
                    GameType.GameMoba -> {
                        mobaService.handleMobaRoomChatSend(playerActor, chatSendReq)
                    }
                    GameType.GameBall -> {
                        ballService.handleBallRoomChatSend(playerActor, chatSendReq)
                    }
                    else -> {
                        gomokuService.handleGomokuRoomChatSend(playerActor, chatSendReq)
                    }
                }
                return
            }
            ChatChannel.ChatTeam -> {
                mobaService.handleMobaRoomChatSend(playerActor, chatSendReq)
                return
            }
            ChatChannel.ChatGuild -> {
                guildService.handleGuildChatSend(playerActor, chatSendReq)
                return
            }
            else -> {
                // 世界频道和好友私聊由 Center 的 ChatActor 处理。
            }
        }

        // 2. 世界与私聊频道转发至 Center 处理并回发发送结果
        val chatSendResp = Cluster.callCenter { stub ->
            stub.chatSend(
                CenterChatSendAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(chatSendReq)
                    .build(),
            )
        }?.response ?: ChatSendResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, chatSendResp)
    }
}
