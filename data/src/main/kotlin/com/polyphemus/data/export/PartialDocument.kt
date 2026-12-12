package com.polyphemus.data.export

/** Runs [fill] on a document already created; any failure [discard]s it, then rethrows. */
inline fun <T> fillOrDiscard(discard: () -> Unit, fill: () -> T): T =
    try {
        fill()
    } catch (t: Throwable) {
        runCatching { discard() }
        throw t
    }
