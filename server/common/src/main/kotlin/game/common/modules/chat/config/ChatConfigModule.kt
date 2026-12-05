package game.common.modules.chat.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.Tables

/** 各聊天频道共用的消息长度和历史条数限制配置。 */
object ChatConfigModule : IConfigModule {
    // 聊天频道内存保留历史条数
    @Volatile
    var chatHistoryLimit: Int = 0
        private set

    // 单条聊天内容最大字符数
    @Volatile
    var chatMaxContentLen: Int = 0
        private set

    override fun loadConfig(tables: Tables) {
        val globalConfig = tables.tbGlobalConfig.data()
        val chatHistoryLimitTmp = globalConfig.chatHistoryLimit
        val chatMaxContentLenTmp = globalConfig.chatMaxContentLen
        require(chatMaxContentLenTmp >= 0 && chatHistoryLimitTmp >= 0) {
            "聊天长度和历史条数不能为负"
        }
        chatHistoryLimit = chatHistoryLimitTmp
        chatMaxContentLen = chatMaxContentLenTmp
    }
}
