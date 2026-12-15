package game.common.db

import game.common.mongo.DbDocument
import kotlinx.serialization.Serializable

/**
 * SLG 大地图持久化静态实体文档（集合名：SlgMapObj），包含玩家主城、资源田、野怪、精英Boss、联盟旗帜/要塞、关隘、圣坛、王座与遗迹。
 */
@Serializable
data class DbSlgMapObj(
    override val _id: Long,
    val mapId: Int,
    val regionX: Int,
    val regionY: Int,
    val objType: Int,
    val configId: Int,
    val x: Int,
    val y: Int,
    val footprint: Int = 1,
    val level: Int = 1,
    val name: String = "",
    val ownerPlayerId: Long = 0L,
    val ownerName: String = "",
    val guildId: Long = 0L,
    val guildName: String = "",
    val homeSectorId: Int = 1,
    val power: Long = 0L,
    val shieldEndTimeMs: Long = 0L,
    val wallHp: Int = 5000,
    val maxWallHp: Int = 5000,
    val burnEndTimeMs: Long = 0L,
    val crossShadow: Boolean = false,
    val remainResource: Long = 0L,
    val totalResource: Long = 0L,
    val garrisonTroops: Int = 0,
    val maxGarrisonTroops: Int = 0,
    val buildProgressPermille: Int = 1000,
    val occupyStartMs: Long = 0L,
    val gatheringTroopId: Long = 0L,
) : DbDocument<Long>
