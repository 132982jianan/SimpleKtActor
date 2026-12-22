package game.common.rpc

import game.common.coroutine.Dispatcher
import game.common.service.SingletonFactory
import io.grpc.health.v1.HealthCheckRequest
import io.grpc.health.v1.HealthCheckResponse
import io.grpc.health.v1.HealthGrpc
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertNotSame
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/*
 功能：验证 gRPC 线程池与业务 Actor 线程池物理隔离，业务线程池全部阻塞时 gRPC 仍可及时响应不超时。
 */
class RpcThreadIsolationTest {
    @Test
    fun `grpc server remains responsive when actor thread pool is completely blocked`() = runBlocking {
        assertNotSame(Dispatcher.grpcExecutor, Dispatcher.actorExecutor)

        val grpcThreadName = withContext(Dispatcher.Grpc) { Thread.currentThread().name }
        val actorThreadName = withContext(Dispatcher.Actor) { Thread.currentThread().name }
        assertTrue(grpcThreadName.startsWith("grpc-worker-"), "Expected grpc-worker-*, got $grpcThreadName")
        assertTrue(actorThreadName.startsWith("actor-worker-"), "Expected actor-worker-*, got $actorThreadName")

        SingletonFactory.register(listOf(DaemonRpcImpl()))
        val port = ServerSocket(0).use { it.localPort }
        val server = RpcServer(port)
        server.start()
        server.markReady()
        val client = RpcClient("127.0.0.1", port, "test-isolation")

        val actorPoolSize = Dispatcher.actorExecutor.maximumPoolSize
        val allActorsBlocked = CountDownLatch(actorPoolSize)
        val releaseActors = CountDownLatch(1)
        try {
            repeat(actorPoolSize) {
                Dispatcher.actorExecutor.execute {
                    allActorsBlocked.countDown()
                    releaseActors.await(10, TimeUnit.SECONDS)
                }
            }
            assertTrue(allActorsBlocked.await(5, TimeUnit.SECONDS))

            val startMs = System.currentTimeMillis()
            val healthStub = HealthGrpc.newBlockingStub(client.channel)
                .withDeadlineAfter(3, TimeUnit.SECONDS)
            val response = healthStub.check(HealthCheckRequest.getDefaultInstance())
            val elapsedMs = System.currentTimeMillis() - startMs

            assertTrue(response.status == HealthCheckResponse.ServingStatus.SERVING)
            assertTrue(elapsedMs < 2_000L, "gRPC should not be blocked by Actor pool, elapsed=${elapsedMs}ms")
        } finally {
            releaseActors.countDown()
            client.close()
            server.stop()
            SingletonFactory.clear()
        }
    }
}
