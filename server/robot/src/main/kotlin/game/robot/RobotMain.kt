package game.robot

import game.robot.scenario.BallStressScenario
import game.robot.scenario.StressMetricsReporter
import io.netty.channel.nio.NioEventLoopGroup
import kotlinx.cli.ArgParser
import kotlinx.cli.ArgType
import kotlinx.cli.default
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/*
 * 功能：独立多玩法压测机器人 CLI 启动入口（不打入生产服务端部署包），支持并发模拟数百个加密 WebSocket 真人客户端。
 */
fun main(args: Array<String>) {
    val parser = ArgParser("ball-stress-robot")
    val portal by parser.option(
        ArgType.String,
        fullName = "portal",
        description = "Portal HTTP 入口地址",
    ).default("http://127.0.0.1:20000")
    val directWs by parser.option(
        ArgType.String,
        fullName = "directWs",
        description = "可选直连 Game WebSocket 地址（跳过 Portal）",
    )
    val count by parser.option(
        ArgType.Int,
        fullName = "count",
        description = "并发压测机器人数量",
    ).default(100)
    val tier by parser.option(
        ArgType.Int,
        fullName = "tier",
        description = "球球大作战目标场次 ID（1=新手免费场 2=赏金进阶场 3=巅峰王座场）",
    ).default(1)
    val prefix by parser.option(
        ArgType.String,
        fullName = "prefix",
        description = "机器人账号名前缀",
    ).default("stress_bot")
    val durationSec by parser.option(
        ArgType.Int,
        fullName = "durationSec",
        description = "压测持续时长（秒）",
    ).default(120)
    val rampMs by parser.option(
        ArgType.Int,
        fullName = "rampMs",
        description = "相邻机器人错峰启动间隔（毫秒）",
    ).default(30)

    parser.parse(args)

    println("============================================================")
    println("SimpleKtActor 球球大作战加密 WebSocket 压测机器人启动")
    println("portal=$portal, directWs=${directWs ?: "<Portal寻址>"}, count=$count, tier=$tier, prefix=$prefix, durationSec=$durationSec")
    println("============================================================")

    val ioThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
    val eventLoopGroup = NioEventLoopGroup(ioThreads)
    val metrics = StressMetricsReporter()

    runBlocking(Dispatchers.Default + SupervisorJob()) {
        val scenario = BallStressScenario(
            eventLoopGroup = eventLoopGroup,
            scope = this,
            portalUrl = portal,
            directWsUrl = directWs,
            tierId = tier,
            metrics = metrics,
        )

        val reporterJob = launch {
            while (true) {
                delay(5_000L)
                println(metrics.formatSummary("实时指标"))
            }
        }

        val robotJobs = (1..count).map { idx ->
            launch {
                if (rampMs > 0 && idx > 1) {
                    delay((idx - 1L) * rampMs)
                }
                scenario.runRobot(robotIndex = idx, prefix = prefix, durationSec = durationSec)
            }
        }

        robotJobs.joinAll()
        reporterJob.cancel()
        println("============================================================")
        println(metrics.formatSummary("最终压测汇总"))
        println("============================================================")
    }

    eventLoopGroup.shutdownGracefully().syncUninterruptibly()
}
