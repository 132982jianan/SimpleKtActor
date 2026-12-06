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
    suspend fun updateOfflineGuild(request: GameGuildChangedAsk) {
        val offlinePlayer = Db.dbPlayer.findOne(request.playerId) ?: return
        Db.dbPlayer.replace(
            offlinePlayer.copy(
                guildId = request.guildId,
                guildName = request.guildName,
            ),
        )
    }
}
