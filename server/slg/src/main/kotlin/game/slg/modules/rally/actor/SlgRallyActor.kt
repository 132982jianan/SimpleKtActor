package game.slg.modules.rally.actor

import game.common.actor.Actor

/*
 功能：联盟集结独立仲裁 Actor 类型别名（串行管理集结倒计时、成员汇合、迟到退兵、发车合成大军与战毕分红）。
 */
typealias SlgRallyActor = Actor<SlgRallyActorId, SlgRallyActorState>
