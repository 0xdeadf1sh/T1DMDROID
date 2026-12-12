package com.polyphemus.link.proto

import com.polyphemus.core.model.ForecastStatus

/** What one push carries; SPEC/link.md §5.2. All but [GLANCE] reach EXTENDED peripherals only. */
enum class LinkRecordKind { GLANCE, HISTORY_RECENT, HISTORY_DAY, FORECAST, STATS, DISPLAY }

/** Provenance codes of §5.4 this phone sends; it never sends 2. */
object LinkProvenance {
    const val MEASURED = 0
    const val INTERPOLATED = 1
    const val WARMUP = 3
}

/** Slot i sits at [startTsMs] + i·5 min; [mgdl] < 0 is empty. */
class LinkHistory(val startTsMs: Long, val mgdl: IntArray, val provenance: IntArray)

/** §5.5; an empty [median] withdraws the forecast. [fan] is step-major, [levels] per step. */
class LinkForecast(
    val anchorTsMs: Long,
    val anchorMgdl: Double,
    val status: ForecastStatus?,
    val stale: Boolean,
    val calibrated: Boolean,
    val stepMin: Int,
    val levels: Int,
    val median: DoubleArray,
    val fan: DoubleArray,
)

/** Band fractions 0..1; CV and GMI in percent, as `AdvancedStats` carries them. */
data class LinkStatsWindow(
    val days: Int,
    val nSamples: Int,
    val veryLow: Double,
    val low: Double,
    val inRange: Double,
    val high: Double,
    val veryHigh: Double,
    val meanMgdl: Double,
    val sdMgdl: Double,
    val cvPct: Double,
    val gmiPct: Double,
)

data class LinkStats(val targetLow: Int, val targetHigh: Int, val windows: List<LinkStatsWindow>)

/** ARGB per §5.7 role; the crate owns the wire order. */
data class LinkPalette(
    val background: Int,
    val surface: Int,
    val surfaceVariant: Int,
    val primary: Int,
    val onPrimary: Int,
    val secondary: Int,
    val onSecondary: Int,
    val ink: Int,
    val inkMuted: Int,
    val grid: Int,
    val urgentLow: Int,
    val low: Int,
    val inRange: Int,
    val high: Int,
    val urgentHigh: Int,
)

/** [thresholds] urgent-low, low, high, urgent-high mg/dL. */
class LinkDisplay(
    val dark: Boolean,
    val palette: LinkPalette,
    val thresholds: IntArray,
    val rangeMin: Int,
    val rangeMax: Int,
    val windowH: Int,
    val staleMin: Int,
    val lossMin: Int,
    val name: String,
)

/** STATUS, §2: [deviceId] 16 lowercase hex digits, [name] what the peripheral advertises. */
data class LinkDeviceStatus(val deviceId: String, val name: String, val epoch: Int, val extended: Boolean)

/** Every layout of SPEC/link.md; `:app` binds the Rust `polyphemus-link` crate, the one coder. */
interface LinkCodec {
    fun kex(frame: KexFrame): ByteArray

    /** Null on a frame the crate refuses. */
    fun control(bytes: ByteArray): ControlFrame?

    /** The plaintext sealed to unpair, §7. */
    fun unpair(): ByteArray

    fun glance(push: LinkPush): ByteArray

    fun outlook(o: LinkOutlook): ByteArray

    fun history(h: LinkHistory): List<ByteArray>

    fun forecast(f: LinkForecast): List<ByteArray>

    fun stats(s: LinkStats): ByteArray

    fun display(d: LinkDisplay): ByteArray

    /** Null on a short or foreign STATUS block. */
    fun status(bytes: ByteArray): LinkDeviceStatus?
}
