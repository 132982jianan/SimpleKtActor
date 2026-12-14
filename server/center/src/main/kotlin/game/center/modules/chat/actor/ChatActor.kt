package game.center.modules.chat.actor

import game.common.actor.Actor

/*
 功能：全局聊天室单例 Actor 类型别名，串行处理世界频道与好友私聊消息路由及历史缓存。
 */
typealias ChatActor = Actor<ChatActorId, ChatActorState>
