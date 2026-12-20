package game.common.actor

import com.google.protobuf.MessageLite
import kotlin.reflect.KClass

/**
 * Actor 注册 DSL 构建器（按 Protobuf 消息类型注册处理器）。
 */
class ActorRegistryBuilder<ActorId : ActorIdBase, ActorState : ActorStateBase<ActorId>> {
    companion object {
        private const val RPC_PROTO_PACKAGE = "game.rpc.proto"
    }
    private val protoClass2ActorTaskMap = mutableMapOf<KClass<out MessageLite>, ActorTask<ActorId, ActorState, *, *>>()

    inline fun <reified Ask : MessageLite, reified Answer : MessageLite> protoSpawn(
        noinline func: suspend Ask.(Actor<ActorId, ActorState>) -> Answer,
    ) {
        registerProto(
            Ask::class,
            Answer::class,
            ActorTask<ActorId, ActorState, Answer, Ask>(
                spawn = true,
                request = false,
            ) { actor, req, _ ->
                req.func(actor)
            },
        )
    }

    inline fun <reified Ask : MessageLite, reified Answer : MessageLite> protoRequest(
        noinline func: suspend Ask.(Actor<ActorId, ActorState>) -> Answer,
    ) {
        registerProto(
            Ask::class,
            Answer::class,
            ActorTask<ActorId, ActorState, Answer, Ask>(
                spawn = false,
                request = true,
            ) { actor, req, _ ->
                req.func(actor)
            },
        )
    }

    inline fun <reified Ask : MessageLite, reified Answer : MessageLite> protoRequestSpawn(
        noinline func: suspend Ask.(Actor<ActorId, ActorState>) -> Answer,
    ) {
        registerProto(
            Ask::class,
            Answer::class,
            ActorTask<ActorId, ActorState, Answer, Ask>(
                spawn = true,
                request = true,
            ) { actor, req, _ ->
                req.func(actor)
            },
        )
    }

    inline fun <reified Ask : MessageLite, reified Answer : MessageLite> protoRequestSpawn(
        noinline func: suspend Ask.(Actor<ActorId, ActorState>, Boolean) -> Answer,
    ) {
        registerProto(
            Ask::class,
            Answer::class,
            ActorTask<ActorId, ActorState, Answer, Ask>(
                spawn = true,
                request = true,
            ) { actor, req, spawning ->
                req.func(actor, spawning)
            },
        )
    }

    @PublishedApi
    internal fun <Ask : MessageLite, Answer : MessageLite> registerProto(
        askType: KClass<Ask>,
        answerType: KClass<Answer>,
        task: ActorTask<ActorId, ActorState, Answer, Ask>,
    ) {
        require(askType.java.packageName == RPC_PROTO_PACKAGE && askType.java.simpleName.endsWith("Ask")) {
            "Actor 入站消息必须使用内部 XxxAsk，实际为 ${askType.java.name}"
        }
        require(answerType.java.packageName == RPC_PROTO_PACKAGE && answerType.java.simpleName.endsWith("Answer")) {
            "Actor 回包必须使用内部 XxxAnswer，实际为 ${answerType.java.name}"
        }
        val expectedAnswerName = askType.java.simpleName.removeSuffix("Ask") + "Answer"
        require(answerType.java.simpleName == expectedAnswerName) {
            "Actor 入站消息与回包必须严格一一对应: ${askType.java.simpleName} 必须对应 $expectedAnswerName，实际为 ${answerType.java.simpleName}"
        }
        // [BUGFIX] 修复同一 Actor 重复注册相同 Ask 消息时静默覆盖旧处理器的问题，启动期直接 fail-fast。
        require(!protoClass2ActorTaskMap.containsKey(askType)) {
            "Actor 重复注册消息处理器: ${askType.java.name}"
        }
        protoClass2ActorTaskMap[askType] = task
    }

    fun build(): ActorRegistry<ActorId, ActorState> {
        return ActorRegistry(protoClass2ActorTaskMap.toMap())
    }
}
