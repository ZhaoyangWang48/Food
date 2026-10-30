package com.yanxu.android.data

import java.io.EOFException
import java.io.IOException

/** Retry a truncated read once; uncertain mutation results must never be replayed. */
internal fun <T> recoverInterruptedRead(method: String, resetConnection: () -> Unit = {}, execute: () -> T): T {
    try {
        return execute()
    } catch (failure: IOException) {
        val truncated = failure is EOFException || failure.message?.contains("unexpected end of stream", ignoreCase = true) == true
        if (method != "GET" || !truncated) throw failure
    }
    resetConnection()
    return execute()
}