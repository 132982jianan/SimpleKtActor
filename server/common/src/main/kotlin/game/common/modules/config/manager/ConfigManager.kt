package game.common.modules.config.manager

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import game.common.modules.config.model.IConfigModule
import game.common.modules.config.registry.ModuleConfigRegistry
import game.common.service.IService
import game.common.xls.Tables
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException

/*
 功能：管理 Luban 配置表的首次加载、热重载与失败回滚。
 */
class ConfigManager(private val jsonLoader: Tables.IJsonLoader = Tables.IJsonLoader(::readTable)) : IService {
    private val logger = KotlinLogging.logger {}
    private val reloadMutex = Mutex()
    private lateinit var configModules: List<IConfigModule>
    private lateinit var lubanTables: Tables

    /*
     功能：读取 Luban 配置表并交给发现的各领域配置模块。
     */
    suspend fun load() {
        reloadMutex.withLock {
            val modulesTmp = ModuleConfigRegistry.scan()
            val tablesTmp = readTables()
            for (module in modulesTmp) {
                module.loadConfig(tablesTmp)
            }
            configModules = modulesTmp
            lubanTables = tablesTmp
            logger.info { "Luban 配置加载完成，配置模块数=${configModules.size}" }
        }
    }

    /*
     功能：重新解析配置表并刷新各领域配置，失败时恢复已更新模块。
     */
    suspend fun reload() {
        reloadMutex.withLock {
            // 1. 先解析整套新表；缺表或 JSON 损坏时尚未改动任何模块状态
            val tablesTmp = readTables()
            val updatedModules = mutableListOf<IConfigModule>()
            // 2. 依次刷新各领域配置模块，若中途失败则用旧表回滚已更新模块
            try {
                for (module in configModules) {
                    module.loadConfig(tablesTmp)
                    updatedModules.add(module)
                }
            } catch (failure: Exception) {
                // 按依赖顺序用上一套表恢复本轮已更新的模块。
                for (module in updatedModules) {
                    module.loadConfig(lubanTables)
                }
                throw failure
            }
            // 3. 全部模块刷新成功后切换生效表引用并记录日志
            lubanTables = tablesTmp
            logger.info { "Luban 配置重载完成，配置模块数=${configModules.size}" }
        }
    }

    /*
     功能：在 IO 调度器中读取整套 Luban 表。
     */
    private suspend fun readTables(): Tables {
        return withContext(Dispatchers.IO) {
            Tables(jsonLoader)
        }
    }

    companion object {
        /*
         功能：按表名读取 JSON，优先使用外部配置，再读取随包资源。
         */
        private fun readTable(name: String): JsonElement {
            val path = "config/json/$name.json"
            val external = listOf(File("../$path"), File(path)).firstOrNull { it.isFile }
            val stream = external?.inputStream() ?: ConfigManager::class.java.classLoader.getResourceAsStream(path)
                ?: throw FileNotFoundException("找不到 Luban 导出配置文件 $path")
            return stream.bufferedReader(Charsets.UTF_8).use { JsonParser.parseReader(it) }
        }
    }
}
