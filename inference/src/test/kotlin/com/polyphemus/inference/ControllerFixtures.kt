package com.polyphemus.inference

import com.polyphemus.core.common.PolyphemusDispatchers
import com.polyphemus.core.model.BackendId
import com.polyphemus.core.model.ChannelStat
import com.polyphemus.core.model.DoseChannel
import com.polyphemus.core.model.DoseTransform
import com.polyphemus.core.model.GraphInput
import com.polyphemus.core.model.HeadSpec
import com.polyphemus.core.model.InputLayout
import com.polyphemus.core.model.KovatchevParams
import com.polyphemus.core.model.LoraConfig
import com.polyphemus.core.model.LoraWeights
import com.polyphemus.core.model.ModelDescriptor
import com.polyphemus.core.model.ModelPrediction
import com.polyphemus.core.nativecore.StubNativeCore
import com.polyphemus.inference.backend.BackendCaps
import com.polyphemus.inference.backend.GraphOutput
import com.polyphemus.inference.backend.GraphTensors
import com.polyphemus.inference.backend.InferenceBackend
import com.polyphemus.inference.backend.LoadedModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.io.File
import java.nio.FloatBuffer

internal const val FIXTURE_NOW = 1_700_000_000_000L

internal val FIXTURE_ADAPTER = LoraWeights(
    config = LoraConfig(rank = 1, alpha = 1.0, targetHidden = true, targetL0 = false, targetL1 = false, targetL2 = false),
    headSha256 = "",
    dModel = 4,
    hidden = 4,
    outDim = 7,
    params = emptyList(),
)

internal class FixtureDispatchers(
    override val inference: CoroutineDispatcher = Dispatchers.Unconfined,
    override val default: CoroutineDispatcher = Dispatchers.Unconfined,
) : PolyphemusDispatchers {
    override val main = Dispatchers.Unconfined
    override val io = Dispatchers.Unconfined
    override val game = Dispatchers.Unconfined
}

internal object EmptyHistory : BgHistoryProvider {
    override suspend fun dosingBgSeries(maxSteps: Int, minSteps: Int): BgSeries? = null
    override suspend fun recentBgSeries(maxSteps: Int, minSteps: Int): BgSeries? = null
}

internal class RecordingPredictions(private val last: List<ModelPrediction>? = null) : PredictionStore {
    val persisted = mutableListOf<ModelPrediction>()

    override suspend fun persist(cycleTsMs: Long, predictions: List<ModelPrediction>) {
        persisted += predictions
    }

    override suspend fun loadLast(): List<ModelPrediction>? = last
}

/** A fresh copy per parse, as the crate returns: identity changes on every discover. */
internal open class DescriptorCore(private val descriptor: ModelDescriptor = fixtureDescriptor()) :
    StubNativeCore() {
    override fun parseDescriptor(json: String): ModelDescriptor? = descriptor.copy()
}

/** Loads anything whose .pte exists; [run] answers an empty head. */
internal open class FakeXnnpack : InferenceBackend {
    override val id = BackendId.EXECUTORCH_XNNPACK_FP32
    override val caps = BackendCaps()

    private class Handle(override val id: String, override val caps: BackendCaps) : LoadedModel

    override fun load(desc: ModelDescriptor, pte: File): LoadedModel = Handle(pte.name, caps)

    override fun run(m: LoadedModel, x: GraphTensors): GraphOutput = GraphOutput(FloatArray(0))

    override fun close(m: LoadedModel) = Unit
}

internal fun fixtureDescriptor(head: HeadSpec? = null) = ModelDescriptor(
    bg = ChannelStat(0.0, 1.0),
    doses = listOf("carb_intake", "insulin_combined").map {
        DoseChannel(it, ChannelStat(0.0, 1.0), DoseTransform.LOG1P, 0.0)
    },
    inputLayout = InputLayout.CURVES,
    blind = false,
    ropeBase = 1000,
    quantileSpreadMin = 1e-3,
    spreadTieBeta = 1.0,
    negFill = -30000.0,
    predictionHorizonHours = 2,
    maxContextPatches = 8,
    minContextPatches = 4,
    patchSize = 6,
    nInputFeatures = 4,
    seqLen = 12,
    dModel = 4,
    archVersion = "risk-v7",
    kovatchev = KovatchevParams(
        scale = 2.2211457449985317,
        power = 1.084,
        offset = 5.540076976170212,
        bgClampMin = 40.0,
        bgClampMax = 400.0,
    ),
    conformalEnabled = false,
    head = head,
)

internal fun fixtureHeadSpec(file: String) = HeadSpec(
    file = file,
    dtype = "f32",
    byteOrder = "le",
    activation = "gelu",
    sha256 = "0".repeat(64),
    dModel = 4,
    hidden = 4,
    outDim = 7,
    decoder = "learned-step-weights",
    tensors = emptyList(),
)

/** `<id>.descriptor.json` naming `<id>.xnnpack.pte`; [pte] false leaves the artifact out. */
internal fun seedModel(dir: File, id: String, pte: Boolean = true) {
    File(dir, "$id.descriptor.json").writeText("""{"id":"$id","artifact":"$id.xnnpack.pte"}""")
    if (pte) File(dir, "$id.xnnpack.pte").writeText("pte-bytes")
}

internal fun flatSeries(n: Int = 48, anchorTsMs: Long = FIXTURE_NOW) = BgSeries(
    mgdl = DoubleArray(n) { 120.0 },
    anchorTsMs = anchorTsMs,
    gridStartMs = anchorTsMs - (n - 1) * 300_000L,
)

internal fun emptyGraphInput() = GraphInput(
    nCtx = 0,
    t = 0,
    patchDim = 0,
    nHorizon = 0,
    patches = FloatArray(0),
    attnMask = FloatArray(0),
    anchor = 120.0,
    firstForecastPatch = 0,
)

internal fun emptyTensors() = GraphTensors(
    patches = FloatBuffer.allocate(0),
    mask = FloatBuffer.allocate(0),
    t = 0,
    patchDim = 0,
    nHorizon = 0,
)
