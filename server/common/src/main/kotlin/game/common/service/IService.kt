package game.common.service

/*
 功能：单例组件的统一生命周期契约，所有 XxxService 与 XxxManager 实现本接口并由 SingletonFactory 管理。
 */
interface IService {
    /*
     功能：指定生命周期顺序，未指定的组件按类名排在最后。
     */
    fun getOrder(): Int {
        return EServiceOrder.DEFAULT.ordinal
    }

    /*
     功能：在所有组件登记后执行初始化，例如建立客户端请求索引。
     */
    fun onInit() {
    }

    /*
     功能：在公共基础设施就绪且依赖装配完成后执行可挂起的初始化。
     */
    suspend fun onAfterInit() {
    }

    /*
     功能：在节点停服流程中逆序释放组件资源。
     */
    suspend fun onShutdown() {
    }
}
