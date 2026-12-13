package kotlinx.coroutines

import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

// The shared code targets JVM and Native, where these exist. Browsers have one thread and no blocking I/O,
// so I/O work shares the default dispatcher and blocking waits are only possible for work that never suspends.

public val Dispatchers.IO: CoroutineDispatcher
    get() = Dispatchers.Default

public fun <T> runBlocking(
    context: CoroutineContext = EmptyCoroutineContext,
    block: suspend CoroutineScope.() -> T,
): T {
    var outcome: Result<T>? = null
    val scope = CoroutineScope(context + Dispatchers.Unconfined)
    block.startCoroutine(scope, Continuation(scope.coroutineContext) { outcome = it })
    return checkNotNull(outcome) { "runBlocking cannot wait for suspended work in a browser" }.getOrThrow()
}
