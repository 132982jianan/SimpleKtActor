package game.game.modules.player.manager

import game.common.mongo.Db
import game.common.service.IService
import game.rpc.proto.GameGuildChangedAsk

/*
 功能：离线玩家数据兜底管理器，负责离线公会归属更新。
 */
object PlayerOfflineManager : IService {
    /*
     功能：离线玩家公会归属变更落库同步。
     */
    suspend fun updateOfflineGuild(gameGuildChangedAsk: GameGuildChangedAsk) {
        val offlinePlayer = Db.dbPlayer.findOne(gameGuildChangedAsk.playerId) ?: return
        Db.dbPlayer.replace(
            offlinePlayer.copy(
                guildId = gameGuildChangedAsk.guildId,
                guildName = gameGuildChangedAsk.guildName,
            ),
        )
    }
}
