package game.common.log

import org.apache.logging.log4j.LogManager
import org.apache.logging.log4j.core.LoggerContext

/*
 功能：按节点进程名动态重配置 Log4j2 日志输出文件。
 */
object Log4j2 {
    /*
     功能：设置 logFile 系统属性并刷新 Log4j2 上下文。
     */
    fun reconfigure(logFileName: String) {
        System.setProperty("logFile", logFileName)
        val context = LogManager.getContext(false)
        if (context is LoggerContext) {
            context.reconfigure()
        }
    }
}
