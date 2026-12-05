package game.common.time

import game.common.service.IService

/** 接收本节点成功应用的 GM 调时通知。 */
interface IGameTimeListener : IService {
    fun onGameTimeApplied()
}
