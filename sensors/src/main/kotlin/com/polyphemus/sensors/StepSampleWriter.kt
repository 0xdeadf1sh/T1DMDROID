package com.polyphemus.sensors

import com.polyphemus.data.PolyphemusRepository

interface StepSampleWriter {
    /** Set `sample.steps` for the grid row at [bucketStartMs]; LWW. */
    suspend fun record(bucketStartMs: Long, tzOffsetMin: Int, steps: Int)
}

/** Through PolyphemusRepository.recordSteps: merged into the row inside its write transaction. */
class RepositoryStepSampleWriter(
    private val repository: PolyphemusRepository,
    private val clock: () -> Long = System::currentTimeMillis,
) : StepSampleWriter {

    override suspend fun record(bucketStartMs: Long, tzOffsetMin: Int, steps: Int) {
        repository.recordSteps(bucketStartMs, tzOffsetMin, steps, clock())
    }
}
