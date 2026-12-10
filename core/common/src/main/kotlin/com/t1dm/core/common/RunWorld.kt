package com.t1dm.core.common

import com.t1dm.core.model.RunFrame
import com.t1dm.core.model.RunInput
import com.t1dm.core.model.RunStats

/** The twin's runner, stepped and drawn in Rust; freed by [close] or, failing that, a Cleaner. */
interface RunWorld : AutoCloseable {
    /** Any thread. */
    fun input(input: RunInput)

    fun resize(width: Int, height: Int)

    /** The GL context was replaced: programs and buffers are rebuilt on the next [frame]. */
    fun contextLost()

    /** Steps by [dtS] and draws into the current GLES 3 context; that context's thread only. */
    fun frame(dtS: Float): RunFrame

    /** Any thread; waits out a frame in progress. */
    fun stats(): RunStats
}
