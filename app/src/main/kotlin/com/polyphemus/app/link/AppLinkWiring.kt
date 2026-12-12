package com.polyphemus.app.link

import android.content.Context
import android.os.PowerManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.util.Base64
import com.polyphemus.app.notify.BgGlanceComputer
import com.polyphemus.app.notify.GlanceReadings
import com.polyphemus.app.notify.GlyStatus
import com.polyphemus.app.notify.PredictiveCrossing
import com.polyphemus.app.notify.SUMMARY_MAX
import com.polyphemus.app.notify.TREND_FIT_POINTS
import com.polyphemus.core.model.UiText
import com.polyphemus.app.notify.directionOf
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import com.polyphemus.core.model.AlarmFanEdges
import com.polyphemus.core.model.AlertThresholds
import com.polyphemus.core.model.CgmSourceId
import com.polyphemus.core.model.CgmSourceTelemetry
import com.polyphemus.core.model.InferenceState
import com.polyphemus.core.model.ModelPrediction
import com.polyphemus.core.model.ReadingFlag
import com.polyphemus.core.model.ReadingProvenance
import com.polyphemus.core.model.StatsWindow
import com.polyphemus.core.model.displayed
import com.polyphemus.data.PolyphemusRepository
import com.polyphemus.data.stats.StatsRepository
import com.polyphemus.link.LowPowerProvider
import com.polyphemus.link.LinkExtendedSource
import com.polyphemus.link.LinkGlanceSource
import com.polyphemus.link.crypto.NonceStore
import com.polyphemus.link.crypto.LinkDevice
import com.polyphemus.link.crypto.LinkDeviceStore
import com.polyphemus.link.crypto.LinkKeyMaterial
import com.polyphemus.link.crypto.LinkPairingStore
import com.polyphemus.link.crypto.LinkStores
import com.polyphemus.link.proto.LinkDisplay
import com.polyphemus.link.proto.LinkForecast
import com.polyphemus.link.proto.LinkHistory
import com.polyphemus.link.proto.LinkOutlook
import com.polyphemus.link.proto.LinkProvenance
import com.polyphemus.link.proto.LinkPush
import com.polyphemus.link.proto.LinkStats
import com.polyphemus.link.proto.LinkStatsWindow
import com.polyphemus.link.proto.LinkStatus
import com.polyphemus.link.proto.LinkTrend
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val GRID_MS = 300_000L

/** Staleness/signal loss off the last MEASURED reading's age; lowPowerSuspending set later. */
class AppLinkGlanceSource(
    private val repository: PolyphemusRepository,
    private val inferenceState: StateFlow<InferenceState>,
    // Providers, not values: capturing at construction would freeze the link to boot-time config.
    private val thresholdsProvider: () -> AlertThresholds,
    private val edgesProvider: () -> AlarmFanEdges?,
    private val lossMinProvider: () -> Int,
    /** The sensor's own arrow, live; null where its family sends none. */
    private val sensorTelemetry: suspend (CgmSourceId) -> CgmSourceTelemetry?,
    /** Resolved per push, so the link follows a language switch. */
    private val resolveText: (UiText) -> String,
    private val staleMin: Int = STALE_MIN,
) : LinkGlanceSource {

    override suspend fun currentGlance(nowMs: Long): LinkPush? {
        val src = repository.authoritativeSourceId() ?: return null
        // 36 rows, not 1: the newest MEASUREMENT can sit behind gap fills.
        val rows = repository.recentReadings(src, 36)
        val readings = GlanceReadings.create(rows)
        val latest = readings.latest ?: return null

        // The bottom bar's rule, so the arrow here and there agree.
        val direction = directionOf(latest, sensorTelemetry(src)) { rows.take(TREND_FIT_POINTS) }
        val state = inferenceState.value
        val thresholds = thresholdsProvider()
        val edges = edgesProvider()
        // The one shared computation, so link and notification agree by construction.
        val g = BgGlanceComputer.compute(
            readings = readings,
            state = state,
            thresholds = thresholds,
            edges = edges,
            lossMin = lossMinProvider(),
            staleMin = staleMin,
            nowMs = nowMs,
            trend = direction?.trend,
        )
        val ageMs = (nowMs - latest.rxWallMs).coerceAtLeast(0L)
        val s = BgGlanceComputer.status(state, thresholds, edges, nowMs, ageMs, staleMin, readings.lastMeasured)
        val outlook = when (s) {
            is GlyStatus.Void -> LinkOutlook(LinkOutlook.State.VOID)
            GlyStatus.Stable -> LinkOutlook(LinkOutlook.State.STABLE)
            GlyStatus.Unsure -> LinkOutlook(LinkOutlook.State.UNSURE)
            is GlyStatus.Excursion -> LinkOutlook(
                if (s.kind == PredictiveCrossing.Kind.HYPO) LinkOutlook.State.HYPO else LinkOutlook.State.HYPER,
                (s.atMs - nowMs).coerceAtLeast(0L),
            )
            is GlyStatus.Now -> LinkOutlook(
                if (s.kind == PredictiveCrossing.Kind.HYPO) LinkOutlook.State.HYPO else LinkOutlook.State.HYPER,
                0L,
            )
        }

        return LinkPush(
            bgMgdl = g.bgMgdl,
            trendTenths = g.trendTenths,
            bgTrend = direction?.trend?.toLinkTrend(),
            bgTrendFitted = direction?.reported == false,
            readingAgeMs = g.readingAgeMs,
            alertBand = g.band,
            forecastStatus = g.forecastStatus,
            fcEndMgdl = g.fcEndMgdl,
            fcHorizonSteps = g.horizonSteps,
            fcTrend = g.fcTrend.toLinkTrend(),
            summary = resolveText(g.summary).take(SUMMARY_MAX),
            status = LinkStatus(
                stale = g.stale,
                signalLoss = g.signalLoss,
                warmup = g.warmup,
                predictedLowCrossing = g.predictedLowCrossing,
                predictedHighCrossing = g.predictedHighCrossing,
                alarmActive = g.alarmActive,
                // Frozen wire semantics: true in warmup too, where fcEnd is null.
                forecastUnavailable = g.fcEndMgdl == null,
            ),
            outlook = outlook,
        )
    }

    private fun com.polyphemus.app.notify.GlanceTrend.toLinkTrend(): LinkTrend = when (this) {
        com.polyphemus.app.notify.GlanceTrend.RISING_FAST -> LinkTrend.RISING_FAST
        com.polyphemus.app.notify.GlanceTrend.RISING -> LinkTrend.RISING
        com.polyphemus.app.notify.GlanceTrend.FLAT -> LinkTrend.FLAT
        com.polyphemus.app.notify.GlanceTrend.FALLING -> LinkTrend.FALLING
        com.polyphemus.app.notify.GlanceTrend.FALLING_FAST -> LinkTrend.FALLING_FAST
    }

    companion object {
        /** Minutes; the display record carries it so a peripheral ages the glance by this rule. */
        const val STALE_MIN = 15
    }
}

/** SPEC/link.md §5.4–§5.7 off the authoritative source and the phone's own settings. */
class AppLinkExtendedSource(
    private val repository: PolyphemusRepository,
    private val inferenceState: StateFlow<InferenceState>,
    /** §8.4 fan in bandsMgdl's layout, or null to send the raw fan; as the BG panel draws it. */
    private val calibratedBands: suspend (ModelPrediction) -> List<Double>?,
    private val stats: StatsRepository,
    private val display: suspend () -> LinkDisplay,
    private val clock: () -> Long = System::currentTimeMillis,
) : LinkExtendedSource {

    override suspend fun history(nowMs: Long, slots: Int): LinkHistory? {
        val src = repository.authoritativeSourceId() ?: return null
        val end = nowMs / GRID_MS * GRID_MS
        val start = end - (slots - 1) * GRID_MS
        val mgdl = IntArray(slots) { -1 }
        val provenance = IntArray(slots)
        for (r in repository.readingsInRange(src, start, end)) {
            val i = ((r.tsMs - start) / GRID_MS).toInt()
            val bg = r.bgMgdl ?: continue
            if (i !in 0 until slots || r.flag == ReadingFlag.INVALID || bg !in 0..MAX_SLOT_MGDL) continue
            mgdl[i] = bg
            provenance[i] = when {
                r.provenance == ReadingProvenance.INTERPOLATED -> LinkProvenance.INTERPOLATED
                r.flag == ReadingFlag.WARMUP -> LinkProvenance.WARMUP
                else -> LinkProvenance.MEASURED
            }
        }
        return LinkHistory(start, mgdl, provenance)
    }

    override suspend fun forecast(): LinkForecast {
        val p = inferenceState.value.selectedPrediction
        if (p == null || p.horizonSteps == 0 || p.bandsMgdl.size != p.horizonSteps * p.nQuantiles) return WITHDRAWN
        val cal = runCatching { calibratedBands(p) }.getOrNull()?.takeIf { it.size == p.bandsMgdl.size }
        // Calibrated at full length: the §8.4 delta is shaped to the model's own horizon.
        val shown = p.displayed()
        return LinkForecast(
            anchorTsMs = p.anchorTsMs,
            anchorMgdl = p.lastBg,
            status = p.status,
            // Stamped inside a cycle; once readings stop, only the anchor's age shows it.
            stale = p.stale || clock() - p.anchorTsMs > AppLinkGlanceSource.STALE_MIN * 60_000L,
            calibrated = cal != null,
            stepMin = (p.stepMs / 60_000L).toInt(),
            levels = p.nQuantiles,
            median = shown.medianBg.toDoubleArray(),
            fan = (cal?.take(shown.bandsMgdl.size) ?: shown.bandsMgdl).toDoubleArray(),
        )
    }

    override suspend fun stats(): LinkStats {
        val target = stats.currentTargetRange()
        val windows = StatsWindow.entries.map { w ->
            val s = stats.localStats(w)
            LinkStatsWindow(
                days = w.days,
                nSamples = s.nSamples,
                veryLow = s.subBands.veryLow,
                low = s.subBands.low,
                inRange = s.subBands.inRange,
                high = s.subBands.high,
                veryHigh = s.subBands.veryHigh,
                meanMgdl = s.meanBg,
                sdMgdl = s.sd,
                cvPct = s.cv,
                gmiPct = s.gmi,
            )
        }
        return LinkStats(target.lowMgdl, target.highMgdl, windows)
    }

    override suspend fun display(): LinkDisplay = display.invoke()

    private companion object {
        /** A history slot carries 12 bits of mg/dL (§5.4). */
        const val MAX_SLOT_MGDL = 4095

        val WITHDRAWN = LinkForecast(
            anchorTsMs = 0L,
            anchorMgdl = Double.NaN,
            status = null,
            stale = false,
            calibrated = false,
            stepMin = 5,
            levels = 7,
            median = DoubleArray(0),
            fan = DoubleArray(0),
        )
    }
}

/** A failed battery read fails OPEN (not low-power), so the push is never wrongly muted. */
class AndroidLowPowerProvider(
    private val context: Context,
    private val enabled: suspend () -> Boolean,
    private val thresholdPercent: suspend () -> Int,
    private val useOsSaver: suspend () -> Boolean,
) : LowPowerProvider {
    private val pm = context.getSystemService(PowerManager::class.java)

    override suspend fun isLowPower(): Boolean {
        if (!enabled()) return false
        if (useOsSaver() && pm?.isPowerSaveMode == true) return true
        val pct = batteryPercent() ?: return false
        return pct <= thresholdPercent()
    }

    private fun batteryPercent(): Int? = runCatching {
        val bm = context.getSystemService(android.os.BatteryManager::class.java)
        bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
    }.getOrNull()
}

/** kv rows `watch.<id>.*`, one namespace per pairing; `watch.devices` lists them. */
class RoomLinkStores(private val repository: PolyphemusRepository, context: Context) : LinkStores {
    private val cipher = LinkKeyCipher(context)

    override val devices: LinkDeviceStore = RoomLinkDeviceStore(repository)
    override fun pairing(id: String): LinkPairingStore = RoomLinkPairingStore(repository, cipher, id)
    override fun nonces(id: String): NonceStore = RoomNonceStore(repository, id)
}

/** `id,name,address` rows joined by `;`; ids and advertised names carry neither separator. */
class RoomLinkDeviceStore(private val repository: PolyphemusRepository) : LinkDeviceStore {
    /** Each change rewrites one row; links on other coroutines lose rows without it. */
    private val lock = Mutex()

    override suspend fun load(): List<LinkDevice> = lock.withLock {
        dropSingleLinkPairing()
        decode(repository.getKv(KEY_DEVICES))
    }

    override suspend fun put(device: LinkDevice) = lock.withLock {
        write(decode(repository.getKv(KEY_DEVICES)).filterNot { it.id == device.id } + device)
    }

    override suspend fun remove(id: String) = lock.withLock {
        write(decode(repository.getKv(KEY_DEVICES)).filterNot { it.id == id })
    }

    private suspend fun write(list: List<LinkDevice>) = repository.putKv(
        KEY_DEVICES,
        list.joinToString(";") { "${it.id},${it.name},${it.address.orEmpty()}" },
        System.currentTimeMillis(),
    )

    /** The one-link rows name no device, so they cannot be keyed; that pairing is re-made. */
    private suspend fun dropSingleLinkPairing() {
        if (repository.getKv(LEGACY_BONDED) != "1") return
        val now = System.currentTimeMillis()
        repository.putKv(LEGACY_BONDED, "0", now)
        repository.putKv(LEGACY_MATERIAL, "", now)
    }

    private fun decode(raw: String?): List<LinkDevice> = raw.orEmpty().split(';').mapNotNull { row ->
        val f = row.split(',')
        if (f.size != 3 || f[0].isBlank() || f[1].isBlank()) null else LinkDevice(f[0], f[1], f[2].ifBlank { null })
    }

    private companion object {
        const val KEY_DEVICES = "watch.devices"
        const val LEGACY_BONDED = "watch.paired"
        const val LEGACY_MATERIAL = "watch.keymaterial"
    }
}

class RoomNonceStore(private val repository: PolyphemusRepository, private val deviceId: String) : NonceStore {
    override suspend fun loadCeiling(epoch: Int): Long =
        repository.getKv(key(epoch))?.toLongOrNull() ?: 0L

    override suspend fun recordCeiling(epoch: Int, seq: Long) {
        val prev = repository.getKv(key(epoch))?.toLongOrNull() ?: 0L
        if (seq > prev) repository.putKv(key(epoch), seq.toString(), System.currentTimeMillis())
    }

    override suspend fun clear() {
        // The epoch space is tiny; clear the ones we might have written.
        for (e in 0..255) {
            if (repository.getKv(key(e)) != null) repository.putKv(key(e), "0", System.currentTimeMillis())
        }
    }

    private fun key(epoch: Int) = "watch.$deviceId.nonce.$epoch"
}

/** On-disk: base64(iv):base64(ct). StrongBox preferred, TEE fallback; :app owns the Keystore. */
internal class LinkKeyCipher(context: Context) {
    private val appContext = context.applicationContext

    fun wrap(plain: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val ct = cipher.doFinal(plain)
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(ct, Base64.NO_WRAP)
    }

    /** Throws on any envelope this key didn't produce; caller catches for the legacy fallback. */
    fun unwrap(packed: String): ByteArray {
        val sep = packed.indexOf(':')
        require(sep > 0) { "not a wrapped envelope" }
        val iv = Base64.decode(packed.substring(0, sep), Base64.NO_WRAP)
        val ct = Base64.decode(packed.substring(sep + 1), Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ct)
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        return generate(strongBox = true) ?: generate(strongBox = false)!!
    }

    /** Null when StrongBox is requested and rejected; the caller retries in the TEE. */
    private fun generate(strongBox: Boolean): SecretKey? {
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .apply { if (strongBox) setIsStrongBoxBacked(true) }
            .build()
        gen.init(spec)
        return try {
            gen.generateKey()
        } catch (e: StrongBoxUnavailableException) {
            if (strongBox) null else throw e
        }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "t1dm_watch_key"
        private const val TRANSFORM = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128

        /** Deletes the wrapping key; wrapped material is a kv blob, dropped by DB wipe. */
        fun deleteKey() = runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (ks.containsAlias(KEY_ALIAS)) ks.deleteEntry(KEY_ALIAS)
        }
    }
}

/** Blob wrapped at rest by LinkKeyCipher; a legacy plaintext blob is read, re-wrapped on save. */
class RoomLinkPairingStore internal constructor(
    private val repository: PolyphemusRepository,
    private val cipher: LinkKeyCipher,
    deviceId: String,
) : LinkPairingStore {
    private val keyBonded = "watch.$deviceId.paired"
    private val keyEpoch = "watch.$deviceId.epoch"
    private val keyMaterial = "watch.$deviceId.keymaterial"

    override suspend fun load(): LinkPairingStore.Pairing? {
        val bonded = repository.getKv(keyBonded) == "1"
        if (!bonded) return null
        val epoch = repository.getKv(keyEpoch)?.toIntOrNull() ?: 0
        val material = repository.getKv(keyMaterial)
            ?.takeIf { it.isNotBlank() }
            ?.let { decodeMaterial(it) }
            ?.let { LinkKeyMaterial(it) }
        return LinkPairingStore.Pairing(epoch = epoch, bonded = true, material = material)
    }

    private fun decodeMaterial(stored: String): ByteArray? =
        runCatching { cipher.unwrap(stored) }
            .getOrElse { runCatching { Base64.decode(stored, Base64.NO_WRAP) }.getOrNull() }

    override suspend fun save(pairing: LinkPairingStore.Pairing) {
        val now = System.currentTimeMillis()
        repository.putKv(keyBonded, if (pairing.bonded) "1" else "0", now)
        repository.putKv(keyEpoch, pairing.epoch.toString(), now)
        pairing.material?.let {
            repository.putKv(keyMaterial, cipher.wrap(it.bytes), now)
        }
    }

    override suspend fun clear() {
        val now = System.currentTimeMillis()
        repository.putKv(keyBonded, "0", now)
        repository.putKv(keyMaterial, "", now)
    }
}
