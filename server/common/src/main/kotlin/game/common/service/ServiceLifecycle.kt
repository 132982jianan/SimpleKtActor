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
                // 标记关闭并取出待关闭的组件，避免重复执行停机钩子。
                if (closed) {
                    return@withLock
                }
                closed = true
                val closingServices = managedServices.asReversed()
                managedServices = emptyList()

                // 逆序执行所有停机钩子，保留各组件的关闭异常。
                var failure: Throwable? = null
                for (service in closingServices) {
                    try {
                        service.onShutdown()
                    } catch (ex: Throwable) {
                        logger.error(ex) { "单例组件关闭失败: ${service.javaClass.name}" }
                        if (failure == null) {
                            failure = ex
                        } else {
                            failure.addSuppressed(ex)
                        }
                    }
                }

                // 重置生命周期状态并清空单例工厂。
                initialized = false
                started = false
                SingletonFactory.clear()
                logger.info { "单例组件已全部关闭: count=${closingServices.size}" }

                // 所有组件处理完毕后再向调用方报告异常。
                if (failure != null) {
                    throw failure
                }
            }
        }
    }
}
