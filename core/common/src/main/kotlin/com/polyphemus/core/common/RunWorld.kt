package com.polyphemus.core.common

import com.polyphemus.core.model.RunFrame
import com.polyphemus.core.model.RunInput
import com.polyphemus.core.model.RunStats

/** The twin's runner, stepped and drawn in Rust; freed by [close] or, failing that, a Cleaner. */
interface RunWorld : AutoCloseable {
    /** Any thread. */
    fun input(input: RunInput)

    fun resize(width: Int, height: Int)

    /** The GL context was replaced: programs and buffers are rebuilt on the next [frame]. */
    fun contextLost()

    /** Steps by [dtS] and draws on the GL thread; [songS] is negative while no song plays. */
    fun frame(dtS: Float, songS: Float): RunFrame

    /** Any thread; waits out a frame in progress. */
    fun stats(): RunStats
}
