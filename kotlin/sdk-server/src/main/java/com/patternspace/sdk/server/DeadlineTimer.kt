package com.patternspace.sdk.server

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Runs an action after a delay. Returns a function that cancels it. Tests replace it. */
internal fun interface DeadlineTimer {
    fun schedule(delayMillis: Long, action: () -> Unit): () -> Unit

    companion object {
        fun on(scope: CoroutineScope) = DeadlineTimer { delayMillis, action ->
            val job = scope.launch(Dispatchers.Default) {
                delay(delayMillis)
                action()
            }
            val cancel: () -> Unit = { job.cancel() }
            cancel
        }
    }
}
