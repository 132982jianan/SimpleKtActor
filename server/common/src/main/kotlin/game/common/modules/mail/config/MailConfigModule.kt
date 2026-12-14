package game.common.modules.mail.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.MailTemplateConfig
import game.common.xls.Tables

/*
 功能：通用邮件系统配置模块（MailTemplateConfig.xlsx 与 GlobalConfig 邮件容量/过期天数），启动与热重载共用同一套加载校验。
 */
object MailConfigModule : IConfigModule {
    const val TEMPLATE_WELCOME_NEW_PLAYER = "welcome_new_player"
    const val TEMPLATE_BALL_OFFLINE_SETTLE = "ball_offline_settle"
    const val TEMPLATE_BALL_SHUTDOWN_REFUND = "ball_shutdown_refund"
    const val TEMPLATE_GM_CUSTOM = "gm_custom"

    // 模板 Key -> 邮件模板配置
    @Volatile
    var templateKey2ConfigMap: Map<String, MailTemplateConfig> = emptyMap()
        private set

    // 单人收件箱最大容量上限（默认 100 封）
    @Volatile
    var maxInboxCount: Int = 100
        private set

    // 邮件默认有效天数（默认 30 天）
    @Volatile
    var defaultExpireDays: Int = 30
        private set

    override fun loadConfig(tables: Tables) {
        val templateList = tables.tbMailTemplateConfig.dataList
        require(templateList.isNotEmpty()) { "邮件模板配置表 MailTemplateConfig 不能为空" }
        require(templateList.map { it.templateKey }.distinct().size == templateList.size) {
            "邮件模板配置存在重复 templateKey"
        }

        val templateKey2ConfigMapTmp = LinkedHashMap<String, MailTemplateConfig>(templateList.size)
        for (templateConfig in templateList) {
            require(
                templateConfig.templateKey.isNotBlank() &&
                    templateConfig.defaultTitle.isNotBlank() &&
                    templateConfig.defaultContent.isNotBlank() &&
                    templateConfig.expireDays in 1..365,
            ) {
                "邮件模板配置非法: templateKey=${templateConfig.templateKey}"
            }
            templateKey2ConfigMapTmp[templateConfig.templateKey] = templateConfig
        }

        val globalConfig = tables.tbGlobalConfig.data()
        val maxInboxCountTmp = globalConfig.mailMaxInboxCount
        val defaultExpireDaysTmp = globalConfig.mailDefaultExpireDays
        require(maxInboxCountTmp in 10..500) { "个人邮箱上限配置非法: $maxInboxCountTmp" }
        require(defaultExpireDaysTmp in 1..365) { "邮件默认有效天数配置非法: $defaultExpireDaysTmp" }

        templateKey2ConfigMap = templateKey2ConfigMapTmp
        maxInboxCount = maxInboxCountTmp
        defaultExpireDays = defaultExpireDaysTmp
    }

    /*
     功能：按模板 Key 获取系统邮件模板配置。
     */
    fun getTemplate(templateKey: String): MailTemplateConfig? {
        return templateKey2ConfigMap[templateKey]
    }
}
