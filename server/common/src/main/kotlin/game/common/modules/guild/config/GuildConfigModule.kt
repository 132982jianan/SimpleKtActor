package game.common.modules.guild.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.Tables

/** 公会名称长度与成员上限配置。 */
object GuildConfigModule : IConfigModule {
    // 公会名称允许字符长度区间
    @Volatile
    var nameLength: IntRange = IntRange.EMPTY
        private set

    // 公会默认成员人数上限
    @Volatile
    var maxMembers: Int = 0
        private set

    override fun loadConfig(tables: Tables) {
        val globalConfig = tables.tbGlobalConfig.data()
        val nameLengthTmp = globalConfig.guildNameMinLen..globalConfig.guildNameMaxLen
        val maxMembersTmp = globalConfig.guildMaxMembers
        require(!nameLengthTmp.isEmpty()) {
            "公会名称长度下限不能大于上限"
        }
        nameLength = nameLengthTmp
        maxMembers = maxMembersTmp
    }
}
