package com.polyphemus.ui.graph

import com.polyphemus.core.model.CgmReading
import com.polyphemus.core.model.ReadingFlag
import com.polyphemus.core.model.UnitSpace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Display only, not the model's input: mg/dL causal_smooth (order 2, [20,500]), pre-Kovatchev. */
class SmoothedTrace internal constructor(
    /** Absolute epoch-ms per point (ascending). */
    val tsMs: LongArray,
    /** Smoothed value already converted into the active unit. */
    val ys: FloatArray,
    /** True where a real dropout (> maxGapMin) follows point `i`; the polyline is cut there. */
    val breakAfter: BooleanArray,
) {
    val size: Int get() = tsMs.size
    val isEmpty: Boolean get() = tsMs.isEmpty()

    companion object {
        val EMPTY = SmoothedTrace(LongArray(0), FloatArray(0), BooleanArray(0))
    }
}

/** Contiguous index range the polyline draws over: visible window widened one span each side. */
internal fun SmoothedTrace.visibleRange(viewStartMs: Double, viewSpanMs: Double): IntRange {
    if (isEmpty) return IntRange.EMPTY
    val lo = lowerBoundLong(tsMs, kotlin.math.ceil(viewStartMs - viewSpanMs).toLong())
    val hi = lowerBoundLong(tsMs, kotlin.math.floor(viewStartMs + 2.0 * viewSpanMs).toLong() + 1L) - 1
    return lo..hi
}

/** The unit-free half of [SmoothedTrace], so a unit switch converts without re-smoothing. */
class SmoothedMgdl internal constructor(
    val tsMs: LongArray,
    val mgdl: DoubleArray,
    val breakAfter: BooleanArray,
) {
    val isEmpty: Boolean get() = tsMs.isEmpty()

    /** Empty when [kovatchevFClinicalBatch] answers a different length. */
    fun inUnit(unit: UnitSpace, kovatchevFClinicalBatch: ((DoubleArray) -> DoubleArray)?): SmoothedTrace {
        if (isEmpty) return SmoothedTrace.EMPTY
        val ys = toUnit(mgdl, unit, kovatchevFClinicalBatch) ?: return SmoothedTrace.EMPTY
        return SmoothedTrace(tsMs, ys, breakAfter)
    }

    companion object {
        val EMPTY = SmoothedMgdl(LongArray(0), DoubleArray(0), BooleanArray(0))
    }
}

/** Off the main thread; smoothMgdl is causal SavGol in mg/dL, so this module never links JNI. */
suspend fun smoothedMgdlOf(
    readings: List<CgmReading>,
    smoothMgdl: (DoubleArray) -> DoubleArray,
    maxGapMin: Float = 30f,
): SmoothedMgdl = withContext(Dispatchers.Default) { buildSmoothedMgdl(readings, smoothMgdl, maxGapMin) }

/** Pure; safe from a `@Preview` or a test with an injected smoother. */
fun buildSmoothedMgdl(
    readings: List<CgmReading>,
    smoothMgdl: (DoubleArray) -> DoubleArray,
    maxGapMin: Float = 30f,
): SmoothedMgdl {
    val kept = readings.asSequence()
        .filter { it.bgMgdl != null && it.flag != ReadingFlag.INVALID }
        .sortedBy { it.tsMs }
        .toList()
    if (kept.isEmpty()) return SmoothedMgdl.EMPTY

    val raw = DoubleArray(kept.size) { kept[it].bgMgdl!!.toDouble() }
    val sm = smoothMgdl(raw)
    if (sm.size != kept.size) return SmoothedMgdl.EMPTY // fail closed rather than draw misaligned

    val ts = LongArray(kept.size) { kept[it].tsMs }
    val gapMs = maxGapMin.toDouble() * 60_000.0
    val breakAfter = BooleanArray(kept.size)
    for (i in 0 until kept.size - 1) breakAfter[i] = (ts[i + 1] - ts[i]) > gapMs
    return SmoothedMgdl(ts, sm, breakAfter)
}

/** [buildSmoothedMgdl] then [SmoothedMgdl.inUnit]. */
fun buildSmoothedTrace(
    readings: List<CgmReading>,
    unit: UnitSpace,
    smoothMgdl: (DoubleArray) -> DoubleArray,
    kovatchevFClinicalBatch: ((DoubleArray) -> DoubleArray)? = null,
    maxGapMin: Float = 30f,
): SmoothedTrace = buildSmoothedMgdl(readings, smoothMgdl, maxGapMin).inUnit(unit, kovatchevFClinicalBatch)
