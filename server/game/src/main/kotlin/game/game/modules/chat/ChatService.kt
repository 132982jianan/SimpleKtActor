package game.game.modules.chat

import game.proto.WorldChatHistoryPush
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
import game.game.modules.player.model.Player
import game.proto.ChatChannel
import game.proto.ChatHistoryReq
import game.proto.ChatHistoryResp
import game.proto.ChatSendReq
import game.proto.ChatSendResp
import game.proto.ErrorCode
import game.proto.GameType
import game.rpc.proto.CenterChatHistoryAsk
import game.rpc.proto.CenterChatSendAsk

object ChatService : IService {
    private val eventService: EventService
        get() = SingletonFactory.getInst(EventService::class.java)

    override fun onInit() {
        eventService.register(PlayerSyncModuleDataEventData::class.java, this, ::onPlayerSyncModuleData)
    }

    private suspend fun onPlayerSyncModuleData(event: PlayerSyncModuleDataEventData) {
        if (event.login) {
            val request = ChatHistoryReq.newBuilder().setChannel(ChatChannel.ChatWorld).build()
            playerService.postToClient(event.player, WorldChatHistoryPush.newBuilder().setHistory(queryCenterHistory(event.player, request)).build())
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
    suspend fun handleChatHistory(player: Player, request: ChatHistoryReq) {
        when (request.channel) {
            ChatChannel.ChatRoom -> {
                when (player.activeGameType) {
                    GameType.GameDdz -> {
                        ddzService.handleDdzRoomChatHistory(player)
                    }
                    GameType.GameMahjong -> {
                        mjService.handleMjRoomChatHistory(player)
                    }
                    GameType.GameFishing -> {
                        fishService.handleFishRoomChatHistory(player)
                    }
                    GameType.GameMoba -> {
                        mobaService.handleMobaRoomChatHistory(player, ChatChannel.ChatRoom)
                    }
                    GameType.GameBall -> {
                        ballService.handleBallRoomChatHistory(player)
                    }
                    else -> {
                        gomokuService.handleGomokuRoomChatHistory(player)
                    }
                }
                return
            }
            ChatChannel.ChatTeam -> {
                mobaService.handleMobaRoomChatHistory(player, ChatChannel.ChatTeam)
                return
            }
            ChatChannel.ChatGuild -> {
                guildService.handleGuildChatHistory(player)
                return
            }
            else -> {
                // 世界频道和好友私聊由 Center 的 ChatActor 处理。
            }
        }

        playerService.postToClient(player, queryCenterHistory(player, request))
    }

    private suspend fun queryCenterHistory(player: Player, request: ChatHistoryReq): ChatHistoryResp {
        return Cluster.callCenter { stub ->
            stub.chatHistory(
                CenterChatHistoryAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRequest(request)
                    .build(),
            )
        }?.response ?: ChatHistoryResp.newBuilder().setCode(ErrorCode.ErrServerBusy).setChannel(request.channel).build()
    }

    /*
     功能：通过 Center 的 ChatSend RPC 处理发送世界或私聊聊天消息，将结果返回当前玩家。
     */
    suspend fun handleChatSend(player: Player, request: ChatSendReq) {
        when (request.channel) {
            ChatChannel.ChatRoom -> {
                when (player.activeGameType) {
                    GameType.GameDdz -> {
                        ddzService.handleDdzRoomChatSend(player, request)
                    }
                    GameType.GameMahjong -> {
                        mjService.handleMjRoomChatSend(player, request)
                    }
                    GameType.GameFishing -> {
                        fishService.handleFishRoomChatSend(player, request)
                    }
                    GameType.GameMoba -> {
                        mobaService.handleMobaRoomChatSend(player, request)
                    }
                    GameType.GameBall -> {
                        ballService.handleBallRoomChatSend(player, request)
                    }
                    else -> {
                        gomokuService.handleGomokuRoomChatSend(player, request)
                    }
                }
                return
            }
            ChatChannel.ChatTeam -> {
                mobaService.handleMobaRoomChatSend(player, request)
                return
            }
            ChatChannel.ChatGuild -> {
                guildService.handleGuildChatSend(player, request)
                return
            }
            else -> {
                // 世界频道和好友私聊由 Center 的 ChatActor 处理。
            }
        }

        val response = Cluster.callCenter { stub ->
            stub.chatSend(
                CenterChatSendAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRequest(request)
                    .build(),
            )
        }?.response ?: ChatSendResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, response)
    }
}
