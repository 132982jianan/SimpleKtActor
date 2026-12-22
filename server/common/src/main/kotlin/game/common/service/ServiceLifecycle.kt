package game.common.service

import game.common.service.registry.ServiceRegistry
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/*
 功能：统一扫描并登记单例，执行组件依赖装配（onInit）、初始化（onAfterInit）与逆序关闭（onShutdown）。
 */
object ServiceLifecycle {
    // 生命周期日志。
    private val logger = KotlinLogging.logger {}

    // 保护启动与关闭阶段，避免生命周期交错。
    private val lifecycleLock = Mutex()

    // 已取得的组件列表，仅用于生命周期调度。
    private var managedServices: List<IService> = emptyList()

    // 标记是否已完成装配。
    private var initialized = false

    // 标记是否已完成启动初始化。
    private var started = false

    // 标记是否已关闭。
    private var closed = false

    /*
     功能：扫描全部 IService 组件，先全部登记到 SingletonFactory，再依次执行组件初始化。
     */
    suspend fun init(vararg packageNames: String) {
        lifecycleLock.withLock {
            check(!initialized && !closed) { "单例组件不能重复装配" }
            initialized = true
            managedServices = ServiceRegistry.scan(*packageNames)
            SingletonFactory.register(managedServices)
            for (service in managedServices) {
                service.onInit()
            }
            logger.info { "单例依赖装配完成: count=${managedServices.size}" }
        }
    }

    /*
     功能：公共基础设施就绪后，按顺序执行全部组件的 onAfterInit 初始化。
     */
    suspend fun start() {
        lifecycleLock.withLock {
            check(initialized && !started && !closed) { "单例组件尚未装配或已启动、关闭" }
            started = true
            for (service in managedServices) {
                service.onAfterInit()
            }
            logger.info { "单例生命周期启动完成: count=${managedServices.size}" }
        }
    }

    /*
     功能：逆序关闭全部已登记组件，汇总异常并保持关闭幂等。
     */
    suspend fun shutdown() {
        withContext(NonCancellable) {
            lifecycleLock.withLock {
                // 1. 幂等校验并取出已注册组件逆序快照
                // [BUGFIX] 修复原 shutdown 后仅重置 initialized/started 却永久保留 closed=true、
                // 导致同 JVM 内无法二次 init（集成测试复用失败）的 Bug；以 !initialized 保证重复关闭仍幂等，完成后恢复 closed=false。
                if (!initialized || closed) {
                    return@withLock
                }
                closed = true
                val closingServices = managedServices.asReversed()
                managedServices = emptyList()

                // 2. 逆序执行所有组件停机钩子，汇总保留各组件的关闭异常
                var failure: Throwable? = null
                for (service in closingServices) {
                    try {
                        service.onShutdown()
                    } catch (throwable: Throwable) {
                        logger.error(throwable) { "单例组件关闭失败: ${service.javaClass.name}" }
                        if (failure == null) {
                            failure = throwable
                        } else {
                            failure.addSuppressed(throwable)
                        }
                    }
                }

                // 3. 重置生命周期标志并清空单例工厂
                initialized = false
                started = false
                closed = false
                SingletonFactory.clear()
                logger.info { "单例组件已全部关闭: count=${closingServices.size}" }

                // 4. 所有组件清理完毕后再统一向上抛出捕获到的异常
                if (failure != null) {
                    throw failure
                }
            }
        }
    }
}
