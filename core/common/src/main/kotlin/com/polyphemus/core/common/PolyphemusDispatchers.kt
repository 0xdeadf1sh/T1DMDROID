package com.polyphemus.core.common

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors

/** The single injected dispatcher holder (§2.3); heavy work never lands on [main]. */
interface PolyphemusDispatchers {
    val main: CoroutineDispatcher        // Dispatchers.Main — UI only
    val default: CoroutineDispatcher     // CPU: Rust pre/post, decode, grid-stamp, stats, crypto
    val io: CoroutineDispatcher          // Room, disk, HTTP/WS, file
    val inference: CoroutineDispatcher   // SINGLE-thread: serialises ExecuTorch/Neuron, <=5 models

    /** SINGLE-thread: only the minigame's 60Hz loop; not [inference], not a [default] slice. */
    val game: CoroutineDispatcher
}

class DefaultPolyphemusDispatchers(
    override val main: CoroutineDispatcher = Dispatchers.Main,
    override val default: CoroutineDispatcher = Dispatchers.Default,
    override val io: CoroutineDispatcher = Dispatchers.IO,
    override val inference: CoroutineDispatcher =
        Executors.newSingleThreadExecutor { r -> Thread(r, "polyphemus-inference") }.asCoroutineDispatcher(),
    game: CoroutineDispatcher? = null,
) : PolyphemusDispatchers {
    private val gameOverride = game

    /** LAZY, unlike eager [inference]: most processes never open the minigame. */
    override val game: CoroutineDispatcher by lazy {
        gameOverride
            ?: Executors.newSingleThreadExecutor { r -> Thread(r, "polyphemus-game") }.asCoroutineDispatcher()
    }
}
