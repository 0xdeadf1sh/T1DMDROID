package com.polyphemus.core.nativecore

import com.polyphemus.core.common.GameWorld
import com.polyphemus.core.common.GolfWorld
import com.polyphemus.core.common.NativeCore
import com.polyphemus.core.model.BallState
import com.polyphemus.core.model.GolfCup
import com.polyphemus.core.model.GolfRun
import com.polyphemus.core.model.GolfTuning
import com.polyphemus.core.common.NativeHead
import com.polyphemus.core.model.GraphInput
import com.polyphemus.core.model.HeadSpec
import com.polyphemus.core.model.HeadTensorSpec
import com.polyphemus.core.model.LoraGuardOpts
import com.polyphemus.core.model.LoraGuardReport
import com.polyphemus.core.model.LoraGuardVerdict
import com.polyphemus.core.model.LoraConfig
import com.polyphemus.core.model.LoraProgressSink
import com.polyphemus.core.model.LoraSample
import com.polyphemus.core.model.LoraTrainOpts
import com.polyphemus.core.model.LoraObjective
import com.polyphemus.core.model.LoraTrainReport
import com.polyphemus.core.model.LoraTrainResult
import com.polyphemus.core.model.LoraWeights
import com.polyphemus.core.model.CarState
import com.polyphemus.core.model.CarTuning
import com.polyphemus.core.model.RunState
import com.polyphemus.core.model.Obstacle
import com.polyphemus.core.model.TerrainSpec
import com.polyphemus.core.model.AdvancedStats
import com.polyphemus.core.model.AgpBin
import com.polyphemus.core.model.BasalDoseSpec
import com.polyphemus.core.model.BasalSchedule
import com.polyphemus.core.model.MoodSummary
import com.polyphemus.core.model.EpisodeSummary
import com.polyphemus.core.model.GradeSplit
import com.polyphemus.core.model.ClinicalCuts
import com.polyphemus.core.model.AlarmFanEdges
import com.polyphemus.core.model.HeatCell
import com.polyphemus.core.model.HistBin
import com.polyphemus.core.model.StatSample
import com.polyphemus.core.model.SubBands
import com.polyphemus.core.model.TodBucket
import com.polyphemus.core.model.ChannelStat
import com.polyphemus.core.model.CurveEvent
import com.polyphemus.core.model.CurveKind
import com.polyphemus.core.model.DoseChannel
import com.polyphemus.core.model.DoseRecord
import com.polyphemus.core.model.DoseTransform
import com.polyphemus.core.model.InputLayout
import com.polyphemus.core.model.PointDose
import com.polyphemus.core.model.PointKind
import com.polyphemus.core.model.BolusPk
import com.polyphemus.core.model.InsulinFamily
import com.polyphemus.core.model.InsulinPresetSpec
import com.polyphemus.core.model.DecodedAdvert
import com.polyphemus.core.model.CgEga
import com.polyphemus.core.model.CgEgaRegion
import com.polyphemus.core.model.ScoredPoint
import com.polyphemus.core.model.ClarkeZone
import com.polyphemus.core.model.DtsZone
import com.polyphemus.core.model.TrendMatrix
import com.polyphemus.core.model.ConformalFit
import com.polyphemus.core.model.ExcursionAccuracy
import com.polyphemus.core.model.Forecast
import com.polyphemus.core.model.ForecastStatus
import com.polyphemus.core.model.ForecastWindow
import com.polyphemus.core.model.HorizonMetrics
import com.polyphemus.core.model.MetricsConfig
import com.polyphemus.core.model.MetricsSuite
import com.polyphemus.core.model.PointBlock
import com.polyphemus.core.model.DescriptorParse
import com.polyphemus.core.model.KovatchevParams
import com.polyphemus.core.model.ModelDescriptor
import com.polyphemus.core.model.PredictedTime
import com.polyphemus.core.common.RunWorld
import com.polyphemus.core.model.RunEvent
import com.polyphemus.core.model.RunFrame
import com.polyphemus.core.model.RunInput
import com.polyphemus.core.model.RunPhase
import com.polyphemus.core.model.RunSound
import com.polyphemus.core.model.RunSpec
import com.polyphemus.core.model.RunStage
import com.polyphemus.core.model.RunStats
import com.polyphemus.core.model.PrevGlucose
import com.polyphemus.core.model.TimeHead
import uniffi.polyphemus_core.CoreException
import uniffi.polyphemus_core.forecastMetricsSuite as uniffiForecastMetricsSuite
import uniffi.polyphemus_core.clarkeZoneGrid as uniffiClarkeZoneGrid
import uniffi.polyphemus_core.dtsZoneGrid as uniffiDtsZoneGrid
import uniffi.polyphemus_core.trendBinEdges as uniffiTrendBinEdges
import uniffi.polyphemus_core.alarmFanEdges as uniffiAlarmFanEdges
import uniffi.polyphemus_core.ConformalFit as UniffiConformalFit
import uniffi.polyphemus_core.conformalMinCalWindows as uniffiConformalMinCalWindows
import uniffi.polyphemus_core.fitQuantileConformal as uniffiFitQuantileConformal
import uniffi.polyphemus_core.applyQuantileConformal as uniffiApplyQuantileConformal
import uniffi.polyphemus_core.applyQuantileConformalBatch as uniffiApplyQuantileConformalBatch
import uniffi.polyphemus_core.advancedStats as uniffiAdvancedStats
import uniffi.polyphemus_core.clinicalCuts as uniffiClinicalCuts
import uniffi.polyphemus_core.advertCrc32 as uniffiAdvertCrc32
import uniffi.polyphemus_core.assembleDecode as uniffiAssembleDecode
import uniffi.polyphemus_core.bateman as uniffiBateman
import uniffi.polyphemus_core.bucketize as uniffiBucketize
import uniffi.polyphemus_core.buildGraphInput as uniffiBuildGraphInput
import uniffi.polyphemus_core.bandLine as uniffiBandLine
import uniffi.polyphemus_core.bandLineAt as uniffiBandLineAt
import uniffi.polyphemus_core.loraNew as uniffiLoraNew
import uniffi.polyphemus_core.LoraProgress as UniffiLoraProgress
import uniffi.polyphemus_core.loraTrain as uniffiLoraTrain
import uniffi.polyphemus_core.loraSerialize as uniffiLoraSerialize
import uniffi.polyphemus_core.loraDeserialize as uniffiLoraDeserialize
import uniffi.polyphemus_core.HeadModel as UniffiHeadModel
import uniffi.polyphemus_core.HeadSpec as UniffiHeadSpec
import uniffi.polyphemus_core.HeadTensorSpec as UniffiHeadTensorSpec
import uniffi.polyphemus_core.GraphInput as UniffiGraphInput
import uniffi.polyphemus_core.LoraConfig as UniffiLoraConfig
import uniffi.polyphemus_core.LoraWeights as UniffiLoraWeights
import uniffi.polyphemus_core.LoraSample as UniffiLoraSample
import uniffi.polyphemus_core.LoraGuardOpts as UniffiLoraGuardOpts
import uniffi.polyphemus_core.LoraGuardReport as UniffiLoraGuardReport
import uniffi.polyphemus_core.LoraGuardVerdict as UniffiLoraGuardVerdict
import uniffi.polyphemus_core.LoraTrainOpts as UniffiLoraTrainOpts
import uniffi.polyphemus_core.LoraObjective as UniffiLoraObjective
import uniffi.polyphemus_core.loraGuard as uniffiLoraGuard
import uniffi.polyphemus_core.loraGuardOptsFit as uniffiLoraGuardOptsFit
import uniffi.polyphemus_core.LoraTrainReport as UniffiLoraTrainReport
import uniffi.polyphemus_core.LoraTrainResult as UniffiLoraTrainResult
import uniffi.polyphemus_core.causalSmooth as uniffiCausalSmooth
import uniffi.polyphemus_core.decodeAdvert as uniffiDecodeAdvert
import uniffi.polyphemus_core.decodeTime as uniffiDecodeTime
import uniffi.polyphemus_core.denormalizeSample as uniffiDenormalizeSample
import uniffi.polyphemus_core.bolusPkForDose as uniffiBolusPkForDose
import uniffi.polyphemus_core.insulinPresetCatalog as uniffiInsulinPresetCatalog
import uniffi.polyphemus_core.extendBasal as uniffiExtendBasal
import uniffi.polyphemus_core.forecastDegeneracyCheck as uniffiForecastDegeneracyCheck
import uniffi.polyphemus_core.gamma as uniffiGamma
import uniffi.polyphemus_core.kovatchevF as uniffiKovatchevF
import uniffi.polyphemus_core.kovatchevFClinicalBatch as uniffiKovatchevFClinicalBatch
import uniffi.polyphemus_core.kovatchevFInv as uniffiKovatchevFInv
import uniffi.polyphemus_core.normalizeSample as uniffiNormalizeSample
import uniffi.polyphemus_core.onBoard as uniffiOnBoard
import uniffi.polyphemus_core.parseDescriptor as uniffiParseDescriptor
import uniffi.polyphemus_core.defaultCarTuning as uniffiDefaultCarTuning
import uniffi.polyphemus_core.roundtrip as uniffiRoundtrip
import uniffi.polyphemus_core.CarState as UniffiCarState
import uniffi.polyphemus_core.CarTuning as UniffiCarTuning
import uniffi.polyphemus_core.GameWorld as UniffiGameWorldObject
import uniffi.polyphemus_core.RunState as UniffiRunState
import uniffi.polyphemus_core.TerrainSpec as UniffiTerrainSpec
import uniffi.polyphemus_core.Obstacle as UniffiObstacle
import uniffi.polyphemus_core.defaultGolfTuning as uniffiDefaultGolfTuning
import uniffi.polyphemus_core.BallState as UniffiBallState
import uniffi.polyphemus_core.GolfCup as UniffiGolfCup
import uniffi.polyphemus_core.GolfRun as UniffiGolfRun
import uniffi.polyphemus_core.GolfTuning as UniffiGolfTuning
import uniffi.polyphemus_core.GolfWorld as UniffiGolfWorldObject
import uniffi.polyphemus_core.RunEvent as UniffiRunEvent
import uniffi.polyphemus_core.RunInput as UniffiRunInput
import uniffi.polyphemus_core.RunSpec as UniffiRunSpec
import uniffi.polyphemus_core.RunWorld as UniffiRunWorldObject
import uniffi.polyphemus_core.runSong as uniffiRunSong
import uniffi.polyphemus_core.runSound as uniffiRunSound
import uniffi.polyphemus_core.CgEga as UniffiCgEga
import uniffi.polyphemus_core.CgEgaRegion as UniffiCgEgaRegion
import uniffi.polyphemus_core.ScoredPoint as UniffiScoredPoint
import uniffi.polyphemus_core.ClarkeZone as UniffiClarkeZone
import uniffi.polyphemus_core.DtsZone as UniffiDtsZone
import uniffi.polyphemus_core.TrendMatrix as UniffiTrendMatrix
import uniffi.polyphemus_core.ExcursionAccuracy as UniffiExcursionAccuracy
import uniffi.polyphemus_core.ForecastWindow as UniffiForecastWindow
import uniffi.polyphemus_core.HorizonMetrics as UniffiHorizonMetrics
import uniffi.polyphemus_core.MetricsConfig as UniffiMetricsConfig
import uniffi.polyphemus_core.MetricsSuite as UniffiMetricsSuite
import uniffi.polyphemus_core.PointBlock as UniffiPointBlock
import uniffi.polyphemus_core.AdvancedStats as UniffiAdvancedStats
import uniffi.polyphemus_core.AgpBin as UniffiAgpBin
import uniffi.polyphemus_core.BasalDoseSpec as UniffiBasalDoseSpec
import uniffi.polyphemus_core.BasalSchedule as UniffiBasalSchedule
import uniffi.polyphemus_core.ChannelStat as UniffiChannelStat
import uniffi.polyphemus_core.CurveEvent as UniffiCurveEvent
import uniffi.polyphemus_core.CurveKind as UniffiCurveKind
import uniffi.polyphemus_core.DoseChannel as UniffiDoseChannel
import uniffi.polyphemus_core.DoseRecord as UniffiDoseRecord
import uniffi.polyphemus_core.DoseTransform as UniffiDoseTransform
import uniffi.polyphemus_core.InputLayout as UniffiInputLayout
import uniffi.polyphemus_core.PointDose as UniffiPointDose
import uniffi.polyphemus_core.PointKind as UniffiPointKind
import uniffi.polyphemus_core.eventChannels as uniffiEventChannels
import uniffi.polyphemus_core.zooBgWindow as uniffiZooBgWindow
import uniffi.polyphemus_core.zooFan as uniffiZooFan
import uniffi.polyphemus_core.pointDose as uniffiPointDose
import uniffi.polyphemus_core.InsulinFamily as UniffiInsulinFamily
import uniffi.polyphemus_core.InsulinPresetSpec as UniffiInsulinPresetSpec
import uniffi.polyphemus_core.DecodedAdvert as UniffiDecodedAdvert
import uniffi.polyphemus_core.Forecast as UniffiForecast
import uniffi.polyphemus_core.ForecastStatus as UniffiForecastStatus
import uniffi.polyphemus_core.KovatchevParams as UniffiKovatchevParams
import uniffi.polyphemus_core.ModelDescriptor as UniffiModelDescriptor
import uniffi.polyphemus_core.MoodSummary as UniffiMoodSummary
import uniffi.polyphemus_core.EpisodeSummary as UniffiEpisodeSummary
import uniffi.polyphemus_core.GradeSplit as UniffiGradeSplit
import uniffi.polyphemus_core.HeatCell as UniffiHeatCell
import uniffi.polyphemus_core.HistBin as UniffiHistBin
import uniffi.polyphemus_core.TodBucket as UniffiTodBucket
import uniffi.polyphemus_core.PredictedTime as UniffiPredictedTime
import uniffi.polyphemus_core.TimeHead as UniffiTimeHead
import uniffi.polyphemus_core.StatSample as UniffiStatSample
import uniffi.polyphemus_core.SubBands as UniffiSubBands

/** Host builds: [StubNativeCore]. Calls with a try fail closed; the rest throw CoreException. */
class UniffiNativeCore : NativeCore {
    override fun roundtrip(msg: String): String = uniffiRoundtrip(msg)

    override fun decodeAdvert(payload: ByteArray): DecodedAdvert? =
        try {
            uniffiDecodeAdvert(payload).toModel()
        } catch (_: CoreException) {
            null
        }

    override fun advertCrc32(payload: ByteArray): Long = uniffiAdvertCrc32(payload)

    override fun kovatchevF(mgdl: Double): Double = uniffiKovatchevF(mgdl)

    override fun kovatchevFClinicalBatch(mgdl: DoubleArray): DoubleArray =
        uniffiKovatchevFClinicalBatch(mgdl.asList()).toDoubleArray()

    override fun kovatchevFInv(risk: Double): Double = uniffiKovatchevFInv(risk)

    // INFERENCE.md §§6-8

    override fun parseDescriptor(json: String): ModelDescriptor? = parseDescriptorOrRefusal(json).descriptor

    override fun parseDescriptorOrRefusal(json: String): DescriptorParse =
        try {
            DescriptorParse(uniffiParseDescriptor(json).toModel(), null)
        } catch (e: CoreException) {
            DescriptorParse(null, e.refusalText)
        }

    override fun causalSmooth(series: List<Double>, clampMin: Double?, clampMax: Double?, window: Int): List<Double> =
        uniffiCausalSmooth(series, clampMin, clampMax, window)

    override fun normalizeSample(desc: ModelDescriptor, raw: List<Double>): List<Double> =
        uniffiNormalizeSample(desc.toUniffi(), raw)

    override fun denormalizeSample(desc: ModelDescriptor, z: List<Double>): List<Double> =
        uniffiDenormalizeSample(desc.toUniffi(), z)

    override fun buildGraphInput(
        desc: ModelDescriptor,
        bg: List<Double>,
        doses: List<List<Double>>,
        announced: List<List<Double>>?,
        gapPatches: List<Int>,
        smoothingWindow: Int,
    ): GraphInput = uniffiBuildGraphInput(
        desc.toUniffi(), bg, doses, announced, gapPatches, smoothingWindow,
    ).toModel()

    override fun assembleDecode(
        desc: ModelDescriptor,
        headRaw: List<Double>,
        anchor: Double,
        carrySpread: List<Double>,
    ): Forecast = uniffiAssembleDecode(desc.toUniffi(), headRaw, anchor, carrySpread).toModel()

    override fun bandLine(desc: ModelDescriptor, f: Forecast, tau: Double): List<Double> =
        uniffiBandLine(desc.toUniffi(), f.toUniffi(), tau)

    override fun bandLineAt(desc: ModelDescriptor, qTauRisk: List<Double>, tau: Double): List<Double> =
        uniffiBandLineAt(desc.toUniffi(), qTauRisk, tau)

    /** Owns native memory; [close] releases it. */
    private class UniffiHead(val inner: UniffiHeadModel) : NativeHead {
        override fun setLora(w: LoraWeights?) = inner.setLora(w?.toUniffi())
        override fun hasLora(): Boolean = inner.hasLora()
        override fun stepStates(hidden: List<Float>): List<Double> = inner.stepStates(hidden)
        override fun forward(stepStates: List<Double>, nPatches: Int): List<Double> =
            inner.forward(stepStates, nPatches)
        override fun close() = inner.destroy()
    }

    override fun headOpen(bytes: ByteArray, spec: HeadSpec): NativeHead? =
        try {
            UniffiHead(UniffiHeadModel.parse(bytes, spec.toUniffi()))
        } catch (_: CoreException) {
            null
        }

    override fun loraTrain(
        head: NativeHead,
        desc: ModelDescriptor,
        samples: List<LoraSample>,
        config: LoraConfig,
        opts: LoraTrainOpts,
        progress: LoraProgressSink?,
    ): LoraTrainResult = uniffiLoraTrain(
        (head as UniffiHead).inner,
        desc.toUniffi(),
        samples.map { it.toUniffi() },
        config.toUniffi(),
        opts.toUniffi(),
        progress?.let { sink ->
            object : UniffiLoraProgress {
                override fun onEpoch(epoch: Int, epochs: Int, trainLoss: Double, holdoutLoss: Double) =
                    sink.onEpoch(epoch, epochs, trainLoss, holdoutLoss)
            }
        },
    ).toModel()

    override fun loraNew(
        config: LoraConfig,
        headSha256: String,
        dModel: Int,
        hidden: Int,
        outDim: Int,
        seed: Long,
    ): LoraWeights =
        uniffiLoraNew(config.toUniffi(), headSha256, dModel, hidden, outDim, seed).toModel()

    override fun loraGuard(
        head: NativeHead,
        desc: ModelDescriptor,
        samples: List<LoraSample>,
        weights: LoraWeights,
        opts: LoraGuardOpts,
    ): LoraGuardReport = uniffiLoraGuard(
        (head as UniffiHead).inner,
        desc.toUniffi(),
        samples.map { it.toUniffi() },
        weights.toUniffi(),
        opts.toUniffi(),
    ).toModel()

    override fun loraGuardOptsFit(): LoraGuardOpts = uniffiLoraGuardOptsFit().toModel()

    override fun loraSerialize(w: LoraWeights): ByteArray = uniffiLoraSerialize(w.toUniffi())

    override fun loraDeserialize(bytes: ByteArray): LoraWeights? =
        try {
            uniffiLoraDeserialize(bytes).toModel()
        } catch (_: CoreException) {
            null
        }

    override fun forecastDegeneracyCheck(desc: ModelDescriptor, forecast: Forecast): ForecastStatus =
        uniffiForecastDegeneracyCheck(desc.toUniffi(), forecast.toUniffi()).toModel()

    /** Fail-open `null`: a malformed time output must not crash a cycle; BG path unaffected. */
    override fun decodeTime(timeLogits: List<Double>, nBins: Int, binHours: Double): PredictedTime? =
        try {
            uniffiDecodeTime(timeLogits, nBins, binHours).toModel()
        } catch (_: CoreException) {
            null
        }

    // SPEC §3.3

    override fun gamma(total: Double, k: Double, theta: Double, durMin: Double): List<Double> =
        uniffiGamma(total, k, theta, durMin)

    override fun bateman(total: Double, durMin: Double, ka: Double, ke: Double): List<Double> =
        uniffiBateman(total, durMin, ka, ke)

    override fun bolusPkForDose(doseU: Double, k: Double, theta: Double, diaBaseHours: Double): BolusPk =
        uniffiBolusPkForDose(doseU, k, theta, diaBaseHours).let { BolusPk(it.k, it.theta, it.durationMin) }

    override fun insulinPresetCatalog(): List<InsulinPresetSpec> =
        uniffiInsulinPresetCatalog().map { it.toModel() }

    override fun bucketize(
        events: List<CurveEvent>,
        gridStartMs: Long,
        nSteps: Int,
        kind: CurveKind,
    ): List<Double> =
        uniffiBucketize(events.map { it.toUniffi() }, gridStartMs, nSteps, kind.toUniffi())

    override fun onBoard(events: List<CurveEvent>, atMs: Long, kind: CurveKind): Double =
        uniffiOnBoard(events.map { it.toUniffi() }, atMs, kind.toUniffi())

    override fun extendBasal(schedule: BasalSchedule, fromMs: Long, toMs: Long): List<CurveEvent> =
        uniffiExtendBasal(schedule.toUniffi(), fromMs, toMs).map { it.toModel() }

    override fun pointDose(record: DoseRecord): PointDose =
        uniffiPointDose(record.toUniffi()).let {
            PointDose(it.kind.toModel(), it.amount, it.gi, it.peakMin, it.durH)
        }

    override fun eventChannels(events: List<CurveEvent>, gridStartMs: Long, nSteps: Int): List<List<Double>> =
        uniffiEventChannels(
            events.mapNotNull { ev ->
                ev.point?.let { UniffiPointDose(ev.startMs, it.kind.toUniffi(), it.amount, it.gi, it.peakMin, it.durH) }
            },
            gridStartMs,
            nSteps,
        )

    override fun zooBgWindow(history: DoubleArray, ctx: Int, interpMaxSteps: Int): FloatArray? =
        uniffiZooBgWindow(history.toList(), ctx.toUInt(), interpMaxSteps.toUInt())?.toFloatArray()

    override fun zooFan(median: List<Double>, offsets: List<List<Double>>, clampMin: Double, clampMax: Double) =
        uniffiZooFan(median, offsets, clampMin, clampMax)

    /** Fail-closed to [AdvancedStats.EMPTY]; a malformed argument can't crash the stats screen. */
    override fun advancedStats(
        samples: List<StatSample>,
        targetLow: Int,
        targetHigh: Int,
        agpBins: Int,
    ): AdvancedStats =
        try {
            uniffiAdvancedStats(
                samples.map { it.toUniffi() },
                targetLow.toUShort(),
                targetHigh.toUShort(),
                agpBins.toUInt(),
            ).toModel()
        } catch (_: CoreException) {
            AdvancedStats.EMPTY
        }

    /** Cannot fail; kept fail-closed anyway. */
    override fun clinicalCuts(): ClinicalCuts =
        try {
            uniffiClinicalCuts().let { ClinicalCuts(it.veryLowMgdl, it.veryHighMgdl) }
        } catch (_: CoreException) {
            ClinicalCuts.UNAVAILABLE
        }

    /** Fail-closed to [MetricsSuite.EMPTY], which renders as "insufficient history". */
    override fun forecastMetricsSuite(
        windows: List<ForecastWindow>,
        horizonsMin: List<Int>,
        config: MetricsConfig,
        includeCgEga: Boolean,
    ): MetricsSuite =
        try {
            uniffiForecastMetricsSuite(
                windows.map { it.toUniffi() },
                horizonsMin.map { it.toUInt() },
                config.toUniffi(),
                includeCgEga,
            ).toModel()
        } catch (_: CoreException) {
            MetricsSuite.EMPTY
        }

    /** No lattice at all rather than a partial one, which would paint regions wrong, not absent. */
    override fun clarkeZoneGrid(
        truthAxisMgdl: List<Double>,
        predAxisMgdl: List<Double>,
    ): List<ClarkeZone> =
        try {
            uniffiClarkeZoneGrid(truthAxisMgdl, predAxisMgdl).map { it.toModel() }
        } catch (_: CoreException) {
            emptyList()
        }

    /** As [clarkeZoneGrid]: no lattice at all rather than a partial one. */
    override fun dtsZoneGrid(
        truthAxisMgdl: List<Double>,
        predAxisMgdl: List<Double>,
    ): List<DtsZone> =
        try {
            uniffiDtsZoneGrid(truthAxisMgdl, predAxisMgdl).map { it.toModel() }
        } catch (_: CoreException) {
            emptyList()
        }

    /** Cannot fail; an axis labelled from a guessed edge is worse than an unlabelled one. */
    override fun trendBinEdges(): List<Double> =
        try {
            uniffiTrendBinEdges()
        } catch (_: CoreException) {
            emptyList()
        }

    override fun alarmFanEdges(): AlarmFanEdges? =
        uniffiAlarmFanEdges()?.let { AlarmFanEdges(it.hypoIdx.toInt(), it.hyperIdx.toInt()) }

    // INFERENCE.md §8.4

    override fun conformalMinCalWindows(): Int = uniffiConformalMinCalWindows().toInt()

    /** Fail-closed to [ConformalFit.NONE], the same answer the core's own refusal path gives. */
    override fun fitQuantileConformal(
        windows: List<ForecastWindow>,
        minCalWindows: Int,
    ): ConformalFit =
        try {
            uniffiFitQuantileConformal(windows.map { it.toUniffi() }, minCalWindows.toUInt()).toModel()
        } catch (_: CoreException) {
            ConformalFit.NONE
        }

    /** `null` means the RAW fan to the one display surface that calls this. */
    override fun applyQuantileConformal(
        bandsMgdl: List<Double>,
        delta: List<Double>,
    ): List<Double>? =
        try {
            uniffiApplyQuantileConformal(bandsMgdl, delta)
        } catch (_: CoreException) {
            null
        }

    /** As [applyQuantileConformal], for the whole batch: core refuses rather than correct part. */
    override fun applyQuantileConformalBatch(
        fansMgdl: List<Double>,
        delta: List<Double>,
    ): List<Double>? =
        try {
            uniffiApplyQuantileConformalBatch(fansMgdl, delta)
        } catch (_: CoreException) {
            null
        }

    override fun defaultCarTuning(): CarTuning = uniffiDefaultCarTuning().toModel()

    /** NOT swallowed: constructor rejects degenerate terrain/tuning; a stub would hide that bug. */
    override fun createGameWorld(terrain: TerrainSpec, tuning: CarTuning, obstacles: List<Obstacle>): GameWorld =
        UniffiGameWorld(
            UniffiGameWorldObject.withObstacles(terrain.toUniffi(), tuning.toUniffi(), obstacles.map { it.toUniffi() }),
        )

    override fun defaultGolfTuning(): GolfTuning = uniffiDefaultGolfTuning().toModel()

    /** As [createGameWorld]: a terrain with no room for a cup is an error, not a silent stub. */
    override fun createGolfWorld(terrain: TerrainSpec, tuning: GolfTuning, obstacles: List<Obstacle>): GolfWorld =
        UniffiGolfWorld(
            UniffiGolfWorldObject.withObstacles(terrain.toUniffi(), tuning.toUniffi(), obstacles.map { it.toUniffi() }),
        )

    /** NOT swallowed: a body, clip set or hand-over that does not fit is the caller's to report. */
    override fun createRunWorld(spec: RunSpec): RunWorld = UniffiRunWorld(
        UniffiRunWorldObject(
            UniffiRunSpec(
                body = spec.body, anim = spec.anim, seed = spec.seed.toULong(),
                fullscreenVs = spec.fullscreenVs, backdropFs = spec.backdropFs,
                bodyVs = spec.bodyVs, bodyFs = spec.bodyFs,
                weights = spec.weights.asList(), poseEuler = spec.poseEuler.asList(), poseShift = spec.poseShift.asList(),
                eye = spec.eye.asList(), lookY = spec.lookY, fovDeg = spec.fovDeg, timeS = spec.timeS,
                bg = spec.bg.asList(), primary = spec.primary.asList(),
                secondary = spec.secondary.asList(), accent = spec.accent.asList(),
                width = spec.width.toUInt(), height = spec.height.toUInt(),
            ),
        ),
    )

    override fun runSound(event: RunEvent): RunSound =
        uniffiRunSound(UniffiRunEvent.entries[event.ordinal]).let { RunSound(it.rate.toInt(), it.pcm) }

    override fun runSong(stage: RunStage): RunSound =
        uniffiRunSong(stage.ordinal.toUInt()).let { RunSound(it.rate.toInt(), it.pcm) }
}

/** The enums cross by ordinal: both sides declare them in the same order. */
private class UniffiRunWorld(private val rust: UniffiRunWorldObject) : RunWorld {
    override fun input(input: RunInput) = rust.input(UniffiRunInput.entries[input.ordinal])

    override fun resize(width: Int, height: Int) = rust.resize(width.toUInt(), height.toUInt())

    override fun contextLost() = rust.contextLost()

    override fun frame(dtS: Float, songS: Float): RunFrame {
        val f = rust.frame(dtS, songS)
        return RunFrame(
            phase = RunPhase.entries[f.phase.ordinal],
            score = f.score.toInt(),
            pickups = f.pickups.toInt(),
            count = f.count.toInt(),
            stage = RunStage.entries[f.stage.toInt()],
            panel = f.panel,
            events = if (f.events.isEmpty()) emptyList() else f.events.map { RunEvent.entries[it.ordinal] },
        )
    }

    override fun stats(): RunStats = rust.stats().let { s ->
        RunStats(
            draws = s.draws.toInt(),
            triangles = s.triangles.toInt(),
            instances = s.instances.toInt(),
            sparks = s.sparks.toInt(),
            stepUs = s.stepUs.toInt(),
            drawUs = s.drawUs.toInt(),
        )
    }

    override fun close() = rust.close()
}

/** Holds `trackLength` locally: a per-frame FFI round trip is the cost the Rust solver avoids. */
private class UniffiGameWorld(private val rust: UniffiGameWorldObject) : GameWorld {
    override val trackLength: Float = rust.trackLength()

    override fun step(dtMs: Float, throttle: Float, brake: Float, boost: Float): CarState =
        rust.stepBoosted(dtMs, throttle, brake, boost).toModel()

    override fun state(): CarState = rust.state().toModel()

    override fun reset(): CarState = rust.reset().toModel()

    override fun resetAt(x: Float): CarState = rust.resetAt(x).toModel()

    /** Frees the Rust world now rather than at the next GC. */
    override fun close() = rust.close()
}

/** Holds `trackLength` and `cup` locally: both fixed at construction, so a round trip is waste. */
private class UniffiGolfWorld(private val rust: UniffiGolfWorldObject) : GolfWorld {
    override val trackLength: Float = rust.trackLength()

    override val cup: GolfCup = rust.cup().toModel()

    override fun step(dtMs: Float): BallState = rust.step(dtMs).toModel()

    override fun state(): BallState = rust.state().toModel()

    override fun shoot(vx: Float, vy: Float): BallState = rust.shoot(vx, vy).toModel()

    override fun teeAt(x: Float): BallState = rust.teeAt(x).toModel()

    override fun reset(): BallState = rust.reset().toModel()

    /** Frees the Rust world now rather than at the next GC. */
    override fun close() = rust.close()
}

private fun GolfTuning.toUniffi(): UniffiGolfTuning = UniffiGolfTuning(
    ballRadius = ballRadius,
    ballMass = ballMass,
    restitution = restitution,
    friction = friction,
    rollingDamping = rollingDamping,
    gravity = gravity,
    maxLaunchSpeed = maxLaunchSpeed,
    restSpeed = restSpeed,
    restHoldS = restHoldS,
)

private fun UniffiGolfTuning.toModel(): GolfTuning = GolfTuning(
    ballRadius = ballRadius,
    ballMass = ballMass,
    restitution = restitution,
    friction = friction,
    rollingDamping = rollingDamping,
    gravity = gravity,
    maxLaunchSpeed = maxLaunchSpeed,
    restSpeed = restSpeed,
    restHoldS = restHoldS,
)

private fun UniffiGolfCup.toModel(): GolfCup = GolfCup(x0 = x0, x1 = x1, rimY = rimY, depth = depth)

private fun UniffiGolfRun.toModel(): GolfRun = when (this) {
    UniffiGolfRun.PLAYING -> GolfRun.Playing
    UniffiGolfRun.HOLED -> GolfRun.Holed
}

private fun UniffiBallState.toModel(): BallState = BallState(
    x = x, y = y, vx = vx, vy = vy, angle = angle,
    atRest = atRest,
    airborne = airborne,
    strokes = strokes.toInt(),
    penalties = penalties.toInt(),
    impact = impact,
    run = run.toModel(),
)

private fun TerrainSpec.toUniffi(): UniffiTerrainSpec = UniffiTerrainSpec(
    heights = heights,
    dx = dx,
    worldHeight = worldHeight,
)

private fun Obstacle.toUniffi(): UniffiObstacle = UniffiObstacle(x = x, halfW = halfW, h = h, lift = lift, launch = launch)

private fun CarTuning.toUniffi(): UniffiCarTuning = UniffiCarTuning(
    chassisMass = chassisMass,
    chassisHalfLen = chassisHalfLen,
    chassisHalfHeight = chassisHalfHeight,
    wheelRadius = wheelRadius,
    wheelMass = wheelMass,
    suspensionRest = suspensionRest,
    suspensionTravel = suspensionTravel,
    suspensionStiffness = suspensionStiffness,
    suspensionDamping = suspensionDamping,
    motorTorque = motorTorque,
    brakeTorque = brakeTorque,
    maxWheelOmega = maxWheelOmega,
    grip = grip,
    tractionRelax = tractionRelax,
    gravity = gravity,
    crashTiltRad = crashTiltRad,
)

private fun UniffiCarTuning.toModel(): CarTuning = CarTuning(
    chassisMass = chassisMass,
    chassisHalfLen = chassisHalfLen,
    chassisHalfHeight = chassisHalfHeight,
    wheelRadius = wheelRadius,
    wheelMass = wheelMass,
    suspensionRest = suspensionRest,
    suspensionTravel = suspensionTravel,
    suspensionStiffness = suspensionStiffness,
    suspensionDamping = suspensionDamping,
    motorTorque = motorTorque,
    brakeTorque = brakeTorque,
    maxWheelOmega = maxWheelOmega,
    grip = grip,
    tractionRelax = tractionRelax,
    gravity = gravity,
    crashTiltRad = crashTiltRad,
)

private fun UniffiRunState.toModel(): RunState = when (this) {
    UniffiRunState.RUNNING -> RunState.Running
    UniffiRunState.CRASHED -> RunState.Crashed
    UniffiRunState.FINISHED -> RunState.Finished
}

private fun UniffiCarState.toModel(): CarState = CarState(
    x = x, y = y, angle = angle,
    vx = vx, vy = vy, angularVelocity = angularVelocity,
    rearX = rearX, rearY = rearY, rearAngle = rearAngle, rearOmega = rearOmega, rearContact = rearContact,
    frontX = frontX, frontY = frontY, frontAngle = frontAngle, frontOmega = frontOmega, frontContact = frontContact,
    rpm = rpm,
    throttleApplied = throttleApplied,
    impactImpulse = impactImpulse,
    roughness = roughness,
    airborne = airborne,
    distanceM = distanceM,
    run = run.toModel(),
    elapsedS = elapsedS,
    launched = launched,
    boosting = boosting,
)

private fun UniffiConformalFit.toModel(): ConformalFit = ConformalFit(
    delta = delta,
    steps = steps.toInt(),
    nQuantiles = nQuantiles.toInt(),
    nWindows = nWindows.toInt(),
    nCal = nCal.toInt(),
    nEval = nEval.toInt(),
    nRejected = nRejected.toInt(),
    minCalWindows = minCalWindows.toInt(),
    sufficient = sufficient,
    maxAbsDeltaMgdl = maxAbsDeltaMgdl,
    cov90Raw = cov90Raw,
    cov90Cal = cov90Cal,
    meanWidth90Raw = meanWidth90Raw,
    meanWidth90Cal = meanWidth90Cal,
)

private fun ForecastWindow.toUniffi(): UniffiForecastWindow = UniffiForecastWindow(
    bandsMgdl = bandsMgdl,
    medianBg = medianBg,
    realizedBg = realizedBg,
    lastBg = lastBg,
)

private fun MetricsConfig.toUniffi(): UniffiMetricsConfig = UniffiMetricsConfig(
    hypoThresholdMgdl = hypoThresholdMgdl,
    hyperThresholdMgdl = hyperThresholdMgdl,
    excursionPrecisionToleranceMgdl = excursionPrecisionToleranceMgdl,
    minSamples = minSamples.toUInt(),
)

private fun UniffiClarkeZone.toModel(): ClarkeZone = when (this) {
    UniffiClarkeZone.A -> ClarkeZone.A
    UniffiClarkeZone.B -> ClarkeZone.B
    UniffiClarkeZone.C -> ClarkeZone.C
    UniffiClarkeZone.D -> ClarkeZone.D
    UniffiClarkeZone.E -> ClarkeZone.E
}

private fun UniffiDtsZone.toModel(): DtsZone = when (this) {
    UniffiDtsZone.A -> DtsZone.A
    UniffiDtsZone.B -> DtsZone.B
    UniffiDtsZone.C -> DtsZone.C
    UniffiDtsZone.D -> DtsZone.D
    UniffiDtsZone.E -> DtsZone.E
}

private fun UniffiScoredPoint.toModel(): ScoredPoint = ScoredPoint(
    pred = pred,
    truth = truth,
    clarke = clarke.toModel(),
    dts = dts.toModel(),
    dtsRisk = dtsRisk,
)

private fun UniffiTrendMatrix.toModel(): TrendMatrix = TrendMatrix(
    counts = counts.map { it.toInt() },
    categoryN = categoryN.map { it.toInt() },
    categoryPct = categoryPct,
    n = n.toInt(),
)

private fun UniffiPointBlock.toModel(): PointBlock = PointBlock(
    rmsePoint = rmsePoint,
    maePoint = maePoint,
    rmseWinmean = rmseWinmean,
    maeWinmean = maeWinmean,
    mard = mard,
    clarkeA = clarkeA,
    clarkeAb = clarkeAb,
    clarkeD = clarkeD,
    clarkeE = clarkeE,
    dtsA = dtsA,
    dtsB = dtsB,
    dtsC = dtsC,
    dtsD = dtsD,
    dtsE = dtsE,
    dtsMeanAbsRisk = dtsMeanAbsRisk,
    skillPoint = skillPoint,
    points = points.map { it.toModel() },
)

private fun UniffiExcursionAccuracy.toModel(): ExcursionAccuracy = ExcursionAccuracy(
    recall = recall,
    precision = precision,
    nTrue = nTrue.toInt(),
    nPred = nPred.toInt(),
)

private fun UniffiHorizonMetrics.toModel(): HorizonMetrics = HorizonMetrics(
    horizonMin = horizonMin.toInt(),
    n = n.toInt(),
    sufficient = sufficient,
    band = band.toModel(),
    medianLine = medianLine.toModel(),
    rmsePersistPoint = rmsePersistPoint,
    rmsePersistWinmean = rmsePersistWinmean,
    bandCov50 = bandCov50,
    bandWidth50 = bandWidth50,
    bandCov90 = bandCov90,
    bandWidth90 = bandWidth90,
    hypo = hypo.toModel(),
    hyper = hyper.toModel(),
    trend = trend.toModel(),
)

private fun UniffiCgEgaRegion.toModel(): CgEgaRegion = CgEgaRegion(
    apPct = apPct,
    bePct = bePct,
    epPct = epPct,
    nAp = nAp.toInt(),
    nBe = nBe.toInt(),
    nEp = nEp.toInt(),
)

private fun UniffiCgEga.toModel(): CgEga = CgEga(
    hypo = hypo.toModel(),
    eu = eu.toModel(),
    hyper = hyper.toModel(),
)

private fun UniffiMetricsSuite.toModel(): MetricsSuite = MetricsSuite(
    horizons = horizons.map { it.toModel() },
    cgega = cgega?.toModel(),
    nWindows = nWindows.toInt(),
    nRejected = nRejected.toInt(),
    nSteps = nSteps.toInt(),
)

private fun StatSample.toUniffi(): UniffiStatSample = UniffiStatSample(
    tsMs = tsMs,
    tzOffsetMin = tzOffsetMin,
    bgMgdl = bgMgdl,
    carbsG = carbsG,
    bolusU = bolusU,
    basalU = basalU,
    steps = steps,
    mood = mood,
)

private fun UniffiSubBands.toModel(): SubBands = SubBands(
    veryLow = veryLow, low = low, inRange = inRange, high = high, veryHigh = veryHigh,
    veryLowBelow = veryLowBelow, veryHighAbove = veryHighAbove,
)

private fun UniffiAgpBin.toModel(): AgpBin = AgpBin(
    minuteOfDay = minuteOfDay.toInt(),
    p5 = p5, p25 = p25, p50 = p50, p75 = p75, p95 = p95,
)

private fun UniffiMoodSummary.toModel(): MoodSummary = MoodSummary(
    mean = mean, n = n.toInt(), min = min, max = max,
)

private fun UniffiTodBucket.toModel(): TodBucket = TodBucket(
    startMin = startMin.toInt(), n = n.toInt(), tir = tir, tbr = tbr, tar = tar,
)

private fun UniffiHistBin.toModel(): HistBin = HistBin(
    lo = lo, hi = hi, count = count.toInt(), frac = frac,
)

private fun UniffiEpisodeSummary.toModel(): EpisodeSummary = EpisodeSummary(
    count = count.toInt(),
    totalDurationMs = totalDurationMs,
    meanDurationMs = meanDurationMs,
    meanExtreme = meanExtreme,
    worstExtreme = worstExtreme,
)

private fun UniffiGradeSplit.toModel(): GradeSplit = GradeSplit(
    grade = grade, hypo = hypo, eu = eu, hyper = hyper,
)

private fun UniffiHeatCell.toModel(): HeatCell = HeatCell(
    dow = dow.toInt(), hour = hour.toInt(), n = n.toInt(), meanBg = meanBg, medianBg = medianBg,
)

private fun UniffiAdvancedStats.toModel(): AdvancedStats = AdvancedStats(
    nSamples = nSamples.toInt(),
    spanMs = spanMs,
    tir = tir, tbr = tbr, tar = tar,
    subBands = subBands.toModel(),
    gri = gri,
    lbgi = lbgi, hbgi = hbgi, mage = mage,
    meanBg = meanBg, sd = sd, cv = cv, gmi = gmi,
    totalCarbs = totalCarbs, totalBolus = totalBolus, totalBasal = totalBasal,
    meanDailyCarbs = meanDailyCarbs, tdd = tdd, bolusBasalRatio = bolusBasalRatio,
    meanSteps = meanSteps,
    mood = mood?.toModel(),
    agp = agp.map { it.toModel() },
    modd = modd,
    conga1 = conga1, conga2 = conga2, conga4 = conga4,
    jIndex = jIndex, mValue = mValue, adrr = adrr, dtdSd = dtdSd,
    grade = grade.toModel(),
    tod = tod.map { it.toModel() },
    histogram = histogram.map { it.toModel() },
    hypoEpisodes = hypoEpisodes.toModel(),
    hyperEpisodes = hyperEpisodes.toModel(),
    heatmap = heatmap.map { it.toModel() },
)

private fun UniffiCurveKind.toModel(): CurveKind = when (this) {
    UniffiCurveKind.CARB -> CurveKind.CARB
    UniffiCurveKind.INSULIN -> CurveKind.INSULIN
    UniffiCurveKind.EXERCISE -> CurveKind.EXERCISE
}

private fun CurveKind.toUniffi(): UniffiCurveKind = when (this) {
    CurveKind.CARB -> UniffiCurveKind.CARB
    CurveKind.INSULIN -> UniffiCurveKind.INSULIN
    CurveKind.EXERCISE -> UniffiCurveKind.EXERCISE
}

private fun UniffiPointKind.toModel(): PointKind = when (this) {
    UniffiPointKind.CARB -> PointKind.CARB
    UniffiPointKind.BOLUS -> PointKind.BOLUS
    UniffiPointKind.BASAL -> PointKind.BASAL
}

private fun PointKind.toUniffi(): UniffiPointKind = when (this) {
    PointKind.CARB -> UniffiPointKind.CARB
    PointKind.BOLUS -> UniffiPointKind.BOLUS
    PointKind.BASAL -> UniffiPointKind.BASAL
}

private fun DoseRecord.toUniffi(): UniffiDoseRecord = UniffiDoseRecord(
    startMs = startMs,
    kind = kind.toUniffi(),
    amount = amount,
    gi = gi,
    k = k,
    theta = theta,
    kaPerHour = kaPerHour,
    kePerHour = kePerHour,
    durationMin = durationMin,
    customCurve = customCurve,
)

private fun UniffiInsulinFamily.toModel(): InsulinFamily = when (this) {
    UniffiInsulinFamily.RAPID_GAMMA -> InsulinFamily.RapidGamma
    UniffiInsulinFamily.BASAL_BATEMAN -> InsulinFamily.BasalBateman
    else -> throw IllegalStateException("Unexpected UniffiInsulinFamily: $this")
}

// `preset` enum not projected: keys on stable [InsulinPresetSpec.label], not variant names.
private fun UniffiInsulinPresetSpec.toModel(): InsulinPresetSpec = InsulinPresetSpec(
    family = family.toModel(),
    label = label,
    gammaK = gammaK,
    gammaTheta = gammaTheta,
    diaBaseHours = diaBaseHours,
    kaPerHour = kaPerHour,
    kePerHour = kePerHour,
    actionMin = actionMin,
    citation = citation,
)

private fun UniffiCurveEvent.toModel(): CurveEvent = CurveEvent(
    startMs = startMs,
    stepMs = stepMs,
    kind = kind.toModel(),
    total = total,
    values = values,
)

private fun CurveEvent.toUniffi(): UniffiCurveEvent = UniffiCurveEvent(
    startMs = startMs,
    stepMs = stepMs,
    kind = kind.toUniffi(),
    total = total,
    values = values,
)

private fun BasalDoseSpec.toUniffi(): UniffiBasalDoseSpec = UniffiBasalDoseSpec(
    timeOfDayMin = timeOfDayMin,
    doseU = doseU,
    durationMin = durationMin,
    kaPerHour = kaPerHour,
    kePerHour = kePerHour,
)

private fun BasalSchedule.toUniffi(): UniffiBasalSchedule = UniffiBasalSchedule(
    tzOffsetMin = tzOffsetMin,
    doses = doses.map { it.toUniffi() },
)

private fun UniffiDecodedAdvert.toModel(): DecodedAdvert = DecodedAdvert(
    minFromStart = minFromStart,
    status = status,
    trendTenthsPerMin = trendTenthsPerMin,
    glucoseMgdl = glucoseMgdl,
    valid = valid,
    quality = quality,
    prev = prev.map { PrevGlucose(glucoseMgdl = it.glucoseMgdl, valid = it.valid, quality = it.quality) },
    crc32 = crc32,
)

private fun UniffiChannelStat.toModel(): ChannelStat = ChannelStat(mean = mean, std = std)

private fun ChannelStat.toUniffi(): UniffiChannelStat = UniffiChannelStat(mean = mean, std = std)

private fun UniffiTimeHead.toModel(): TimeHead = TimeHead(
    outputIndex = outputIndex, nBins = nBins, binHours = binHours,
)

private fun TimeHead.toUniffi(): UniffiTimeHead = UniffiTimeHead(
    outputIndex = outputIndex, nBins = nBins, binHours = binHours,
)

private fun UniffiPredictedTime.toModel(): PredictedTime = PredictedTime(
    probs = probs, predictedHour = predictedHour, resultantR = resultantR,
    nBins = nBins, binHours = binHours,
)

private fun UniffiKovatchevParams.toModel(): KovatchevParams = KovatchevParams(
    scale = scale, power = power, offset = offset,
    bgClampMin = bgClampMin, bgClampMax = bgClampMax,
)

private fun KovatchevParams.toUniffi(): UniffiKovatchevParams = UniffiKovatchevParams(
    scale = scale, power = power, offset = offset,
    bgClampMin = bgClampMin, bgClampMax = bgClampMax,
)

private fun UniffiDoseChannel.toModel(): DoseChannel = DoseChannel(
    name = name,
    stat = stat.toModel(),
    transform = when (transform) {
        UniffiDoseTransform.LOG1P -> DoseTransform.LOG1P
        UniffiDoseTransform.LOG_RATIO -> DoseTransform.LOG_RATIO
    },
    reference = reference,
)

private fun DoseChannel.toUniffi(): UniffiDoseChannel = UniffiDoseChannel(
    name = name,
    stat = stat.toUniffi(),
    transform = when (transform) {
        DoseTransform.LOG1P -> UniffiDoseTransform.LOG1P
        DoseTransform.LOG_RATIO -> UniffiDoseTransform.LOG_RATIO
    },
    reference = reference,
)

private fun UniffiInputLayout.toModel(): InputLayout = when (this) {
    UniffiInputLayout.CURVES -> InputLayout.CURVES
    UniffiInputLayout.EVENTS -> InputLayout.EVENTS
}

private fun InputLayout.toUniffi(): UniffiInputLayout = when (this) {
    InputLayout.CURVES -> UniffiInputLayout.CURVES
    InputLayout.EVENTS -> UniffiInputLayout.EVENTS
}

private fun UniffiModelDescriptor.toModel(): ModelDescriptor = ModelDescriptor(
    bg = bg.toModel(),
    doses = doses.map { it.toModel() },
    inputLayout = inputLayout.toModel(),
    blind = blind,
    ropeBase = ropeBase,
    quantileSpreadMin = quantileSpreadMin,
    spreadTieBeta = spreadTieBeta,
    negFill = negFill,
    predictionHorizonHours = predictionHorizonHours,
    maxContextPatches = maxContextPatches,
    minContextPatches = minContextPatches,
    patchSize = patchSize,
    nInputFeatures = nInputFeatures,
    seqLen = seqLen,
    dModel = dModel,
    archVersion = archVersion,
    kovatchev = kovatchev.toModel(),
    conformalEnabled = conformalEnabled,
    time = time?.toModel(),
    head = head?.toModel(),
)

private fun ModelDescriptor.toUniffi(): UniffiModelDescriptor = UniffiModelDescriptor(
    bg = bg.toUniffi(),
    doses = doses.map { it.toUniffi() },
    inputLayout = inputLayout.toUniffi(),
    blind = blind,
    ropeBase = ropeBase,
    quantileSpreadMin = quantileSpreadMin,
    spreadTieBeta = spreadTieBeta,
    negFill = negFill,
    predictionHorizonHours = predictionHorizonHours,
    maxContextPatches = maxContextPatches,
    minContextPatches = minContextPatches,
    patchSize = patchSize,
    nInputFeatures = nInputFeatures,
    seqLen = seqLen,
    dModel = dModel,
    archVersion = archVersion,
    kovatchev = kovatchev.toUniffi(),
    conformalEnabled = conformalEnabled,
    time = time?.toUniffi(),
    head = head?.toUniffi(),
)

private fun UniffiGraphInput.toModel(): GraphInput = GraphInput(
    nCtx = nCtx,
    t = t,
    patchDim = patchDim,
    nHorizon = nHorizon,
    patches = patches.toFloatArray(),
    attnMask = attnMask.toFloatArray(),
    anchor = anchor,
    firstForecastPatch = firstForecastPatch,
)

private fun HeadTensorSpec.toUniffi(): UniffiHeadTensorSpec = UniffiHeadTensorSpec(name, shape)

private fun UniffiHeadTensorSpec.toModel(): HeadTensorSpec = HeadTensorSpec(name, shape)

private fun HeadSpec.toUniffi(): UniffiHeadSpec = UniffiHeadSpec(
    file = file,
    dtype = dtype,
    byteOrder = byteOrder,
    activation = activation,
    sha256 = sha256,
    dModel = dModel,
    hidden = hidden,
    outDim = outDim,
    decoder = decoder,
    tensors = tensors.map { it.toUniffi() },
)

private fun UniffiHeadSpec.toModel(): HeadSpec = HeadSpec(
    file = file,
    dtype = dtype,
    byteOrder = byteOrder,
    activation = activation,
    sha256 = sha256,
    dModel = dModel,
    hidden = hidden,
    outDim = outDim,
    decoder = decoder,
    tensors = tensors.map { it.toModel() },
)

private fun LoraConfig.toUniffi(): UniffiLoraConfig =
    UniffiLoraConfig(rank, alpha, targetHidden, targetL0, targetL1, targetL2)

private fun UniffiLoraConfig.toModel(): LoraConfig =
    LoraConfig(rank, alpha, targetHidden, targetL0, targetL1, targetL2)

private fun LoraWeights.toUniffi(): UniffiLoraWeights =
    UniffiLoraWeights(config.toUniffi(), headSha256, dModel, hidden, outDim, params)

private fun UniffiLoraWeights.toModel(): LoraWeights =
    LoraWeights(config.toModel(), headSha256, dModel, hidden, outDim, params)

private fun LoraSample.toUniffi(): UniffiLoraSample =
    UniffiLoraSample(hidden, anchor, targetBg, nPatches, hiddenPert, probeDoseU)

private fun LoraObjective.toUniffi(): UniffiLoraObjective = when (this) {
    LoraObjective.MEAN_RMSE -> UniffiLoraObjective.MEAN_RMSE
    LoraObjective.DTS_A -> UniffiLoraObjective.DTS_A
    LoraObjective.DOSE_RESPONSE -> UniffiLoraObjective.DOSE_RESPONSE
}

private fun UniffiLoraObjective.toModel(): LoraObjective = when (this) {
    UniffiLoraObjective.MEAN_RMSE -> LoraObjective.MEAN_RMSE
    UniffiLoraObjective.DTS_A -> LoraObjective.DTS_A
    UniffiLoraObjective.DOSE_RESPONSE -> LoraObjective.DOSE_RESPONSE
}

private fun LoraTrainOpts.toUniffi(): UniffiLoraTrainOpts =
    UniffiLoraTrainOpts(epochs, lr, holdoutFrac, weightDecay, seed, distillWeight, objective.toUniffi())

private fun LoraGuardOpts.toUniffi(): UniffiLoraGuardOpts = UniffiLoraGuardOpts(
    maxWindows, minWindows, minFrozenResponse,
    minRetention, maxRetention, minSignAgreement,
)

private fun UniffiLoraGuardOpts.toModel(): LoraGuardOpts = LoraGuardOpts(
    maxWindows, minWindows, minFrozenResponse,
    minRetention, maxRetention, minSignAgreement,
)

private fun UniffiLoraGuardReport.toModel(): LoraGuardReport = LoraGuardReport(
    verdict = when (verdict) {
        UniffiLoraGuardVerdict.PASS -> LoraGuardVerdict.PASS
        UniffiLoraGuardVerdict.BLOCKED -> LoraGuardVerdict.BLOCKED
        UniffiLoraGuardVerdict.INCONCLUSIVE -> LoraGuardVerdict.INCONCLUSIVE
    },
    nWindows = nWindows,
    frozenResponseMgdl = frozenResponseMgdl,
    adaptedResponseMgdl = adaptedResponseMgdl,
    retention = retention,
    signAgreement = signAgreement,
    why = why,
)

private fun UniffiLoraTrainReport.toModel(): LoraTrainReport = LoraTrainReport(
    nTrain = nTrain,
    nHoldout = nHoldout,
    epochsRun = epochsRun,
    trainLossFirst = trainLossFirst,
    trainLossLast = trainLossLast,
    holdoutLossBefore = holdoutLossBefore,
    holdoutLossAfter = holdoutLossAfter,
    improved = improved,
    lossHistory = lossHistory,
    holdoutHistory = holdoutHistory,
    bestEpoch = bestEpoch,
    nPaired = nPaired,
    distillScale = distillScale,
    distillHistory = distillHistory,
    guard = guard?.toModel(),
    objective = objective.toModel(),
    metricBefore = metricBefore,
    metricAfter = metricAfter,
    metricHistory = metricHistory,
    nEpochsGated = nEpochsGated,
)

private fun UniffiLoraTrainResult.toModel(): LoraTrainResult =
    LoraTrainResult(weights.toModel(), report.toModel())

private fun UniffiForecast.toModel(): Forecast = Forecast(
    medianRisk = medianRisk,
    qTauRisk = qTauRisk,
    medianBg = medianBg,
    bandsMgdl = bandsMgdl,
)

private fun Forecast.toUniffi(): UniffiForecast = UniffiForecast(
    medianRisk = medianRisk,
    qTauRisk = qTauRisk,
    medianBg = medianBg,
    bandsMgdl = bandsMgdl,
)

/** The crate's own text; the generated `message` wraps it in `reason=`, which no UI wants. */
private val CoreException.refusalText: String
    get() = when (this) {
        is CoreException.Decode -> reason
        is CoreException.Internal -> reason
    }

private fun UniffiForecastStatus.toModel(): ForecastStatus = when (this) {
    UniffiForecastStatus.OK -> ForecastStatus.OK
    UniffiForecastStatus.NON_FINITE -> ForecastStatus.NON_FINITE
    UniffiForecastStatus.RAIL_PINNED -> ForecastStatus.RAIL_PINNED
    UniffiForecastStatus.COLLAPSED_BAND -> ForecastStatus.COLLAPSED_BAND
    UniffiForecastStatus.MISORDERED_QUANTILES -> ForecastStatus.MISORDERED_QUANTILES
}
