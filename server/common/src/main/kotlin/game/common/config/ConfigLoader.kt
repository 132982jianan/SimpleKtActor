package game.common.config

import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlConfiguration
import game.common.nacos.NacosClient
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.serialization.KSerializer
import kotlinx.serialization.serializer
import java.io.File

private val logger = KotlinLogging.logger {}

/**
 * 分层配置加载器（参考 SLM ConfigLoader）：
 * 1. Nacos 远程配置优先（dataId = <name>.yml）
 * 2. 外部目录兜底（../conf/<name>.yml -> conf/<name>.yml）
 * 3. 包内 classpath 资源兜底（conf/<name>.yml）
 * 最终结果叠加环境变量覆盖。
 */
object ConfigLoader {
    val yaml: Yaml = Yaml(
        configuration = YamlConfiguration(
            strictMode = false,
        ),
    )

    inline fun <reified T> loadLocal(name: String): T {
        return loadLocal(name, serializer())
    }

    fun <T> loadLocal(name: String, serializer: KSerializer<T>): T {
        val rawText = readLocalText(name)
        return yaml.decodeFromString(serializer, rawText)
    }

    inline fun <reified T> load(name: String): T {
        return load(name, serializer())
    }

    fun <T> load(name: String, serializer: KSerializer<T>): T {
        val dataId = "$name.yml"
        val remoteText = NacosClient.tryGetConfig(dataId)
        if (!remoteText.isNullOrBlank()) {
            try {
                logger.info { "从 Nacos 加载配置成功: dataId=$dataId" }
                return yaml.decodeFromString(serializer, remoteText)
            } catch (exception: Exception) {
                logger.warn(exception) { "解析 Nacos 远程配置失败，回退到本地配置: dataId=$dataId" }
            }
        }
        val localRawText = readLocalText(name)
        NacosClient.tryPublishDefaultConfig("${name}_default.yml", localRawText)
        return yaml.decodeFromString(serializer, localRawText)
    }

    private fun readLocalText(name: String): String {
        val fileName = "$name.yml"
        val candidates = listOf(
            File("../conf/$fileName"),
            File("conf/$fileName"),
        )
        for (file in candidates) {
            if (file.exists() && file.isFile) {
                logger.info { "从本地文件加载配置: ${file.absolutePath}" }
                return file.readText(Charsets.UTF_8)
            }
        }
        val resourcePath = "conf/$fileName"
        val resourceStream = ConfigLoader::class.java.classLoader.getResourceAsStream(resourcePath)
            ?: throw IllegalStateException("找不到内置配置文件: $resourcePath")
        logger.info { "从 classpath 加载内置配置: $resourcePath" }
        return resourceStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }
}
