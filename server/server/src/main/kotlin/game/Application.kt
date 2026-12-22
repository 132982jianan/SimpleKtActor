package game

import game.center.CenterStart
import game.common.lifecycle.IServerStart
import game.common.nacos.NodeId
import game.common.nacos.NodeKind
import game.insight.InsightStart
import game.game.GameStart
import game.portal.PortalStart
import game.room.RoomStart
import game.slg.SlgStart
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.cli.ArgParser
import kotlinx.cli.ArgType
import kotlinx.cli.default
import kotlinx.cli.required
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlin.system.exitProcess

private val logger = KotlinLogging.logger {}

/**
 * 服务端统一启动入口（按 --kind 与 --id 启动对应节点并自动完成端口自增与优雅停机钩子）。
 */
fun main(args: Array<String>) = runBlocking {
    // step1: 解析启动命令行参数（使用 GNU 风格：--kind=game --id=1）
    val parser = ArgParser("game-server")
    parser.prefixStyle = ArgParser.OptionPrefixStyle.GNU

    val kind by parser.option(
        ArgType.Choice<NodeKind>(),
        fullName = "kind",
        description = "可用节点类型",
    ).required()
    val nodeIdValue by parser.option(
        ArgType.Int,
        fullName = "id",
        description = "同类型节点编号（从 1 开始自增，决定端口偏移）",
    ).default(1)
    val mapIdValue by parser.option(
        ArgType.Int,
        fullName = "map-id",
        description = "SLG 节点承载的大地图 ID（默认与 --id 相同，跨服 KvK 战场传 10001）",
    ).default(0)

    parser.parse(args)

    // step2: 根据节点类型选择对应的节点启动器
    val nodeId = NodeId(nodeIdValue)
    if (kind == NodeKind.slg) {
        val resolvedMapId = when {
            mapIdValue > 0 -> mapIdValue
            else -> System.getenv("SLG_MAP_ID")?.toIntOrNull()?.takeIf { it > 0 } ?: nodeIdValue
        }
        SlgStart.configureMapId(resolvedMapId)
    }
    val starter: IServerStart = when (kind) {
        NodeKind.portal -> PortalStart
        NodeKind.game -> GameStart
        NodeKind.center -> CenterStart
        NodeKind.room -> RoomStart
        NodeKind.slg -> SlgStart
        NodeKind.insight -> InsightStart
    }

    // step3: 注册 JVM 优雅停机钩子，收到停机信号时停止服务并唤醒主协程
    val shutdownSignal = CompletableDeferred<Unit>()
    Runtime.getRuntime().addShutdownHook(
        Thread({
            logger.info { "收到停机信号，开始优雅关闭节点: kind=$kind, id=$nodeId" }
            runBlocking {
                try {
                    starter.stop()
                } catch (throwable: Throwable) {
                    if (throwable is CancellationException) {
                        ensureActive()
                    }
                    logger.error(throwable) { "节点关闭过程发生异常" }
                }
            }

            //释放阻塞点
            shutdownSignal.complete(Unit)
        }, "shutdown-hook"),
    )

    // step4: 启动目标节点并阻塞等待停机信号，启动失败时退出进程并由停机钩子统一清理资源
    try {
        starter.start(nodeId)
        val processName = "${kind.name}${nodeId.id}"
        logger.info {
            "\n\n============================================================\n" +
                    "================ $processName 启动成功!!! ================\n" +
                    "============================================================\n\n"
        }

        //阻塞不退出主方法,通过kill -15等触发钩子函数
        shutdownSignal.await()
    } catch (throwable: Throwable) {
        logger.error(throwable) { "节点启动失败: kind=$kind, id=$nodeId" }

        //启动失败,触发钩子函数
        exitProcess(1)
    }
}
