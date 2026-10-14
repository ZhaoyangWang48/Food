package com.yanxu.android.data

import kotlinx.coroutines.*

/** Confined to the caller's UI dispatcher. Keeps one read and at most one follow-up read. */
class RefreshQueue(private val scope:CoroutineScope, private val read:suspend ()->Unit) {
    private var worker:Job?=null
    private var pending:CompletableDeferred<Unit>?=null

    fun request():Deferred<Unit> {
        scope.coroutineContext.ensureActive()
        pending?.let{return it}
        val completion=CompletableDeferred<Unit>()
        pending=completion
        if(worker==null) {
            val job=scope.launch(start=CoroutineStart.LAZY) {
                try {
                    while(isActive) {
                        val round=pending?:break
                        pending=null
                        try {read();round.complete(Unit)}
                        catch(e:CancellationException){round.cancel(e);throw e}
                        catch(e:Exception){round.completeExceptionally(e)}
                    }
                } finally {
                    pending?.cancel()
                    pending=null
                    worker=null
                }
            }
            worker=job
            job.start()
        }
        return completion
    }
}
