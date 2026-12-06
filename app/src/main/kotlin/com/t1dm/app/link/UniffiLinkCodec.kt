package com.t1dm.app.link

import com.t1dm.link.proto.ControlFrame
import com.t1dm.link.proto.KexFrame
import com.t1dm.link.proto.LinkCodec
import com.t1dm.link.proto.LinkDeviceStatus
import com.t1dm.link.proto.LinkDisplay
import com.t1dm.link.proto.LinkForecast
import com.t1dm.link.proto.LinkHistory
import com.t1dm.link.proto.LinkOutlook
import com.t1dm.link.proto.LinkPush
import com.t1dm.link.proto.LinkStats
import uniffi.t1dm_core.LinkControlOut
import uniffi.t1dm_core.LinkDisplayIn
import uniffi.t1dm_core.LinkForecastIn
import uniffi.t1dm_core.LinkGlanceIn
import uniffi.t1dm_core.LinkPaletteIn
import uniffi.t1dm_core.LinkStatsWindowIn
import uniffi.t1dm_core.linkDecodeControl
import uniffi.t1dm_core.linkDecodeStatus
import uniffi.t1dm_core.linkEncodeConfirm
import uniffi.t1dm_core.linkEncodeDisplay
import uniffi.t1dm_core.linkEncodeForecast
import uniffi.t1dm_core.linkEncodeGlance
import uniffi.t1dm_core.linkEncodeHello
import uniffi.t1dm_core.linkEncodeHistory
import uniffi.t1dm_core.linkEncodeOutlook
import uniffi.t1dm_core.linkEncodeStats
import uniffi.t1dm_core.linkEncodeUnpair

/** [LinkCodec] over Rust `t1dm-link`, as T1DMKDE decodes. Encoders throw on refusal. */
class UniffiLinkCodec : LinkCodec {

    override fun kex(frame: KexFrame): ByteArray = when (frame) {
        is KexFrame.Hello -> linkEncodeHello(frame.epoch, frame.publicKey)
        is KexFrame.Confirm -> linkEncodeConfirm(frame.epoch, frame.ok)
    }

    override fun control(bytes: ByteArray): ControlFrame? = runCatching {
        when (val c = linkDecodeControl(bytes)) {
            is LinkControlOut.HelloAck -> ControlFrame.HelloAck(c.epoch, c.key)
            is LinkControlOut.ConfirmAck -> ControlFrame.ConfirmAck(c.epoch, c.ok)
            is LinkControlOut.ErrEpoch -> ControlFrame.ErrEpoch(c.epoch)
            is LinkControlOut.ErrAuth -> ControlFrame.ErrAuth(c.epoch)
            is LinkControlOut.PushAck -> ControlFrame.PushAck(c.epoch, c.seq)
        }
    }.getOrNull()

    override fun unpair(): ByteArray = linkEncodeUnpair()

    override fun glance(push: LinkPush): ByteArray = linkEncodeGlance(
        LinkGlanceIn(
            lowPower = push.status.lowPowerSuspending,
            stale = push.status.stale,
            signalLoss = push.status.signalLoss,
            warmup = push.status.warmup,
            predictedLow = push.status.predictedLowCrossing,
            predictedHigh = push.status.predictedHighCrossing,
            alarm = push.status.alarmActive,
            forecastUnavailable = push.status.forecastUnavailable,
            bgMgdl = push.bgMgdl,
            trendTenths = push.trendTenths,
            alertBand = push.alertBand?.ordinal,
            forecastStatus = push.forecastStatus?.ordinal,
            fcEndMgdl = push.fcEndMgdl,
            fcHorizonSteps = push.fcHorizonSteps,
            fcTrend = push.fcTrend.ordinal,
            readingAgeMs = push.readingAgeMs,
            bgTrend = push.bgTrend?.ordinal,
            bgTrendFitted = push.bgTrendFitted,
            summary = push.summary,
        ),
    )

    override fun outlook(o: LinkOutlook): ByteArray = linkEncodeOutlook(o.state.ordinal, o.etaMs)

    override fun history(h: LinkHistory): List<ByteArray> =
        linkEncodeHistory(h.startTsMs, h.mgdl.toList(), h.provenance.toList())

    override fun forecast(f: LinkForecast): List<ByteArray> = linkEncodeForecast(
        LinkForecastIn(
            anchorTsMs = f.anchorTsMs,
            anchorMgdl = f.anchorMgdl,
            forecastStatus = f.status?.ordinal ?: NONE,
            stale = f.stale,
            calibrated = f.calibrated,
            stepMin = f.stepMin,
            levels = f.levels,
            median = f.median.toList(),
            fan = f.fan.toList(),
        ),
    )

    override fun stats(s: LinkStats): ByteArray = linkEncodeStats(
        s.targetLow,
        s.targetHigh,
        s.windows.map {
            LinkStatsWindowIn(
                days = it.days,
                nSamples = it.nSamples,
                veryLow = it.veryLow,
                low = it.low,
                inRange = it.inRange,
                high = it.high,
                veryHigh = it.veryHigh,
                meanMgdl = it.meanMgdl,
                sdMgdl = it.sdMgdl,
                cvPct = it.cvPct,
                gmiPct = it.gmiPct,
            )
        },
    )

    override fun display(d: LinkDisplay): ByteArray = linkEncodeDisplay(
        LinkDisplayIn(
            dark = d.dark,
            palette = d.palette.let {
                LinkPaletteIn(
                    background = it.background,
                    surface = it.surface,
                    surfaceVariant = it.surfaceVariant,
                    primary = it.primary,
                    onPrimary = it.onPrimary,
                    secondary = it.secondary,
                    onSecondary = it.onSecondary,
                    ink = it.ink,
                    inkMuted = it.inkMuted,
                    grid = it.grid,
                    urgentLow = it.urgentLow,
                    low = it.low,
                    inRange = it.inRange,
                    high = it.high,
                    urgentHigh = it.urgentHigh,
                )
            },
            thresholds = d.thresholds.toList(),
            rangeMin = d.rangeMin,
            rangeMax = d.rangeMax,
            windowH = d.windowH,
            staleMin = d.staleMin,
            lossMin = d.lossMin,
            name = d.name,
        ),
    )

    override fun status(bytes: ByteArray): LinkDeviceStatus? = runCatching {
        linkDecodeStatus(bytes).let { LinkDeviceStatus(it.deviceId, it.name, it.epoch, it.extended) }
    }.getOrNull()

    private companion object {
        /** §5.3's "none" forecast status. */
        const val NONE = 0xFF
    }
}
