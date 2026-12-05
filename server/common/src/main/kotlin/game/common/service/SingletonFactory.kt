package game.common.service

/*
 功能：保存扫描取得的单例组件，供依赖装配与运行期按类型查询，不隐式创建对象。
 */
object SingletonFactory {
    // 校验完成后整体发布，运行期业务只能查询，不能修改实例索引。
    @Volatile
    private var serviceClass2InstanceMap: Map<Class<out IService>, IService> = emptyMap()

    /*
     功能：在执行任何组件的 onInit 前登记全部单例，拒绝重复类型。
     */
    fun register(instances: List<IService>) {
        val discoveredServiceClass2InstanceMap = linkedMapOf<Class<out IService>, IService>()
        for (instance in instances) {
            check(discoveredServiceClass2InstanceMap.putIfAbsent(instance.javaClass, instance) == null) {
                "单例类型重复登记：${instance.javaClass.name}"
            }
        }
        serviceClass2InstanceMap = discoveredServiceClass2InstanceMap.toMap()
    }

    /*
     功能：查询已经登记的单例；扫描范围错误或装配前访问时立即报错。
     */
    fun <T : IService> getInst(serviceClass: Class<T>): T {
        val instance = serviceClass2InstanceMap[serviceClass]
            ?: throw IllegalStateException("单例未登记，请检查扫描范围和装配时机：${serviceClass.name}")
        return serviceClass.cast(instance)
    }

    // 复用生命周期已扫描的实例，按共同类型装配处理器注册表。
    fun <T : IService> getInstances(type: Class<T>): List<T> {
        return serviceClass2InstanceMap.values.filterIsInstance(type)
    }

    /*
     功能：全部组件关闭后释放工厂持有的单例引用。
     */
    fun clear() {
        serviceClass2InstanceMap = emptyMap()
    }
}
