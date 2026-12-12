package com.polyphemus.app.di

import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.os.PowerManager
import com.polyphemus.app.notify.BgDirection
import com.polyphemus.app.notify.GlanceReadings
import com.polyphemus.app.notify.TREND_FIT_POINTS
import com.polyphemus.app.notify.directionOf
import com.polyphemus.alerts.ActiveAlarm
import com.polyphemus.alerts.AlarmConfig
import com.polyphemus.alerts.AlarmEngine
import com.polyphemus.alerts.AlarmState
import com.polyphemus.alerts.SnoozeState
import com.polyphemus.alerts.AlertActuatorConfig
import com.polyphemus.alerts.LiveConfig
import com.polyphemus.alerts.VibrationPreset
import com.polyphemus.app.cgm.AppCgmRepository
import com.polyphemus.app.inference.KvArtifactLedger
import com.polyphemus.app.inference.KvSelectionStore
import com.polyphemus.app.inference.KvTelemetryStore
import com.polyphemus.app.inference.RoomBgHistoryProvider
import com.polyphemus.app.backup.BackupManager
import com.polyphemus.app.privacy.AppLock
import com.polyphemus.app.settings.ConfigBackup
import com.polyphemus.app.settings.SettingsStore
import com.polyphemus.app.BuildConfig
import com.polyphemus.feature.settings.AboutInfo
import com.polyphemus.app.sync.RoomPredictionStore
import com.polyphemus.app.sync.SyncManager
import com.polyphemus.app.link.AndroidLowPowerProvider
import com.polyphemus.app.link.AppLinkExtendedSource
import com.polyphemus.app.link.AppLinkGlanceSource
import com.polyphemus.app.link.RoomLinkStores
import com.polyphemus.app.link.UniffiLinkCodec
import com.polyphemus.link.LinkHub
import com.polyphemus.link.LinkConfig
import com.polyphemus.link.LinkSecurityState
import com.polyphemus.link.ble.AndroidLinkCentral
import com.polyphemus.link.ble.LinkScanner
import com.polyphemus.link.proto.LinkDisplay
import com.polyphemus.link.proto.LinkPalette
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.flow.drop
import com.polyphemus.app.link.UniffiLinkSessionFactory
import com.polyphemus.core.ble.remoteLeDeviceCompat
import com.polyphemus.cgm.AidexXFamilyDriver
import com.polyphemus.cgm.ConnectedCgmRegistry
import com.polyphemus.cgm.Ct5FamilyDriver
import com.polyphemus.cgm.Libre3FamilyDriver
import com.polyphemus.cgm.UniffiAidexSession
import com.polyphemus.cgm.UniffiCt5Session
import com.polyphemus.core.common.DefaultPolyphemusDispatchers
import com.polyphemus.core.common.NativeCore
import com.polyphemus.core.common.PolyphemusDispatchers
import com.polyphemus.core.i18n.AppLocale
import com.polyphemus.core.i18n.localized
import com.polyphemus.core.i18n.resolve
import com.polyphemus.core.model.MealIntakeRow
import com.polyphemus.core.model.MealMacros
import com.polyphemus.core.model.UiText
import com.polyphemus.core.model.UiTextException
import com.polyphemus.app.R
import com.polyphemus.app.toUiText
import com.polyphemus.app.refuse
import com.polyphemus.core.model.isRealMeasurement
import com.polyphemus.core.model.AlarmFanEdges
import com.polyphemus.core.model.BackendId
import com.polyphemus.core.model.CgmReading
import com.polyphemus.core.model.BandCalibration
import com.polyphemus.core.model.BandCalibrationOutcome
import com.polyphemus.core.model.BandFitRefusal
import com.polyphemus.core.model.ErrorGridLattices
import com.polyphemus.core.model.ZoneLattice
import com.polyphemus.core.model.CgmSourceDescriptor
import com.polyphemus.core.model.CurveKind
import com.polyphemus.core.model.GameBests
import com.polyphemus.core.model.GamePropDensity
import com.polyphemus.core.model.CurveEvent
import com.polyphemus.core.model.InferenceCause
import com.polyphemus.core.model.InsulinFamily
import com.polyphemus.core.model.InsulinPresetSpec
import com.polyphemus.core.model.CgEga
import com.polyphemus.core.model.MetricsConfig
import com.polyphemus.core.model.ModelMetrics
import com.polyphemus.core.model.InferenceState
import com.polyphemus.core.model.IobCobReadout
import com.polyphemus.core.model.LoggedEntry
import com.polyphemus.core.model.PaintStroke
import com.polyphemus.core.model.ReadingFlag
import com.polyphemus.core.model.ReadingProvenance
import com.polyphemus.core.model.RolledForecast
import com.polyphemus.core.model.RUN_NAME_DEFAULT
import com.polyphemus.core.model.RunBoard
import com.polyphemus.core.model.RunScore
import com.polyphemus.core.model.decodeRunScores
import com.polyphemus.core.model.encodeRunScores
import com.polyphemus.core.model.runName
import com.polyphemus.core.model.withRun
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.polyphemus.core.model.ThermalStatus
import com.polyphemus.calc.AdviceResult
import com.polyphemus.calc.AnchorInfo
import com.polyphemus.calc.AnchorInfoSource
import com.polyphemus.calc.BackendInfo
import com.polyphemus.calc.BackendInfoSource
import com.polyphemus.calc.BolusCalculator
import com.polyphemus.calc.BolusResolver
import com.polyphemus.calc.CalcConfig
import com.polyphemus.calc.DoseAdvisor
import com.polyphemus.calc.IobSnapshot
import com.polyphemus.calc.IobSource
import com.polyphemus.calc.Objective
import com.polyphemus.calc.RollingForecaster
import com.polyphemus.calc.CarbResolver
import com.polyphemus.calc.SelectedModelHandle
import com.polyphemus.calc.SelectedModelProvider
import com.polyphemus.calc.SensitivityProbe
import com.polyphemus.core.model.SensitivityEstimate
import com.polyphemus.inference.backend.GraphTensors
import com.polyphemus.core.nativecore.UniffiNativeCore
import com.polyphemus.app.exercise.AppExerciseSource
import com.polyphemus.app.service.ExerciseService
import com.polyphemus.core.design.LogEdit
import com.polyphemus.core.design.exerciseKindLabel
import com.polyphemus.core.model.ActiveExercise
import com.polyphemus.core.model.ExerciseSession
import com.polyphemus.app.stats.AppStatsSource
import com.polyphemus.data.BgCut
import com.polyphemus.data.PolyphemusRepository
import com.polyphemus.ui.graph.OverlayInput
import com.polyphemus.ui.graph.StepsFrame
import com.polyphemus.ui.graph.MaskControls
import com.polyphemus.data.backup.ArchiveCounts
import com.polyphemus.data.backup.ArchiveResult
import com.polyphemus.data.backup.NotAnArchiveException
import com.polyphemus.data.settings.BgRange
import com.polyphemus.data.settings.GraphSettingsStore
import com.polyphemus.feature.dashboard.BgPulses
import com.polyphemus.feature.dashboard.BgReachability
import com.polyphemus.feature.dashboard.LinkHealth
import com.polyphemus.feature.dashboard.ReachLight
import com.polyphemus.link.LinkPhase
import com.polyphemus.data.curve.ChannelBuilder
import com.polyphemus.data.curve.ExerciseDisposal
import com.polyphemus.data.curve.CurveEngine
import com.polyphemus.data.curve.ExerciseChannelSource
import com.polyphemus.data.curve.MealCurveResolver
import com.polyphemus.data.curve.RoomDoseStore
import com.polyphemus.data.exercise.ExerciseController
import com.polyphemus.data.meals.InsulinController
import com.polyphemus.data.meals.MealsController
import com.polyphemus.data.stats.StatsRepository
import com.polyphemus.feature.exercise.ExerciseSource
import com.polyphemus.feature.stats.StatsViewModel
import com.polyphemus.core.model.Food
import com.polyphemus.core.model.MealComponent
import com.polyphemus.core.model.RecentMeal
import com.polyphemus.core.model.InsulinChoice
import com.polyphemus.core.model.InsulinKind
import com.polyphemus.core.model.InsulinType
import com.polyphemus.core.model.SavedMeal
import com.polyphemus.core.model.TempUnit
import com.polyphemus.data.db.AppDatabase
import com.polyphemus.data.db.DoseKind
import com.polyphemus.data.db.LoggedDoseEntity
import com.polyphemus.data.db.SampleEntity
import com.polyphemus.inference.BG_SERIES_ROW_MARGIN
import com.polyphemus.inference.assembleBgSeries
import com.polyphemus.core.model.BACKTEST_EXAMPLE_CONTEXT_MS
import com.polyphemus.core.model.BACKTEST_EXAMPLES_PER_LIST
import com.polyphemus.core.model.BacktestExample
import com.polyphemus.core.model.BacktestRefusal
import com.polyphemus.core.model.BacktestSensor
import com.polyphemus.core.model.CgmSourceId
import com.polyphemus.core.model.pickBacktestExamples
import com.polyphemus.core.model.ConformalFit
import com.polyphemus.core.model.ForecastWindowSet
import com.polyphemus.core.model.ModelBacktest
import com.polyphemus.core.model.ModelDescriptor
import kotlin.coroutines.cancellation.CancellationException
import com.polyphemus.data.db.toBlob
import com.polyphemus.data.db.LoggedExerciseEntity
import com.polyphemus.data.db.LoggedMealEntity
import com.polyphemus.app.lab.LabController
import com.polyphemus.feature.models.BacktestPdf
import com.polyphemus.feature.models.LoraFitSpec
import com.polyphemus.feature.models.LoraFitProgress
import com.polyphemus.feature.models.LoraPanelState
import com.polyphemus.inference.HeadCache
import com.polyphemus.inference.ContextChannelSource
import com.polyphemus.inference.EventOnsetSource
import com.polyphemus.inference.LoraStore
import com.polyphemus.inference.ModelChannels
import com.polyphemus.inference.FutureOverrideSource
import com.polyphemus.inference.InferenceController
import com.polyphemus.inference.InferenceControllerDefaults
import com.polyphemus.inference.ModelImport
import com.polyphemus.inference.RawDoseSource
import com.polyphemus.inference.RawDoses
import com.polyphemus.inference.ZooController
import com.polyphemus.inference.ZooDescriptor
import com.polyphemus.data.curve.DoseSnapshot
import com.polyphemus.core.model.ModelPrediction
import com.polyphemus.core.model.BacktestStop
import com.polyphemus.core.model.ModelComparison
import com.polyphemus.inference.ZooInput
import com.polyphemus.inference.backend.ExecuTorchZooRunner
import android.net.Uri
import com.polyphemus.inference.ProbeDose
import com.polyphemus.inference.ProbeInsulinPort
import com.polyphemus.inference.buildInferenceController
import com.polyphemus.data.curve.GiToGamma
import com.polyphemus.sync.QueueDrainer
import com.polyphemus.sync.KeystoreTokenStore
import com.polyphemus.sync.TokenStore
import com.polyphemus.sync.nightscout.NightscoutClient
import com.polyphemus.sync.nightscout.NightscoutConfigStore
import com.polyphemus.sync.nightscout.NightscoutEnqueuer
import com.polyphemus.sync.nightscout.OkHttpNightscoutClient
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus
import java.util.concurrent.atomic.AtomicBoolean

private const val KV_WARMUP_HOURS = "inference.warmup_hours"

private const val KV_TWIN_RUN_BEST = "twin.run_best"
private const val KV_TWIN_RUN_SCORES = "twin.run_scores"
private const val KV_TWIN_RUN_NAME = "twin.run_name"
private const val KV_GAME_DRIVE_BEST = "game.drive.best_per_km"
private const val KV_GAME_GOLF_BEST = "game.golf.best_vs_par"

private const val KEY_LIBRE3_ACCOUNT = "libre3.accountId"

private const val KEY_LIBRE3_REGION = "libre3.region"
private const val WARMUP_HOURS_MAX = 72

/** Long enough for a real excursion, short enough that a 25-sample filter still fits inside it. */
private const val SMOOTHING_PREVIEW_HOURS = 3L

/** Covers every window the panel offers; a re-query stays a few thousand rows, not a lifetime. */
private const val INITIAL_HISTORY_WINDOW_MS = 30L * 24 * 3_600_000L

/** Cut is by time, not by which table is busier — bounded per table and on the merged list. */
private const val LOG_FEED_LIMIT = 400

/** `SPEC/invariants.md` §6.2, §6.3. The longest also fixes the window the suite scores. */
private val ACCURACY_HORIZONS_MIN = listOf(30, 60, 120)

/** Windows per horizon below which a row is shown as insufficient. */
private const val ACCURACY_MIN_SAMPLES = 6

/** Shared by the accuracy suite and the band fit: same fortnight the figures are scored on. */
private const val ACCURACY_WINDOW_DAYS = 14

/** `SPEC/inference.md` §8.4. Floor on the calibration split (0.7 of set: 144 needs 206 windows). */
private const val CONFORMAL_MIN_CAL_WINDOWS = 144

/** Band-fit replay runs every Nth origin per pass: ~250 forward passes over the fortnight. */
private const val CONFORMAL_ORIGIN_STRIDE = 16

/** Progress events between panel updates: an hour of origins. */
private const val BACKTEST_PROGRESS_EVERY = 12

/** Mirrors `polyphemus-ai`'s `EXCURSION_PRECISION_TOLERANCE_MGDL`; not in `invariants.md` §6.1. */
private const val EXCURSION_PRECISION_TOLERANCE_MGDL = 10.0

/** Each Cut entry carries every row it removed, so the stack grows with how much was cut. */
private const val BG_EDIT_UNDO_MAX = 32

/** A day of five-minute slots — the edit-mode reach when no model is loaded to size it. */
private const val CUT_ONLY_CONTEXT_STEPS = 288

/** Gathered here because combine's typed arity is 5. */
private data class CgmRaw(
    val sources: List<CgmSourceDescriptor>,
    val authoritativeId: com.polyphemus.core.model.CgmSourceId?,
    val activeIds: Set<com.polyphemus.core.model.CgmSourceId>,
    /** The active sensors the radio budget carries; the rest wait. */
    val admittedIds: Set<com.polyphemus.core.model.CgmSourceId>,
)

/** Per-sensor head, same reason: the per-sensor combine carries six flows. */
private data class CgmSensorHead(
    val status: com.polyphemus.core.model.CgmSourceStatus,
    val rssiDbm: Int?,
    val telemetry: com.polyphemus.core.model.CgmSourceTelemetry?,
    val bindable: Boolean,
    val sensorStartMs: Long?,
)

/** Wall-clock ms of minFromStart 0: the family's own anchor, else the reading's count. */
private fun sensorStartMs(latest: CgmReading, heldStartMs: Long?): Long? =
    heldStartMs ?: latest.minFromStart?.let { latest.tsMs - it.toLong() * 60_000L }

/** At [latest]; floored at 0, since the grid stamp can land just before the anchor. */
private fun sensorAgeMin(latest: CgmReading, heldStartMs: Long?): Int? =
    sensorStartMs(latest, heldStartMs)?.let { ((latest.tsMs - it) / 60_000L).coerceAtLeast(0L).toInt() }

private fun java.io.InputStream.readAtMost(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(DEFAULT_BUFFER_SIZE)
    while (out.size() < limit) {
        val n = read(buf, 0, minOf(buf.size, limit - out.size()))
        if (n < 0) break
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

/** BG only; null BG = 0.0, which the reduction excludes. */
private fun CgmReading.toStatSample() = com.polyphemus.core.model.StatSample(
    tsMs = tsMs,
    tzOffsetMin = tzOffsetMin,
    bgMgdl = bgMgdl?.toDouble() ?: 0.0,
    carbsG = null,
    bolusU = null,
    basalU = null,
    steps = null,
    mood = null,
)


/** The composition root, built once in [com.polyphemus.app.PolyphemusApplication]. */
@OptIn(ExperimentalCoroutinesApi::class)
class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    val dispatchers: PolyphemusDispatchers = DefaultPolyphemusDispatchers()

    val nativeCore: NativeCore = UniffiNativeCore()

    /** Application-lifetime; survives Activity churn. */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatchers.default)

    val database: AppDatabase by lazy { AppDatabase.build(appContext) }

    val repository: PolyphemusRepository by lazy { PolyphemusRepository(database, dispatchers) }

    val backupManager: BackupManager by lazy {
        BackupManager(
            appContext, repository, settingsStore, dispatchers, BuildConfig.VERSION_NAME,
            keys = com.polyphemus.app.backup.BackupKeyStore(tokenStore),
        )
    }

    /** Debug-only: reads once per process and deletes on success. Null on release builds. */
    private fun ct5ImportSource(): com.polyphemus.cgm.Ct5ImportSource? {
        if (!BuildConfig.DEBUG) return null
        // `File(null, name)` would silently become a relative path in the working directory.
        val dir = appContext.getExternalFilesDir(null) ?: return null
        val file = java.io.File(dir, CT5_IMPORT_FILE)
        return object : com.polyphemus.cgm.Ct5ImportSource {
            override suspend fun read(): String? = withContext(dispatchers.io) {
                runCatching { file.takeIf { it.isFile }?.readText() }.getOrNull()
            }

            override suspend fun consume() {
                withContext(dispatchers.io) { runCatching { file.delete() } }
            }
        }
    }

    private val cgmRepository by lazy {
        AppCgmRepository(repository)
    }

    /** main only: refuses to store a reading whose sensor is past its stated/rated life. */
    private val gatedCgmRepository: com.polyphemus.cgm.CgmRepository by lazy {
        com.polyphemus.app.cgm.ExpiryGatedCgmRepository(cgmRepository) { id ->
            registry.lifetimeMinOf(id).first()
        }
    }

    /** Null while Bluetooth is off or absent. */
    private fun bluetoothAdapter(): android.bluetooth.BluetoothAdapter? =
        appContext.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter

    /** Out of Auto Backup: the lines carry readings and raw sensor traffic. */
    val cgmLogs: com.polyphemus.cgm.CgmSensorLogs by lazy {
        com.polyphemus.cgm.CgmSensorLogs(
            dir = File(appContext.noBackupFilesDir, "cgm-log"),
            scope = appScope,
            io = dispatchers.io,
        )
    }

    /** One coordinator for every CGM family — a second registry gives a second answer. */
    val registry: ConnectedCgmRegistry by lazy {
        ConnectedCgmRegistry(
            repository = gatedCgmRepository,
            scope = appScope,
            logs = cgmLogs,
            drivers = listOf(
                AidexXFamilyDriver(
                    bonded = com.polyphemus.cgm.BondedAidexDevices(bluetoothAdapter()),
                    repository = gatedCgmRepository,
                    session = UniffiAidexSession(),
                    nowMs = System::currentTimeMillis,
                    logs = cgmLogs,
                    transportFactory = { device, log ->
                        com.polyphemus.cgm.AndroidAidexGattTransport(appContext, device, log)
                    },
                    discover = {
                        com.polyphemus.cgm.AidexDeviceScanner(
                            scanner = bluetoothAdapter()?.bluetoothLeScanner,
                            dispatchers = dispatchers,
                        ).discover()
                    },
                    // AiDEX advertises a public address (CGM.md §4).
                    deviceAt = { address ->
                        runCatching {
                            bluetoothAdapter()?.remoteLeDeviceCompat(
                                address,
                                android.bluetooth.BluetoothDevice.ADDRESS_TYPE_PUBLIC,
                            )
                        }.getOrNull()
                    },
                ),
                Ct5FamilyDriver(
                    repository = gatedCgmRepository,
                    session = UniffiCt5Session(),
                    nowMs = System::currentTimeMillis,
                    logs = cgmLogs,
                    discover = {
                        com.polyphemus.cgm.Ct5DeviceScanner(
                            scanner = bluetoothAdapter()?.bluetoothLeScanner,
                            dispatchers = dispatchers,
                            session = UniffiCt5Session(),
                            screenOn = ::screenInteractive,
                        ).discover()
                    },
                    transportFactory = { device, scope, log ->
                        com.polyphemus.cgm.AndroidCt5GattTransport(appContext, device, scope, log)
                    },
                    importSource = ct5ImportSource(),
                    screenOn = ::screenInteractive,
                    // CT5 advertises a static random address; a public-typed handle never connects.
                    deviceAt = { address ->
                        runCatching {
                            bluetoothAdapter()?.remoteLeDeviceCompat(
                                address,
                                android.bluetooth.BluetoothDevice.ADDRESS_TYPE_RANDOM,
                            )
                        }.getOrNull()
                    },
                ),
                Libre3FamilyDriver(
                    repository = gatedCgmRepository,
                    nowMs = System::currentTimeMillis,
                    logs = cgmLogs,
                    discover = {
                        com.polyphemus.cgm.Libre3DeviceScanner(
                            scanner = bluetoothAdapter()?.bluetoothLeScanner,
                            dispatchers = dispatchers,
                            screenOn = ::screenInteractive,
                        ).discover()
                    },
                    pairing = Libre3FamilyDriver.PairingStack(
                        native = com.polyphemus.cgm.UniffiLibre3Native(),
                        tablesDir = {
                            // The pushed tables dir; absent dir refuses the session (fail closed).
                            appContext.getExternalFilesDir(null)?.let { files ->
                                java.io.File(files, "libre3/tables").takeIf { it.isDirectory }?.path
                            }
                        },
                        transportAt = { address, _, log ->
                            // Type-agnostic: the platform resolves the address type from the
                            // fresh scan cache; Libre addresses are the NFC-minted display form.
                            val device = bluetoothAdapter()?.getRemoteDevice(address)
                                ?: return@PairingStack null
                            com.polyphemus.cgm.AndroidLibre3GattTransport(
                                context = appContext,
                                device = device,
                                // Debug flag: handshake PDU hex to logcat for the live runs.
                                pduDebug = true,
                                log = log,
                            )
                        },
                    ),
                ),
            ),
        )
    }

    /** Interactive, not unlocked: a lit lock screen does not suspend the scan. */
    private fun screenInteractive(): Boolean =
        appContext.getSystemService(PowerManager::class.java)?.isInteractive ?: true

    val settingsStore: SettingsStore by lazy {
        SettingsStore(
            repository,
            chosenLanguage = { AppLocale.chosen()?.tag },
            applyLanguage = AppLocale::set,
        )
    }

    private val alarmLive = LiveConfig(AlarmConfig.DEFAULT)

    /** §3.6-A. Coded defaults until [refreshAlarmConfig] hydrates the persisted thresholds. */
    val alarmConfig: AlarmConfig get() = alarmLive.value

    /** The same value for Compose: a plain read never invalidates a composition. */
    val alarmConfigFlow: StateFlow<AlarmConfig> = alarmLive.flow

    /** Live-config seam into [AlarmEngine]; null while the FGS is down. Never re-arms a latch. */
    fun setAlarmConfigSink(sink: ((AlarmConfig) -> Unit)?) = alarmLive.setSink(sink)

    suspend fun refreshAlarmConfig() = updateAlarmConfig {}

    private suspend fun updateAlarmConfig(write: suspend () -> Unit) {
        alarmLive.update(write) { settingsStore.currentAlarmConfig() }
            .onFailure { Timber.w(it, "alarm config read failed; last config kept") }
    }

    // The notification presenters run outside Compose and cannot read `LocalPolyphemusSemantics`.
    @Volatile
    var themeIdSnapshot: String = com.polyphemus.core.design.ThemeIds.POLYPHEMUS
        private set

    val notificationAccentArgb: Int
        get() = com.polyphemus.app.notify.NotificationIcons.accentArgb(themeIdSnapshot)

    // Biohacker: total-silence override, read synchronously by the FGS alarm; never exported.
    @Volatile
    var biohackerModeSnapshot: Boolean = false
        private set

    val biohackerMode: Flow<Boolean> get() = settingsStore.biohackerMode
    suspend fun setBiohackerMode(on: Boolean) = settingsStore.setBiohackerMode(on)

    // Presentation-only silence (§3.6 C1-C5); process-scoped, distinct from biohacker fail-open.
    @Volatile
    var snoozeSnapshot: SnoozeState = SnoozeState.NONE
        private set

    /** Timed until [untilMs], or [dismiss] until the breach clears. */
    @Synchronized
    fun snoozeAlarm(alarm: ActiveAlarm, untilMs: Long, dismiss: Boolean) {
        snoozeSnapshot = if (dismiss) snoozeSnapshot.dismiss(alarm) else snoozeSnapshot.snooze(alarm, untilMs)
    }

    /** §3.6 C1/C3. Called by the FGS on every engine-state change. */
    @Synchronized
    fun pruneSnooze(state: AlarmState) {
        val pruned = snoozeSnapshot.pruned(state, System.currentTimeMillis())
        if (pruned !== snoozeSnapshot) snoozeSnapshot = pruned
    }

    /** No stale silence may outlive the alarm it covered. */
    @Synchronized
    fun clearSnooze() {
        snoozeSnapshot = SnoozeState.NONE
    }

    /** Whole minutes, kept current by a collector. */
    @Volatile
    var snoozeMinSnapshot: Int = SettingsStore.DEFAULT_SNOOZE_MIN
        private set

    val snoozeMin: Flow<Int> get() = settingsStore.snoozeMin
    suspend fun currentSnoozeMin(): Int = settingsStore.currentSnoozeMin()
    suspend fun setSnoozeMin(min: Int) = settingsStore.setSnoozeMin(min)

    /** Gates the UI only: the service, alarms and notifications never consult it. */
    val appLock = AppLock()

    @Volatile
    var appLockTimeoutSnapshot: Int = SettingsStore.APP_LOCK_TIMEOUTS_MIN.first()
        private set


    /** Local midnight → now. */
    suspend fun stepsToday(): Int {
        val zone = java.time.ZoneId.systemDefault()
        val midnight = java.time.LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
        return repository.stepsInRange(midnight, System.currentTimeMillis())
    }

    // FGS driver reads ADAPTIVE-vs-TIMED off this, skipping a suspend into SettingsStore per tick.
    @Volatile
    var forecastModeSnapshot: String = SettingsStore.FORECAST_MODE_ADAPTIVE
        private set

    /** TIMED mode only; whole minutes. */
    suspend fun forecastPeriodMin(): Int = settingsStore.currentForecastPeriodMin()

    /** Per-severity sound + vibration; additive, never changes WHEN an alarm fires (§3.6-A). */
    suspend fun alertActuatorConfig(): AlertActuatorConfig = actuatorConfigOf(
        warningSoundOn = settingsStore.currentWarningSoundOn(),
        criticalSoundOn = settingsStore.currentCriticalSoundOn(),
        warningVibration = settingsStore.currentWarningVibration(),
        criticalVibration = settingsStore.currentCriticalVibration(),
        bypassDnd = settingsStore.currentBypassDnd(),
    )

    private fun actuatorConfigOf(
        warningSoundOn: Boolean,
        criticalSoundOn: Boolean,
        warningVibration: VibrationPreset,
        criticalVibration: VibrationPreset,
        bypassDnd: Boolean,
    ): AlertActuatorConfig {
        val alarmTone = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        return AlertActuatorConfig(
            warningSound = if (warningSoundOn) alarmTone else null,
            criticalSound = if (criticalSoundOn) alarmTone else null,
            warningVibration = warningVibration,
            criticalVibration = criticalVibration,
            bypassDnd = bypassDnd,
        )
    }

    /** Stock settings until the first read: an unread store must not silence a critical alarm. */
    private val actuatorLive by lazy {
        LiveConfig(
            actuatorConfigOf(
                warningSoundOn = SettingsStore.DEFAULT_WARNING_SOUND_ON,
                criticalSoundOn = SettingsStore.DEFAULT_CRITICAL_SOUND_ON,
                warningVibration = SettingsStore.DEFAULT_WARNING_VIBRATION,
                criticalVibration = SettingsStore.DEFAULT_CRITICAL_VIBRATION,
                bypassDnd = SettingsStore.DEFAULT_BYPASS_DND,
            ),
        )
    }

    /** Synchronous snapshot for presenters, which run outside Compose and cannot suspend. */
    val alertActuatorSnapshot: AlertActuatorConfig get() = actuatorLive.value

    suspend fun refreshAlertActuatorConfig() = updateActuatorConfig {}

    private suspend fun updateActuatorConfig(write: suspend () -> Unit) {
        actuatorLive.update(write) { alertActuatorConfig() }
            .onFailure { Timber.w(it, "alert actuator config read failed; last config kept") }
    }

    suspend fun saveWarningVibration(preset: VibrationPreset) {
        updateActuatorConfig { settingsStore.setWarningVibration(preset) }
    }

    suspend fun saveCriticalVibration(preset: VibrationPreset) {
        updateActuatorConfig { settingsStore.setCriticalVibration(preset) }
    }

    suspend fun saveWarningSoundOn(on: Boolean) {
        updateActuatorConfig { settingsStore.setWarningSoundOn(on) }
    }

    suspend fun saveCriticalSoundOn(on: Boolean) {
        updateActuatorConfig { settingsStore.setCriticalSoundOn(on) }
    }

    suspend fun saveBypassDnd(on: Boolean) {
        updateActuatorConfig { settingsStore.setBypassDnd(on) }
    }

    private val vibrationActuator by lazy { com.polyphemus.alerts.VibrationActuator(appContext) }

    /** Unknown names are ignored. Preview only — never touches the alarm path (§3.6-A). */
    fun previewVibration(name: String) {
        val preset = runCatching { com.polyphemus.alerts.VibrationPreset.valueOf(name) }.getOrNull() ?: return
        vibrationActuator.buzz(preset)
    }

    suspend fun saveAlarmThresholds(urgentLow: Int, low: Int, high: Int, urgentHigh: Int) {
        updateAlarmConfig { settingsStore.setAlarmThresholds(urgentLow, low, high, urgentHigh) }
    }

    suspend fun saveLossWindows(lossMin: Int, lossEscalatedMin: Int) {
        updateAlarmConfig { settingsStore.setLossWindows(lossMin, lossEscalatedMin) }
    }

    /** A signal-QUALITY alert, distinct from loss-of-signal (§3.6-A). */
    suspend fun saveWeakSignal(enabled: Boolean, dbm: Int, sustainMin: Int) {
        updateAlarmConfig { settingsStore.setWeakSignal(enabled, dbm, sustainMin) }
    }

    suspend fun saveRepeatCadence(min: Int) {
        updateAlarmConfig { settingsStore.setRepeatCadence(min) }
    }

    suspend fun saveMinActuationMin(min: Int) {
        updateAlarmConfig { settingsStore.setMinActuationMin(min) }
    }

    /** The over-temperature alarm is EXEMPT from biohacker mode's global suppression (D4). */
    suspend fun saveOverTempConfig(enabled: Boolean, alertC: Double, clearC: Double, critical: Boolean) {
        updateAlarmConfig { settingsStore.setOverTempConfig(enabled, alertC, clearC, critical) }
    }

    /** Accepts the wrapped shape and the legacy flat settings-only file. Off-main. */
    suspend fun importConfigJson(text: String): ImportResult = withContext(dispatchers.io) {
        val parsed = ConfigBackup.parse(text)
        // Null only for a drawings-only backup; drawings apply regardless of the settings half.
        var settingsError: UiText? = null
        val keys = if (parsed.configJson != null) {
            runCatching {
                settingsStore.importJson(parsed.configJson).also {
                    refreshAlarmConfig()
                    refreshAlertActuatorConfig()
                }
            }.getOrElse {
                settingsError = it.toUiText(R.string.app_backup_settings_not_restored)
                0
            }
        } else {
            0
        }
        var added = 0
        if (parsed.paintings.isNotEmpty()) {
            // De-duplicated on authoring instant; two distinct strokes cannot share a millisecond.
            val seen = repository.observePaintStrokes(0L, Long.MAX_VALUE).first()
                .mapTo(HashSet()) { it.createdAtMs }
            for (s in parsed.paintings) {
                if (seen.add(s.createdAtMs)) {
                    repository.addPaintStroke(s)
                    added++
                }
            }
        }
        ImportResult(keys, added, parsed.skippedPaintings, settingsError)
    }

    class ImportResult(
        val keys: Int,
        val paintingsAdded: Int,
        val paintingsSkipped: Int,
        val settingsError: UiText? = null,
    )

    class RestoreResult(
        val archive: ArchiveResult,
        val settingsKeys: Int,
        val settingsError: UiText?,
    )

    /** [open] is a factory: the legacy fallback re-reads the same file from the beginning. */
    suspend fun restoreArchive(open: suspend () -> java.io.InputStream): RestoreResult =
        withContext(dispatchers.io) {
            val result = try {
                open().use { repository.readArchive(it) }
            } catch (e: NotAnArchiveException) {
                // The legacy document's own format tag still refuses a foreign JSON.
                val bytes = open().use { it.readAtMost(MAX_LEGACY_BACKUP_BYTES + 1) }
                if (bytes.size > MAX_LEGACY_BACKUP_BYTES) {
                    refuse(R.string.app_backup_too_large)
                }
                val legacy = importConfigJson(bytes.decodeToString())
                return@withContext RestoreResult(
                    archive = ArchiveResult(
                        configJson = null,
                        applied = ArchiveCounts(strokes = legacy.paintingsAdded),
                        duplicates = 0,
                        skipped = legacy.paintingsSkipped,
                        truncated = false,
                        schemaVersion = null,
                        createdAtMs = null,
                    ),
                    settingsKeys = legacy.keys,
                    settingsError = legacy.settingsError,
                )
            }

            // Separately, so a configuration that will not import cannot cost the history that did.
            var settingsError: UiText? = null
            val configJson = result.configJson
            val keys = if (configJson != null) {
                runCatching {
                    settingsStore.importJson(configJson).also {
                        refreshAlarmConfig()
                        refreshAlertActuatorConfig()
                    }
                }.getOrElse {
                    settingsError = it.toUiText(R.string.app_backup_settings_not_restored)
                    0
                }
            } else {
                0
            }
            // Restored medications ring from now, not from the next process start.
            runCatching { medicationReminders.sync() }
            RestoreResult(result, keys, settingsError)
        }

    /** Legacy path is read wholly into memory; the archive path is streamed and needs no bound. */
    private val MAX_LEGACY_BACKUP_BYTES = 32 * 1024 * 1024

    /** Dev-time models dir on the app's external files, adb-pushable; the .pte is NOT bundled. */
    val modelsDir: File = File(appContext.getExternalFilesDir(null), "models").apply { mkdirs() }

    private val roomPredictionStore: RoomPredictionStore by lazy { RoomPredictionStore(repository) }

    val inferenceController: InferenceController by lazy {
        buildInferenceController(
            native = nativeCore,
            dispatchers = dispatchers,
            modelsDir = modelsDir,
            history = RoomBgHistoryProvider(repository, registry),
            predictionStore = roomPredictionStore,
            // Carb-appearance + insulin-action channels (SPEC §3.3).
            contextChannels = ContextChannelSource { gridStartMs, nSteps ->
                dashboardCurveChannels(gridStartMs, nSteps)
            },
            // Prediction zone on committed dose tails, via the calculator's curve engine (§3.3).
            futureOverrides = FutureOverrideSource { rollStartMs, nFutureSteps ->
                dashboardFutureChannels(rollStartMs, nFutureSteps)
            },
            // Fresh each cycle.
            warmupHoursProvider = { warmupHours() },
            // INFERENCE.md §7.1: same window as the calculator's roll and dashboard overlay.
            smoothingWindowProvider = { smoothingWindow() },
            // Real rapid-insulin unit, so the guard's mg/dL-per-unit is a receivable quantity.
            probeInsulin = ProbeInsulinPort { units, steps ->
                val ev = curveEngine.rapidEvent(units, 0L, resolveRapidPreset(null))
                ProbeDose(DoubleArray(steps) { i -> ev.values.getOrElse(i) { 0.0 } }, checkNotNull(ev.point))
            },
            // Re-read fresh for every discovered id.
            telemetryStore = KvTelemetryStore(repository),
            selectionStore = KvSelectionStore(repository),
            artifactLedger = KvArtifactLedger(repository),
            // New files under an old id: what the old ones produced or were fitted on goes.
            onArtifactReplaced = { modelId ->
                repository.deleteBandCalibration(modelId)
                repository.deletePredictionsForModel(modelId)
                repository.detachLoras(modelId, System.currentTimeMillis())
            },
            // Deserialization failure ⇒ null ⇒ frozen model, never half-applied.
            eventOnsets = EventOnsetSource { fromMs, toMs -> channelBuilder.eventOnsets(fromMs, toMs) },
            loraStore = LoraStore { modelId ->
                repository.attachedLora(modelId)?.let { row ->
                    nativeCore.loraDeserialize(row.blob)
                        ?: null.also { Timber.w("adapter %d for %s failed to load; running frozen", row.id, modelId) }
                }
            },
            // No biohacker check: the over-temp gate stays active in biohacker mode (D4).
            thermalProvider = {
                if (!settingsStore.currentThermalGateEnabled()) null
                else withContext(dispatchers.io) { readDeviceTempC() }?.let { c ->
                    ThermalStatus(
                        currentC = c,
                        thresholdC = settingsStore.currentInferenceMaxTempC(),
                        warnMarginC = settingsStore.currentThermalWarnMarginC(),
                        resumeMarginC = THERMAL_RESUME_MARGIN_C,
                    )
                }
            },
        )
    }

    val inferenceState: StateFlow<InferenceState> get() = inferenceController.state

    val zooController: ZooController by lazy {
        ZooController(nativeCore, dispatchers, modelsDir, { inferenceController.state.value.selectedModelId }) { d, pte ->
            ExecuTorchZooRunner(d, pte)
        }
    }

    private fun zooDoses(builder: ChannelBuilder) = RawDoseSource { g, n ->
        builder.rawDoseSlots(g, n).let { (ins, carb) -> RawDoses(ins, carb) }
    }

    /** SPEC/zoo.md §5: a selected zoo model drives display and alarms, never a dose. */
    suspend fun runZoo(nowMs: Long) {
        val steps = zooController.historySteps().takeIf { it > 0 } ?: run {
            zooController.idle()
            publishZoo()
            return
        }
        val series = RoomBgHistoryProvider(repository, registry).fitBgSeries(steps, 1) ?: return
        val input = ZooInput(nowMs, series.anchorTsMs, series.sourceId, series.mgdl, zooDoses(channelBuilder))
        zooController.runLive(input, nowMs, InferenceControllerDefaults.FRESHNESS_MS)
        publishZoo()
    }

    private suspend fun publishZoo() {
        inferenceController.onZoo(
            zooController.models.value.mapTo(HashSet()) { it.id },
            zooController.predictions.value,
        )
    }

    suspend fun refreshZoo(nowMs: Long = System.currentTimeMillis()) {
        runCatching { zooController.refresh() }
        runCatching { publishZoo() }
        runCatching { runZoo(nowMs) }
    }

    /** Panel model scroller: display only, never alarms, link or dose; null shows no fan. */
    suspend fun previewForecast(id: String): ModelPrediction? {
        val now = System.currentTimeMillis()
        if (id == inferenceController.state.value.selectedModelId) return null
        val zoo = zooController.descriptorOf(id) ?: return inferenceController.preview(id, now)
        if (inferenceController.tooHot(now)) return null
        val series = RoomBgHistoryProvider(repository, registry)
            .fitBgSeries(zoo.ctxSteps + zoo.interpMaxSteps, 1) ?: return null
        val input = ZooInput(now, series.anchorTsMs, series.sourceId, series.mgdl, zooDoses(channelBuilder))
        return zooController.preview(id, input)
            ?.let { it.copy(stale = now - it.anchorTsMs > InferenceControllerDefaults.FRESHNESS_MS) }
    }

    /** Either side's selection takes effect at once; the zoo run loads or closes its runner. */
    suspend fun selectModel(id: String) {
        inferenceController.selectModel(id)
        runCatching { runZoo(System.currentTimeMillis()) }
        if (inferenceController.descriptorOf(id) != null) {
            appScope.launch {
                runCatching { inferenceController.runFromHistory(InferenceCause.MANUAL, System.currentTimeMillis()) }
            }
        }
    }

    /** Serialised with the FGS cycles by the controller's own mutex; never bypasses a §3.6 gate. */
    fun reevaluateInferenceNow() {
        appScope.launch {
            runCatching { inferenceController.runFromHistory(InferenceCause.GRID_TICK, System.currentTimeMillis()) }
        }
    }

    private val curveReforecastScheduled = AtomicBoolean(false)

    /** Wall ms of the last dose, meal or exercise write; expires a held bolus recommendation. */
    val lastCurveWriteMs = MutableStateFlow<Long?>(null)

    /** Debounced, coalescing; guard releases just before forward. Caller's write never waits. */
    fun reforecastAfterCurveWrite() {
        lastCurveWriteMs.value = System.currentTimeMillis()
        if (!curveReforecastScheduled.compareAndSet(false, true)) return
        appScope.launch {
            try {
                val debounceMs = runCatching { settingsStore.currentLogReforecastDebounceS() }
                    .getOrDefault(SettingsStore.DEFAULT_LOG_REFORECAST_DEBOUNCE_S)
                    .toLong() * 1_000L
                if (debounceMs > 0L) delay(debounceMs)
            } finally {
                curveReforecastScheduled.set(false)
            }
            runCatching { inferenceController.runFromHistory(InferenceCause.LOG_WRITE, System.currentTimeMillis()) }
                .onFailure { Timber.tag("InferenceController").w(it, "log-driven cycle failed (alarm path unaffected)") }
        }
    }

    /** Public-safe: no secrets. */
    fun aboutInfo(): AboutInfo {
        val meta = inferenceState.value.let { st -> st.selectedPrediction?.modelId ?: st.running.firstOrNull { it.selected }?.modelId }
            ?.let { id -> inferenceState.value.metaOf(id) } ?: inferenceState.value.metas.firstOrNull()
        val nativeOk = runCatching { nativeCore.roundtrip("about") == "rust-core echo: about" }.getOrDefault(false)
        val res = appContext.localized().resources
        return AboutInfo(
            appName = res.getString(R.string.app_name),
            versionName = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            applicationId = appContext.packageName,
            flavor = BuildConfig.FLAVOR,
            buildType = BuildConfig.BUILD_TYPE,
            gitSha = BuildConfig.GIT_SHA,
            license = res.getString(R.string.app_about_license),
            modelId = meta?.modelId,
            modelArchVersion = meta?.archVersion,
            modelParamCount = meta?.paramCount,
            executorchVersion = meta?.executorchVersion ?: BuildConfig.EXECUTORCH_VERSION,
            nativeCoreStatus = res.getString(if (nativeOk) R.string.app_about_native_alive else R.string.app_about_native_stub),
        )
    }

    // Device temperature: BatteryManager's EXTRA_TEMPERATURE, tenths of °C; no fan RPM to read.
    val temperatureUnit: Flow<TempUnit> = settingsStore.temperatureUnit.map { TempUnit.fromKey(it) }
    suspend fun setTemperatureUnit(u: TempUnit) = settingsStore.setTemperatureUnit(u.key)

    /** Battery-sensor °C, or null if unreadable. Sticky-intent read; call off-main. */
    fun readDeviceTempC(): Double? = runCatching {
        val intent = appContext.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        intent?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, -1)?.takeIf { it > 0 }?.let { it / 10.0 }
    }.getOrNull()

    // Thermal gate knobs, Celsius. The gate itself is wired in via `thermalProvider` above.
    val thermalGateEnabled: Flow<Boolean> = settingsStore.thermalGateEnabled
    val inferenceMaxTempC: Flow<Double> = settingsStore.inferenceMaxTempC
    val thermalWarnMarginC: Flow<Double> = settingsStore.thermalWarnMarginC
    suspend fun setThermalGateEnabled(on: Boolean) = settingsStore.setThermalGateEnabled(on)
    suspend fun setInferenceMaxTempC(c: Double) = settingsStore.setInferenceMaxTempC(c)
    suspend fun setThermalWarnMarginC(c: Double) = settingsStore.setThermalWarnMarginC(c)

    /** One pair serves every model. Off-main: 51 200 classifications lifted across uniffi. */
    private val errorGridLatticesOnce: ErrorGridLattices by lazy {
        ErrorGridLattices(
            clarke = ZoneLattice.build(nativeCore::clarkeZoneGrid),
            dts = ZoneLattice.build(nativeCore::dtsZoneGrid),
        )
    }

    suspend fun errorGridLattices(): ErrorGridLattices =
        withContext(dispatchers.default) { errorGridLatticesOnce }

    /** Rate-bin edges, mg/dL per minute, from the crate. Empty on a stub core. */
    val trendBinEdges: List<Double> by lazy { nativeCore.trendBinEdges() }

    /** §6.1 alarm levels' fan positions, from the crate. Null on a stub core. */
    val alarmFanEdges: AlarmFanEdges? by lazy { nativeCore.alarmFanEdges() }

    /** Per horizon, band projection of `invariants.md` §6.2. CG-EGA: ask [modelCgEga]. */
    suspend fun modelMetrics(
        modelId: String,
        days: Int = ACCURACY_WINDOW_DAYS,
        minSamples: Int = ACCURACY_MIN_SAMPLES,
    ): ModelMetrics = modelMetrics(modelId, days, minSamples, includeCgEga = false)

    /** Whole-window CG-EGA (§6.3). Null when nothing scoreable was found. */
    suspend fun modelCgEga(modelId: String, days: Int = ACCURACY_WINDOW_DAYS, minSamples: Int = ACCURACY_MIN_SAMPLES): CgEga? =
        modelMetrics(modelId, days, minSamples, includeCgEga = true).suite.cgega

    private suspend fun modelMetrics(
        modelId: String,
        days: Int,
        minSamples: Int,
        includeCgEga: Boolean,
    ): ModelMetrics {
        val now = System.currentTimeMillis()
        val since = now - days.toLong() * 86_400_000L
        val horizonMax = ACCURACY_HORIZONS_MIN.max()
        val set = repository.forecastWindows(modelId, horizonMax, since, now)
        return metricsOf(set, minSamples, includeCgEga)
    }

    private suspend fun metricsOf(set: ForecastWindowSet, minSamples: Int, includeCgEga: Boolean): ModelMetrics {
        // §6.1: compared against the patient's own alarm bands, never the validation table.
        val config = MetricsConfig(
            hypoThresholdMgdl = settingsStore.alarmLow.first().toDouble(),
            hyperThresholdMgdl = settingsStore.alarmHigh.first().toDouble(),
            excursionPrecisionToleranceMgdl = EXCURSION_PRECISION_TOLERANCE_MGDL,
            minSamples = minSamples,
        )
        val suite = withContext(dispatchers.default) {
            nativeCore.forecastMetricsSuite(set.windows, ACCURACY_HORIZONS_MIN, config, includeCgEga)
        }
        return ModelMetrics(suite, set.nMatured, set.nIncomplete, minSamples, set.nForeignSource)
    }

    private val backtestRunning = AtomicBoolean(false)
    private var backtestJob: Job? = null
    private val _backtests = MutableStateFlow<Map<String, ModelBacktest>>(emptyMap())

    /** By model id; this process only. */
    val backtests: StateFlow<Map<String, ModelBacktest>> = _backtests.asStateFlow()

    /** One at a time, process-wide; in [appScope], so leaving the panel does not cancel it. */
    fun startBacktest(modelId: String, days: Int?) {
        if (!backtestRunning.compareAndSet(false, true)) {
            if (_backtests.value[modelId] !is ModelBacktest.Running) {
                _backtests.update { it + (modelId to ModelBacktest.Refused(days, BacktestRefusal.BUSY)) }
            }
            return
        }
        _backtests.update { it + (modelId to ModelBacktest.Running(days, 0, 0)) }
        backtestJob = appScope.launch(dispatchers.default) {
            try {
                val outcome = runBacktest(modelId, days) { done, total ->
                    if (done % BACKTEST_PROGRESS_EVERY == 0 || done == total) {
                        _backtests.update { it + (modelId to ModelBacktest.Running(days, done, total)) }
                    }
                }
                _backtests.update { it + (modelId to outcome) }
            } catch (e: CancellationException) {
                _backtests.update { it - modelId }
                throw e
            } catch (e: Exception) {
                Timber.w(e, "backtest of %s failed", modelId)
                _backtests.update { it + (modelId to ModelBacktest.Refused(days, BacktestRefusal.FAILED)) }
            } finally {
                backtestRunning.set(false)
            }
        }
    }

    private val _comparison = MutableStateFlow<ModelComparison?>(null)

    /** This process only. */
    val comparison: StateFlow<ModelComparison?> = _comparison.asStateFlow()

    /** Shares the one-at-a-time slot with [startBacktest]. */
    fun startComparison(days: Int?) {
        if (!backtestRunning.compareAndSet(false, true)) {
            _comparison.value = ModelComparison.Refused(days, BacktestRefusal.BUSY)
            return
        }
        backtestJob = appScope.launch(dispatchers.default) {
            try {
                _comparison.value = runComparison(days)
            } catch (e: CancellationException) {
                _comparison.value = null
                throw e
            } catch (e: Exception) {
                Timber.w(e, "comparison failed")
                _comparison.value = ModelComparison.Refused(days, BacktestRefusal.FAILED)
            } finally {
                backtestRunning.set(false)
            }
        }
    }

    fun cancelComparison() {
        if (_comparison.value is ModelComparison.Running) backtestJob?.cancel()
    }

    private suspend fun runComparison(days: Int?): ModelComparison {
        val zoo = zooController.models.value
        val transformers = inferenceController.state.value.running.map { it.modelId }
            .filter { inferenceController.descriptorOf(it) != null }
        val ids = transformers + zoo.map { it.id }
        if (ids.isEmpty()) return ModelComparison.Refused(days, BacktestRefusal.NOT_LOADED)
        val ctx = maxOf(
            zoo.maxOfOrNull { it.ctxSteps + it.interpMaxSteps } ?: 0,
            transformers.mapNotNull { inferenceController.descriptorOf(it) }
                .maxOfOrNull { it.maxContextPatches * it.patchSize } ?: 0,
        )
        val (plan, refused) = backtestPlan(days, ctx, ACCURACY_HORIZONS_MIN.max() * 60_000L)
        if (plan == null) return ModelComparison.Refused(days, refused ?: BacktestRefusal.FAILED)
        val raws = LinkedHashMap<String, BacktestRaw>()
        ids.forEachIndexed { i, id ->
            _comparison.value = ModelComparison.Running(days, id, i + 1, ids.size)
            rawFor(id, plan) { _, _ -> }.first?.let { raws[id] = it }
        }
        fun key(p: ModelPrediction) = p.sourceId to p.cycleTsMs
        val shared = raws.values.map { r -> r.forecasts.filter { it.eligible }.mapTo(HashSet(), ::key) }
            .reduceOrNull { a, b -> a.apply { retainAll(b) } }.orEmpty()
        val zooIds = zoo.mapTo(HashSet()) { it.id }
        val rows = raws.map { (id, r) ->
            val kept = BacktestRaw(r.forecasts.filter { key(it) in shared }, r.adapterAttached, r.stopped)
            ModelComparison.Row(id, id in zooIds, backtestDone(days, plan, kept, System.nanoTime()).metrics)
        }
        return ModelComparison.Done(days, shared.size, rows)
    }

    fun cancelBacktest(modelId: String) {
        if (_backtests.value[modelId] is ModelBacktest.Running) backtestJob?.cancel()
    }

    /** A result describes the model as it ran; an offset, adapter or artifact change voids it. */
    private fun dropBacktest(modelId: String) {
        cancelBacktest(modelId)
        _backtests.update { it - modelId }
    }

    /** One sensor's whole record, newest first; the live series takes its rows by count. */
    private class BacktestStream(val source: CgmSourceId, val newestFirst: List<CgmReading>) {
        val indexOf = HashMap<Long, Int>(newestFirst.size * 2).apply {
            newestFirst.forEachIndexed { i, r -> put(r.tsMs, i) }
        }
    }

    private class BacktestOrigin(val stream: BacktestStream, val tsMs: Long)

    /** What every model of one run is scored against: the same origins, rows and dose snapshot. */
    private class BacktestPlan(
        val streams: List<BacktestStream>,
        val origins: List<BacktestOrigin>,
        val doses: DoseSnapshot,
        val since: Long,
        val now: Long,
    ) {
        /** On the phone when the anchor arrived. */
        fun known(r: CgmReading, asOfMs: Long): Boolean = r.rxWallMs <= asOfMs

        fun asOf(o: BacktestOrigin): Long =
            maxOf(o.tsMs, o.stream.newestFirst[o.stream.indexOf.getValue(o.tsMs)].rxWallMs)
    }

    /** The forecasts of one model over a plan, before any scoring. */
    private class BacktestRaw(
        val forecasts: List<ModelPrediction>,
        val adapterAttached: Boolean,
        val stopped: BacktestStop?,
    )

    private suspend fun backtestPlan(
        days: Int?,
        contextSteps: Int,
        horizonMs: Long,
        only: CgmSourceId? = null,
    ): Pair<BacktestPlan?, BacktestRefusal?> {
        val now = System.currentTimeMillis()
        val sourceIds = repository.allSourceIds().filter { only == null || it == only }
        if (sourceIds.isEmpty()) return null to BacktestRefusal.NO_SENSOR
        val since = days?.let { now - it.toLong() * 86_400_000L } ?: 0L
        val lastOrigin = now - ACCURACY_HORIZONS_MIN.max() * 60_000L
        val inWindow = sourceIds.filter { (repository.readingExtent(it)?.newestMs ?: -1L) >= since }
        val streams = inWindow.map { id ->
            BacktestStream(id, repository.readingsInRange(id, 0L, now).asReversed())
        }
        val origins = streams.flatMap { s ->
            s.newestFirst.asReversed()
                .filter { it.bgMgdl != null && isRealMeasurement(it.provenance, it.flag) && it.tsMs in since..lastOrigin }
                .map { BacktestOrigin(s, it.tsMs) }
        }
        if (origins.isEmpty()) return null to BacktestRefusal.NO_HISTORY
        val contextFrom = origins.minOf { it.tsMs } - contextSteps * CurveEngine.STEP_MS
        val horizonEnd = origins.maxOf { it.tsMs } + horizonMs + CurveEngine.STEP_MS
        val doses = doseStore.snapshot(contextFrom - ChannelBuilder.PAD_MS, horizonEnd)
        return BacktestPlan(streams, origins, doses, since, now) to null
    }

    /** A zoo model's plan, or a transformer's; one model of either kind per run. */
    private suspend fun planFor(
        modelId: String,
        days: Int?,
        only: CgmSourceId? = null,
    ): Pair<BacktestPlan?, BacktestRefusal?> {
        zooController.descriptorOf(modelId)?.let { z ->
            return backtestPlan(days, z.ctxSteps + z.interpMaxSteps, z.zoneSteps * CurveEngine.STEP_MS, only)
        }
        val d = inferenceController.descriptorOf(modelId) ?: return null to BacktestRefusal.NOT_LOADED
        return backtestPlan(days, d.maxContextPatches * d.patchSize, d.predictionHorizonHours * 3_600_000L, only)
    }

    private suspend fun rawFor(
        modelId: String,
        plan: BacktestPlan,
        onProgress: (done: Int, total: Int) -> Unit,
    ): Pair<BacktestRaw?, BacktestRefusal?> {
        zooController.descriptorOf(modelId)?.let { return zooBacktestRaw(modelId, it, plan, onProgress) to null }
        val d = inferenceController.descriptorOf(modelId) ?: return null to BacktestRefusal.NOT_LOADED
        return transformerBacktestRaw(modelId, d, plan, onProgress)
    }

    private suspend fun runBacktest(
        modelId: String,
        days: Int?,
        onProgress: (done: Int, total: Int) -> Unit,
    ): ModelBacktest {
        val t0 = System.nanoTime()
        val (plan, refused) = planFor(modelId, days)
        if (plan == null) return ModelBacktest.Refused(days, refused ?: BacktestRefusal.FAILED)
        val (raw, why) = rawFor(modelId, plan, onProgress)
        if (raw == null) return ModelBacktest.Refused(days, why ?: BacktestRefusal.FAILED)
        return backtestDone(days, plan, raw, t0)
    }

    private suspend fun zooBacktestRaw(
        modelId: String,
        desc: ZooDescriptor,
        plan: BacktestPlan,
        onProgress: (done: Int, total: Int) -> Unit,
    ): BacktestRaw {
        val steps = desc.ctxSteps + desc.interpMaxSteps
        val inputAt: suspend (BacktestOrigin) -> ZooInput? = { o ->
            val newestFirst = o.stream.newestFirst
            val asOf = plan.asOf(o)
            val start = o.tsMs - (steps - 1) * CurveEngine.STEP_MS
            val hist = DoubleArray(steps) { Double.NaN }
            var j = o.stream.indexOf.getValue(o.tsMs)
            while (j < newestFirst.size && newestFirst[j].tsMs >= start) {
                val r = newestFirst[j]
                val bg = r.bgMgdl
                if (bg != null && isRealMeasurement(r.provenance, r.flag) && plan.known(r, asOf)) {
                    hist[((r.tsMs - start) / CurveEngine.STEP_MS).toInt()] = bg.toDouble()
                }
                j++
            }
            val builder = ChannelBuilder(curveEngine, plan.doses.at(asOf))
            ZooInput(o.tsMs, o.tsMs, o.stream.source.value, hist, zooDoses(builder))
        }
        return BacktestRaw(zooController.backtest(modelId, plan.origins, inputAt, onProgress), false, null)
    }

    private suspend fun backtestDone(days: Int?, plan: BacktestPlan, raw: BacktestRaw, t0: Long): ModelBacktest.Done {
        // Newest first, as `forecastWindows` hands the suite its rows.
        val newestFirst = raw.forecasts.sortedByDescending { it.cycleTsMs }
        val sources = plan.streams.mapTo(HashSet()) { it.source }
        val set = repository.forecastWindowsOf(newestFirst, sources, ACCURACY_HORIZONS_MIN.max(), plan.since, plan.now)
        val bySource = raw.forecasts.groupingBy { it.sourceId }.eachCount()
        return ModelBacktest.Done(
            days = days,
            metrics = metricsOf(set, ACCURACY_MIN_SAMPLES, includeCgEga = true),
            nForecasts = raw.forecasts.size,
            nOrigins = plan.origins.size,
            forecastsBySource = plan.streams.mapNotNull { s ->
                bySource[s.source.value]?.let { s.source.value to it }
            }.toMap(),
            adapterAttached = raw.adapterAttached,
            stopped = raw.stopped,
            elapsedMs = (System.nanoTime() - t0) / 1_000_000L,
            finishedAtMs = System.currentTimeMillis(),
            examples = pickBacktestExamples(set, BACKTEST_EXAMPLE_CONTEXT_MS, BACKTEST_EXAMPLES_PER_LIST),
        )
    }

    private suspend fun transformerBacktestRaw(
        modelId: String,
        desc: ModelDescriptor,
        plan: BacktestPlan,
        onProgress: (done: Int, total: Int) -> Unit,
    ): Pair<BacktestRaw?, BacktestRefusal?> {
        val maxSteps = desc.maxContextPatches * desc.patchSize
        val minSteps = desc.minContextPatches * desc.patchSize
        val doses = plan.doses
        fun known(r: CgmReading, asOfMs: Long) = plan.known(r, asOfMs)

        val inputAt: suspend (BacktestOrigin, ModelDescriptor) -> InferenceController.BacktestInput? = { o, _ ->
            val newestFirst = o.stream.newestFirst
            val at = o.stream.indexOf.getValue(o.tsMs)
            val asOf = maxOf(o.tsMs, newestFirst[at].rxWallMs)
            val limit = maxSteps + BG_SERIES_ROW_MARGIN
            val rows = ArrayList<CgmReading>(limit)
            var j = at
            while (j < newestFirst.size && rows.size < limit) {
                if (known(newestFirst[j], asOf)) rows += newestFirst[j]
                j++
            }
            assembleBgSeries(rows, o.stream.source.value, maxSteps, minSteps)?.let { series ->
                val builder = ChannelBuilder(curveEngine, doses.at(asOf))
                InferenceController.BacktestInput(
                    cycleTsMs = o.tsMs,
                    series = series,
                    context = ContextChannelSource { g, n -> dashboardCurveChannels(g, n, builder) },
                    future = FutureOverrideSource { r, n -> dashboardFutureChannels(r, n, builder) },
                )
            }
        }
        val run = inferenceController.backtest(modelId, plan.origins, inputAt, onProgress)
        run.refusal?.let { return null to it }
        return BacktestRaw(run.forecasts, run.adapterAttached, run.stopped) to null
    }

    /** False when [modelId] has no finished backtest in this process. */
    suspend fun writeBacktestPdf(modelId: String, out: OutputStream): Boolean {
        val done = _backtests.value[modelId] as? ModelBacktest.Done ?: return false
        val labels = backtestSensors.first().associate { it.id to it.label }
        val target = statsRepository.targetRange.first()
        val lattices = errorGridLattices()
        suspend fun panelOf(e: BacktestExample): BacktestPdf.Panel {
            val from = e.cycleTsMs - BACKTEST_EXAMPLE_CONTEXT_MS
            val to = e.cycleTsMs + e.window.realizedBg.size * e.stepMs
            val readings = repository.readingsInRange(CgmSourceId(e.sourceId), from, e.cycleTsMs)
                .filter { it.bgMgdl != null && isRealMeasurement(it.provenance, it.flag) }
            return BacktestPdf.Panel(
                e, labels[e.sourceId] ?: "CGM", readings, doseStore.carbEvents(from, to), doseStore.insulinEvents(from, to),
            )
        }
        val good = done.examples.good.map { panelOf(it) }
        val bad = done.examples.bad.map { panelOf(it) }
        withContext(dispatchers.io) {
            BacktestPdf.write(appContext.localized().resources, out, modelId, done, labels, target, lattices, good, bad)
        }
        return true
    }

    // §8.4: correction reaches only drawn fans: BG panel overlay, hindsight sweep, link forecast.

    /** One fit at a time, process-wide; a second entry is refused, never queued. */
    private val bandCalibrationRunning = AtomicBoolean(false)

    /** Observed from Room, so a fit lands without reopening the panel; survives process death. */
    val bandCalibrations: StateFlow<Map<String, BandCalibration>> =
        repository.observeBandCalibrations()
            .stateIn(appScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** §8.4 apply. Null means draw the raw fan: expired, wrong shape, or the core refused. */
    fun calibratedBands(
        calibrations: Map<String, BandCalibration>,
        modelId: String,
        bandsMgdl: List<Double>,
        horizonSteps: Int,
        nQuantiles: Int,
    ): List<Double>? {
        val delta = eligibleDelta(calibrations, modelId, horizonSteps, nQuantiles) ?: return null
        return nativeCore.applyQuantileConformal(bandsMgdl, delta)
    }

    /** [calibratedBands] over one model's fans. [fansMgdl] is fan-major. */
    fun calibratedFanBatch(
        calibrations: Map<String, BandCalibration>,
        modelId: String,
        fansMgdl: () -> List<Double>,
        horizonSteps: Int,
        nQuantiles: Int,
    ): List<Double>? {
        // [fansMgdl] flattens a day of fans that a null delta would discard.
        val delta = eligibleDelta(calibrations, modelId, horizonSteps, nQuantiles) ?: return null
        return nativeCore.applyQuantileConformalBatch(fansMgdl(), delta)
    }

    /** Eligibility half of the §8.4 apply, factored so a fan is never raw on one surface only. */
    private fun eligibleDelta(
        calibrations: Map<String, BandCalibration>,
        modelId: String,
        horizonSteps: Int,
        nQuantiles: Int,
    ): List<Double>? {
        val cal = calibrations[modelId] ?: return null
        // A delta fitted at a different horizon or fan width is not this forecast's correction.
        if (cal.steps != horizonSteps || cal.nQuantiles != nQuantiles) return null
        // Stale: row is kept so the drill-down can say what lapsed, but stops being drawn.
        if (cal.expiredAt(System.currentTimeMillis())) return null
        // A delta states one sensor's error; null on either side refuses an unvouched fix.
        val authoritative = registry.authoritative.value?.value
        if (authoritative == null || cal.sourceId != authoritative) return null
        return cal.delta
    }

    /** [modelId]'s own forecast horizon, minutes; null when it cannot be established. */
    private fun modelHorizonMin(modelId: String): Int? {
        val state = inferenceState.value
        val fromDescriptor = state.metas.firstOrNull { it.modelId == modelId }?.predictionHorizonHours
        if (fromDescriptor != null && fromDescriptor > 0) return fromDescriptor * 60
        val p = state.predictions.firstOrNull { it.modelId == modelId } ?: return null
        if (p.horizonSteps <= 0 || p.stepMs <= 0L) return null
        return (p.horizonSteps.toLong() * p.stepMs / 60_000L).toInt()
    }

    /** By hand: a source change can't be detected once older forecasts have aged out. */
    suspend fun dropBandCalibration(modelId: String) = withContext(dispatchers.io) {
        runCatching { repository.deleteBandCalibration(modelId) }
        Unit
    }

    suspend fun fitBandCalibration(
        modelId: String,
        days: Int = ACCURACY_WINDOW_DAYS,
        minCalWindows: Int = CONFORMAL_MIN_CAL_WINDOWS,
    ): BandCalibrationOutcome {
        if (!bandCalibrationRunning.compareAndSet(false, true)) {
            return BandCalibrationOutcome(null, false, 0, 0, BandFitRefusal.BUSY)
        }
        // The replay borrows the backtest's scratch entry, so it takes the backtest's slot too.
        if (!backtestRunning.compareAndSet(false, true)) {
            bandCalibrationRunning.set(false)
            return BandCalibrationOutcome(null, false, 0, 0, BandFitRefusal.BUSY)
        }
        try {
            val horizonMin = modelHorizonMin(modelId)
                ?: return BandCalibrationOutcome(null, false, 0, 0, BandFitRefusal.HORIZON_UNKNOWN)
            val authoritative = repository.authoritativeSourceId()
                ?: return BandCalibrationOutcome(null, false, 0, 0)
            val plan = planFor(modelId, days, authoritative).first
                ?: return BandCalibrationOutcome(null, false, 0, 0)
            val stride = CONFORMAL_ORIGIN_STRIDE.coerceIn(1, plan.origins.size)
            val forecasts = ArrayList<ModelPrediction>()
            var adapterAttached = false
            var set = ForecastWindowSet.EMPTY
            var fit: ConformalFit? = null
            // Coarse grid first, then midway between, until the split is large enough.
            for (offset in (0 until stride).sortedBy { Integer.reverse(it).toUInt() }) {
                val pass = plan.origins.filterIndexed { i, _ -> i % stride == offset }
                val sub = BacktestPlan(plan.streams, pass, plan.doses, plan.since, plan.now)
                val raw = rawFor(modelId, sub) { _, _ -> }.first ?: break
                adapterAttached = adapterAttached || raw.adapterAttached
                forecasts += raw.forecasts
                // Newest first in, newest first out; the conformal split is chronological.
                val newestFirst = forecasts.sortedByDescending { it.cycleTsMs }
                set = repository.forecastWindowsOf(newestFirst, setOf(authoritative), horizonMin, plan.since, plan.now)
                if (set.windows.isNotEmpty()) {
                    val chronological = set.windows.asReversed()
                    fit = withContext(dispatchers.default) {
                        nativeCore.fitQuantileConformal(chronological, minCalWindows)
                    }
                }
                if (fit?.sufficient == true || raw.stopped != null) break
            }
            // `steps == 0` is "nothing was scoreable" — no result, not a refusal with n = 0.
            if (fit == null || fit.steps == 0) {
                return BandCalibrationOutcome(null, false, set.nMatured, set.nIncomplete, adapterAttached = adapterAttached)
            }
            if (!fit.sufficient) {
                return BandCalibrationOutcome(fit, false, set.nMatured, set.nIncomplete, adapterAttached = adapterAttached)
            }
            repository.putBandCalibration(
                BandCalibration(
                    modelId = modelId,
                    delta = fit.delta,
                    steps = fit.steps,
                    nQuantiles = fit.nQuantiles,
                    nCal = fit.nCal,
                    nEval = fit.nEval,
                    maxAbsDeltaMgdl = fit.maxAbsDeltaMgdl,
                    cov90Raw = fit.cov90Raw,
                    cov90Cal = fit.cov90Cal,
                    meanWidth90Raw = fit.meanWidth90Raw,
                    meanWidth90Cal = fit.meanWidth90Cal,
                    windowDays = days,
                    fittedAtMs = plan.now,
                    // From the repository, not the registry: the plan replayed this sensor alone.
                    sourceId = authoritative.value,
                ),
            )
            return BandCalibrationOutcome(fit, true, set.nMatured, set.nIncomplete, adapterAttached = adapterAttached)
        } finally {
            backtestRunning.set(false)
            bandCalibrationRunning.set(false)
        }
    }

    /** Hours, floored at the model's MIN_CONTEXT so the gate cannot fall below what it needs. */
    suspend fun warmupHours(): Double =
        (repository.getKv(KV_WARMUP_HOURS)?.toDoubleOrNull() ?: InferenceControllerDefaults.WARMUP_HOURS)
            .coerceAtLeast(InferenceControllerDefaults.MIN_WARMUP_HOURS.toDouble())

    val warmupHoursSetting: Flow<Int> = repository.observeKv(KV_WARMUP_HOURS).map { raw ->
        (raw?.toDoubleOrNull() ?: InferenceControllerDefaults.WARMUP_HOURS)
            .coerceAtLeast(InferenceControllerDefaults.MIN_WARMUP_HOURS.toDouble())
            .toInt()
    }

    suspend fun setWarmupHours(hours: Int) {
        val clamped = hours.coerceIn(InferenceControllerDefaults.MIN_WARMUP_HOURS, WARMUP_HOURS_MAX)
        repository.putKv(KV_WARMUP_HOURS, clamped.toString(), System.currentTimeMillis())
    }

    // INFERENCE.md §7.1: one window shared by forecast cycle, calculator rolls, dashboard overlay.

    val savgolWindow: Flow<Int> get() = settingsStore.savgolWindow

    suspend fun smoothingWindow(): Int = settingsStore.currentSavgolWindow()

    /** Snapped to an offered detent. */
    suspend fun setSmoothingWindow(window: Int) = settingsStore.setSavgolWindow(window)

    fun startInference() {
        appScope.launch {
            refreshAlarmConfig()
            inferenceController.restoreLast()
            inferenceController.refreshModels()
        }
        // Bridge flag is read on the CGM hot path from a plain field; must be published at startup.
        appScope.launch { refreshNightscoutEnabled() }
        appScope.launch { settingsStore.dropRetiredKeys() }
        appScope.launch { settingsStore.themeId.collect { themeIdSnapshot = it } }
        appScope.launch {
            settingsStore.migrateBiohackerKey()
            settingsStore.biohackerMode.collect { biohackerModeSnapshot = it }
        }
        appScope.launch { settingsStore.snoozeMin.collect { snoozeMinSnapshot = it } }
        appScope.launch { settingsStore.appLockTimeoutMin.collect { appLockTimeoutSnapshot = it } }
        appScope.launch { settingsStore.forecastMode.collect { forecastModeSnapshot = it } }
    }

    /** The Nightscout api-secret at rest, Keystore-wrapped — never in the keep-forever Room DB. */
    val tokenStore: TokenStore by lazy { KeystoreTokenStore(appContext) }

    // One-way mirror of BG, carbs and bolus to a Nightscout host.

    /** URL + on/off in `kv`, the api-secret in the Keystore. */
    val nightscoutConfigStore: NightscoutConfigStore by lazy {
        NightscoutConfigStore(
            getKv = repository::getKv,
            putKv = repository::putKv,
            tokens = tokenStore,
        )
    }

    val nightscoutClient: NightscoutClient by lazy {
        OkHttpNightscoutClient(
            config = { nightscoutConfigStore.current() },
            dispatchers = dispatchers,
            offline = { settingsStore.currentOffline() },
        )
    }

    val nightscoutEnqueuer: NightscoutEnqueuer by lazy { NightscoutEnqueuer(repository) }

    // Encrypted analysis (docs/ANALYZE.md): encrypted features out, encrypted results back.
    val analyzeSettings: com.polyphemus.analyze.AnalyzeSettings by lazy {
        com.polyphemus.analyze.AnalyzeSettings(getKv = repository::getKv, putKv = repository::putKv)
    }

    val analyzeController: com.polyphemus.analyze.AnalyzeController by lazy {
        com.polyphemus.analyze.AnalyzeController(
            files = com.polyphemus.analyze.store.AnalyzeFiles(File(appContext.filesDir, "analyze")),
            api = com.polyphemus.analyze.client.PolyphemusApi(
                config = { analyzeSettings.server() },
                token = { com.polyphemus.analyze.client.BoundToken.parse(tokenStore.get(com.polyphemus.analyze.AnalyzeKeys.TOKEN_ID)) },
                offline = { settingsStore.currentOffline() },
            ),
            settings = analyzeSettings,
            tokens = tokenStore,
            sealer = com.polyphemus.analyze.store.KeystoreSealer("t1dm_analyze_secret_key"),
            fhe = com.polyphemus.fhe.Fhe,
            scope = appScope,
            network = { com.polyphemus.analyze.pipeline.netStateNow(appContext) },
            online = { com.polyphemus.analyze.pipeline.onlineNow(appContext) },
            landmarks = { com.polyphemus.analyze.pipeline.Landmarks(appContext) },
            onResult = { job, y ->
                val c = if (job.capture.isEmpty()) null else captureStore.also { it.load() }.items.value?.firstOrNull { it.id == job.capture }
                val thumb = c?.let { captureStore.thumbBytes(it.id) }
                reportStore.add(job, y, c?.takenAt ?: job.submittedAt, thumb, persist = analyzeSettings.keepReports())
            },
        )
    }

    // Its own directory and key: deleting a photo keeps its reports.
    val reportStore: com.polyphemus.analyze.store.ReportStore by lazy {
        com.polyphemus.analyze.store.ReportStore(
            File(appContext.noBackupFilesDir, "reports"),
            com.polyphemus.analyze.store.KeystoreSealer("t1dm_reports_key"),
            migrate = { sink -> captureStore.drainLegacy(sink) },
        )
    }

    // Outside filesDir/analyze, so Forget (which wipes that) keeps the photos.
    val captureStore: com.polyphemus.analyze.store.CaptureStore by lazy {
        com.polyphemus.analyze.store.CaptureStore(
            File(appContext.noBackupFilesDir, "captures"),
            com.polyphemus.analyze.store.KeystoreSealer("t1dm_captures_key"),
        )
    }

    /** Publishes bridge on/off to the repository, consulted on the CGM hot path. */
    suspend fun refreshNightscoutEnabled() {
        // Startup runs this on appScope, which has no handler: a throw kills the CGM service too.
        repository.nightscoutBridgeEnabled = try {
            nightscoutConfigStore.current() != null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Nightscout config unreadable; bridge off")
            false
        }
    }

    /** Returns what the host said to a probe. */
    suspend fun saveNightscoutBridge(url: String, secret: String, enabled: Boolean, allowCleartext: Boolean): String {
        nightscoutConfigStore.save(url, secret, enabled, System.currentTimeMillis(), allowCleartext)
        refreshNightscoutEnabled()
        return if (enabled) {
            nightscoutClient.probe().resolve(appContext)
        } else {
            appContext.localized().getString(R.string.app_nightscout_off)
        }
    }

    suspend fun probeNightscout(): String = nightscoutClient.probe().resolve(appContext)

    /** Purge last: a row enqueued before the refresh still lands in the queue it clears. */
    fun removeNightscoutBridge(): Job = appScope.launch(dispatchers.io) {
        // appScope has no handler; a throw here would take the CGM service down with it.
        try {
            nightscoutConfigStore.remove(System.currentTimeMillis())
            refreshNightscoutEnabled()
            queueDrainer.purgeNightscout()
            syncManager.clearNightscoutError()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Nightscout removal incomplete")
        }
    }

    private val queueDrainer: QueueDrainer by lazy {
        QueueDrainer(
            dao = database.outboxDao(),
            sampleAt = repository::sampleAt,
            dispatchers = dispatchers,
            nightscout = nightscoutClient,
            trendAt = repository::authoritativeTrendAt,
            offline = { settingsStore.currentOffline() },
        )
    }

    /** Always-on orchestrator; the FGS calls [SyncManager.launch] in its lifecycle scope. */
    val syncManager: SyncManager by lazy {
        SyncManager(
            drainer = queueDrainer,
            dispatchers = dispatchers,
            onSent = { at -> repository.putKv(com.polyphemus.sync.nightscout.NightscoutKeys.LAST_SENT, at.toString(), at) },
        )
    }

    val nightscoutError: StateFlow<UiText?> get() = syncManager.nightscoutError

    /** Erase everything, return to first-run in place. Process not killed, GATT survives. */
    suspend fun resetAllData() = withContext(dispatchers.io) {
        // Drop the link session before the wipe: a late push would re-persist the erased pairing.
        runCatching { linkHub.stopForReset() }
        try {
            repository.wipeAllData(preserveCgmSources = true)
            // A cut entry holds the erased rows; its undo would write them back.
            bgEdits.clear()
            _bgEditDepth.value = 0
            // Stopped and joined before the token goes, so a running analysis writes nothing back.
            runCatching { analyzeController.wipeLocal() }
            runCatching { captureStore.wipe() }
            runCatching { reportStore.wipe() }
            runCatching { tokenStore.clearAll() }
            com.polyphemus.app.link.LinkKeyCipher.deleteKey()
            // Room-backed StateFlows self-heal from the wiped store; process-scoped caches do not.
            refreshAlarmConfig()
            runCatching { clearSnooze() }
            runCatching { clearBolusAdvice() }
            runCatching { clearRoll() }
            // Plain field the CGM hot path reads; process lives on, so must be re-published.
            runCatching { refreshNightscoutEnabled() }
            // Derived patient data on an app-lifetime object; it must not stay resident.
            runCatching { statsRepository.invalidateCache() }
            // The sensor logs carry readings too.
            runCatching { cgmLogs.clearAll() }
            // Monotonic, in-memory: else the forecast would run on the now-empty history.
            runCatching { inferenceController.resetWarmupLatch() }
        } finally {
            // Nothing else undoes `stopForReset`; a failed or cancelled wipe must still resume.
            withContext(NonCancellable) { runCatching { linkHub.resumeAfterReset() } }
        }
        reevaluateInferenceNow()
    }

    private val _resetting = MutableStateFlow(false)
    val resetting: StateFlow<Boolean> = _resetting.asStateFlow()

    /** App scope, not the screen's: leaving mid-wipe must not cancel it. */
    fun eraseAllAndRestart() {
        if (!_resetting.compareAndSet(false, true)) return
        appScope.launch(dispatchers.main) {
            try {
                resetAllData()
                restartApp()
            } finally {
                _resetting.value = false
            }
        }
    }

    /** Fresh task without killing the process, so the FGS and its GATT session survive. */
    fun restartApp() {
        appContext.packageManager.getLaunchIntentForPackage(appContext.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            ?.let { appContext.startActivity(it) }
    }

    /** Where an exported adapter lands: beside the models, so `adb pull` reaches it. */
    private val adaptersDir: File
        get() = File(appContext.getExternalFilesDir(null), "adapters")

    val labController: LabController by lazy {
        LabController(
            native = nativeCore,
            controller = inferenceController,
            repository = repository,
            adaptersDir = { adaptersDir },
        )
    }

    private val _loraPanel = MutableStateFlow(LoraPanelState(modelId = ""))
    val loraPanel: StateFlow<LoraPanelState> = _loraPanel.asStateFlow()

    private val _panelMaskNote = MutableStateFlow<UiText?>(null)

    /** Last mask run or promotion message; a silent refusal reads as a no-op control. */
    val panelMaskNote: StateFlow<UiText?> = _panelMaskNote.asStateFlow()

    /** LoraPanelState holds Strings; resolved here so a locale switch takes the next update. */
    private fun UiText.str(): String = resolve(appContext)

    /** The cut selector's grid; null hides the control when nothing has been measured. */
    suspend fun maskControls(): MaskControls? {
        val src = repository.authoritativeSourceId() ?: return null
        val rows = repository.recentReadings(src, CUT_ONLY_CONTEXT_STEPS)
        if (rows.none { isRealMeasurement(it.provenance, it.flag) && it.bgMgdl != null }) return null
        return MaskControls(patchMs = 300_000L, maxSpanPatches = CUT_ONLY_CONTEXT_STEPS)
    }

    // Held here, not in the composable: an edit outlives the screen. Session-scoped on purpose.

    private class BgEdit(val rows: List<BgCut>)

    private val bgEdits = ArrayDeque<BgEdit>()
    private val _bgEditDepth = MutableStateFlow(0)

    val bgEditDepth: StateFlow<Int> = _bgEditDepth.asStateFlow()

    private fun pushBgEdit(edit: BgEdit) {
        bgEdits.addLast(edit)
        while (bgEdits.size > BG_EDIT_UNDO_MAX) bgEdits.removeFirst()
        _bgEditDepth.value = bgEdits.size
    }

    /** Only route by which stored BG values leave the record. Both ends snapped to grid slots. */
    fun cutBgRange(fromMs: Long, toMs: Long) {
        appScope.launch {
            val from = PolyphemusRepository.snapToGrid(fromMs)
            val to = PolyphemusRepository.snapToGrid(toMs)
            if (to < from) return@launch
            val cut = runCatching { repository.cutBgRange(from, to, System.currentTimeMillis()) }
                .getOrElse {
                    Timber.tag("AppContainer").w(it, "BG cut failed")
                    _panelMaskNote.value = it.toUiText(R.string.app_mask_cut_failed)
                    return@launch
                }
            if (cut.isEmpty()) {
                _panelMaskNote.value = UiText.res(R.string.app_mask_nothing_stored)
                return@launch
            }
            pushBgEdit(BgEdit(cut))
            _panelMaskNote.value = UiText.plural(R.plurals.app_mask_cut_readings, cut.size)
        }
    }

    fun undoBgEdit() {
        appScope.launch {
            val edit = bgEdits.removeLastOrNull() ?: return@launch
            _bgEditDepth.value = bgEdits.size
            _panelMaskNote.value = runCatching {
                repository.restoreBgCut(edit.rows, System.currentTimeMillis())
                UiText.plural(R.plurals.app_mask_restored_readings, edit.rows.size)
            }.getOrElse { it.toUiText(R.string.app_mask_undo_failed) }
        }
    }

    fun clearPanelMask() {
        _panelMaskNote.value = null
    }

    suspend fun refreshLoraPanel(modelId: String) {
        val desc = inferenceController.descriptorOf(modelId)
        val unavailable = when {
            desc == null -> UiText.res(R.string.app_lab_model_not_loaded).str()
            desc.head == null -> UiText.res(R.string.app_lab_no_head_adapt).str()
            else -> (inferenceController.headState(modelId) as? HeadCache.State.Unusable)?.why?.resolve(appContext)
        }
        val adapters = runCatching { labController.adaptersOf(modelId) }.getOrElse { emptyList() }
        _loraPanel.value = LoraPanelState(modelId = modelId, unavailable = unavailable, adapters = adapters)
    }

    /** Runs in [appScope], not the caller's: a screen's own scope would cancel it on navigation. */
    fun fitAdapter(modelId: String, spec: LoraFitSpec) {
        if (_loraPanel.value.busy) return
        // Progress lives here, not in the screen, so returning re-attaches to a running fit.
        _loraPanel.update {
            it.copy(
                progress = LoraFitProgress(LoraFitProgress.Phase.Replay, 0, 0),
                error = null,
                lastReport = null,
            )
        }
        appScope.launch {
            val note = runCatching {
                labController.fit(
                    modelId,
                    spec,
                    onReplay = { done, total ->
                        _loraPanel.update {
                            it.copy(progress = LoraFitProgress(LoraFitProgress.Phase.Replay, done, total))
                        }
                    },
                    onEpoch = { epoch, epochs ->
                        _loraPanel.update {
                            it.copy(progress = LoraFitProgress(LoraFitProgress.Phase.Train, epoch, epochs))
                        }
                    },
                )
            }.getOrElse {
                Timber.w(it, "adapter fit failed for %s", modelId)
                _loraPanel.update { s -> s.copy(progress = null, error = it.toUiText(R.string.app_lora_fit_failed).str()) }
                return@launch
            }
            val adapters = runCatching { labController.adaptersOf(modelId) }.getOrElse { emptyList() }
            _loraPanel.update { it.copy(progress = null, lastReport = note.str(), adapters = adapters) }
        }
    }

    /** Changes what the model is; the stored correction and forecasts are kept. */
    suspend fun attachAdapter(modelId: String, adapterId: Long) {
        dropBacktest(modelId)
        // A refusal is a RESULT, not an exception.
        runCatching { labController.attach(modelId, adapterId) }
            .onSuccess { refusal ->
                if (refusal != null) {
                    _loraPanel.update { s -> s.copy(error = refusal.resolve(appContext)) }
                } else {
                    // Only when something changed; a refused attach would waste a full forward.
                    reevaluateInferenceNow()
                }
            }
            .onFailure { _loraPanel.update { s -> s.copy(error = it.toUiText(R.string.app_lora_attach_failed).str()) } }
        refreshLoraPanel(modelId)
    }

    /** Second action clearing a guard refusal; name compared by the controller, not the dialog. */
    suspend fun overrideAdapterGuard(modelId: String, adapterId: Long, typedName: String) {
        runCatching { labController.overrideGuard(adapterId, typedName) }
            .onSuccess { refusal ->
                if (refusal != null) _loraPanel.update { s -> s.copy(error = refusal.str()) }
            }
            .onFailure { _loraPanel.update { s -> s.copy(error = it.toUiText(R.string.app_lora_override_failed).str()) } }
        refreshLoraPanel(modelId)
    }

    /** In [appScope] like a fit: a screen's own scope would cancel the replay on navigation. */
    fun probeAdapter(modelId: String, adapterId: Long) {
        if (_loraPanel.value.busy) return
        _loraPanel.update {
            it.copy(
                progress = LoraFitProgress(LoraFitProgress.Phase.Replay, 0, 0),
                error = null,
                lastReport = null,
            )
        }
        appScope.launch {
            val note = runCatching {
                labController.probe(modelId, adapterId) { done, total ->
                    _loraPanel.update {
                        it.copy(progress = LoraFitProgress(LoraFitProgress.Phase.Replay, done, total))
                    }
                }
            }.getOrElse { it.toUiText(R.string.app_lora_probe_failed) }
            _loraPanel.update { it.copy(progress = null, lastReport = note.str()) }
            refreshLoraPanel(modelId)
        }
    }

    suspend fun detachAdapter(modelId: String) {
        dropBacktest(modelId)
        runCatching { labController.detach(modelId) }
            .onFailure { _loraPanel.update { s -> s.copy(error = it.toUiText(R.string.app_lora_detach_failed).str()) } }
        refreshLoraPanel(modelId)
        reevaluateInferenceNow()
    }

    suspend fun exportAdapter(adapterId: Long) {
        val note = runCatching { labController.export(adapterId) }.getOrElse { it.toUiText(R.string.app_lora_export_failed) }
        _loraPanel.update { it.copy(lastReport = note.str()) }
    }

    suspend fun importAdapters(modelId: String) {
        val note = runCatching { labController.import(modelId) }.getOrElse { it.toUiText(R.string.app_lora_import_failed) }
        val adapters = runCatching { labController.adaptersOf(modelId) }.getOrElse { emptyList() }
        _loraPanel.update { it.copy(lastReport = note.str(), adapters = adapters) }
    }

    suspend fun importModel(uri: Uri): String {
        val result = runCatching {
            withContext(dispatchers.io) {
                appContext.contentResolver.openInputStream(uri)?.use { inferenceController.importModel(it) }
            } ?: ModelImport.Refused(UiText.res(com.polyphemus.inference.R.string.inference_import_open_failed))
        }.getOrElse {
            ModelImport.Refused(
                it.message?.let(UiText::raw) ?: UiText.res(com.polyphemus.inference.R.string.inference_import_failed),
            )
        }
        return when (result) {
            is ModelImport.Imported -> {
                refreshZoo()
                reevaluateInferenceNow()
                appContext.localized().getString(R.string.app_model_imported, result.id)
            }
            is ModelImport.Refused -> result.reason.resolve(appContext)
        }
    }

    suspend fun removeModel(modelId: String) {
        dropBacktest(modelId)
        runCatching { inferenceController.deleteModel(modelId) }
        withContext(dispatchers.io) {
            runCatching { repository.deletePredictionsForModel(modelId) }
            // Correction was fitted on this model's forecasts; means nothing without them.
            runCatching { repository.deleteBandCalibration(modelId) }
            // An adapter outlives nothing it was fitted on.
            runCatching { repository.deleteLorasForModel(modelId) }
        }
        refreshZoo()
        reevaluateInferenceNow()
    }

    /** The shared curve/PK engine (SPEC §3.3). */
    val curveEngine: CurveEngine by lazy { CurveEngine(nativeCore, dispatchers) }

    private val doseStore: RoomDoseStore by lazy {
        RoomDoseStore(
            engine = curveEngine,
            loggedDoses = database.loggedDoseDao(),
            loggedMeals = database.loggedMealDao(),
            basalSchedules = database.basalScheduleDao(),
        )
    }

    /** Reconstructs carb-appearance / insulin-action channels from logged events (§3.3). */
    val channelBuilder: ChannelBuilder by lazy {
        ChannelBuilder(curveEngine, doseStore, ExerciseChannelSource(::exerciseChannel))
    }

    /** Mixes multi-food GI/custom shapes into one carb-appearance curve. */
    val mealCurveResolver: MealCurveResolver by lazy { MealCurveResolver(curveEngine) }

    /** Glycemic dictionary (FTS5) + saved meals; seeds the bundled dataset once. */
    val mealsController: MealsController by lazy { MealsController(repository, mealCurveResolver, dispatchers) }

    val insulinController: InsulinController by lazy { InsulinController(repository, curveEngine, dispatchers) }

    val savedMeals: Flow<List<SavedMeal>> get() = mealsController.savedMeals
    val customFoods: Flow<List<Food>> get() = mealsController.customFoods

    /** The last 3 distinct GI-bearing logged meals. */
    val recentMeals: Flow<List<RecentMeal>> get() = repository.observeRecentMeals(3)

    fun mealIntakeSince(fromMs: Long): Flow<List<MealIntakeRow>> = repository.observeMealIntake(fromMs)
    val insulinTypes: Flow<List<InsulinType>> get() = insulinController.types

    /** Everything a dose could be written against: Insulin catalogue, then builder rows. */
    val insulinChoices: Flow<List<InsulinChoice>>
        get() = insulinController.types.map { types ->
            insulinPresetCatalog().map(InsulinChoice::Preset) + types.map(InsulinChoice::Type)
        }

    /** Idempotent. Also settles an exercise bout the last process died in the middle of. */
    fun startBuilders() {
        appScope.launch {
            mealsController.seedIfEmpty()
            insulinController.syncBuiltins()
            exerciseController.reconcileOpenSessions(System.currentTimeMillis())
            // Scans before v39 held pulse and respiration themselves; idempotent once moved.
            repository.moveScanOutputsToMeasurements(
                com.polyphemus.core.model.TwinVital.MEASURED.entries.associate { (v, t) -> v.key to t },
                { k -> com.polyphemus.core.model.TwinVital.entries.first { it.key == k }.confKey },
                com.polyphemus.core.model.MeasurementSource.CAMERA,
                ::tzOffsetMin,
                System.currentTimeMillis(),
            )
        }
    }

    // Bout's magnitude belongs in the sample's `exercise` scalar; row + GPS stay phone-local.

    val exerciseController: ExerciseController by lazy {
        ExerciseController(
            repository,
            dispatchers,
            curveEngine,
            carbEquivPerMin = { settingsStore.currentCarbEquivPerMin() },
        )
    }

    val twinScans: Flow<List<com.polyphemus.core.model.TwinScan>> get() = repository.observeTwinScans()

    /** Stands in for the encrypted scan until the server contract settles. */
    fun mockTwinScan(vitals: Map<String, Double> = emptyMap()) {
        appScope.launch {
            val outputs = com.polyphemus.feature.twin.MockTwin.next(repository.latestTwinScan(), kotlin.random.Random.Default)
            val now = System.currentTimeMillis()
            val readings = com.polyphemus.core.model.TwinVital.MEASURED.mapNotNull { (vital, type) ->
                val v = vitals[vital.key]?.takeIf { type.refusal(it, null) == null } ?: return@mapNotNull null
                com.polyphemus.core.model.Measurement(
                    id = 0, type = type.key, tsMs = now, tzOffsetMin = tzOffsetMin(now), value = v, value2 = null,
                    note = null, source = com.polyphemus.core.model.MeasurementSource.CAMERA, updatedAtMs = now,
                )
            }
            val kept = vitals - com.polyphemus.core.model.TwinVital.MEASURED.keys.map { it.key }.toSet()
            repository.insertTwinScan(now, com.polyphemus.core.model.TwinSource.MOCK, outputs + kept, readings)
        }
    }

    /** Camera pulse and respiration by [com.polyphemus.core.model.TwinVital.key], oldest first. */
    val cameraVitalSeries: Flow<Map<String, List<Pair<Long, Double>>>>
        get() = repository.observeMeasurements(com.polyphemus.core.model.TwinVital.MEASURED.values.map { it.key })
            .map(com.polyphemus.core.model.TwinVital::cameraSeries)

    val twinOverrides: Flow<Map<String, Double>> get() = repository.observeTwinOverrides()

    /** Best first. A best from before the board existed stands as its one row. */
    val twinRunScores: Flow<List<RunScore>>
        get() = combine(repository.observeKv(KV_TWIN_RUN_SCORES), repository.observeKv(KV_TWIN_RUN_BEST)) { board, best ->
            decodeRunScores(board).ifEmpty { listOfNotNull(best?.toIntOrNull()?.let { RunScore(RUN_NAME_DEFAULT, it, 0L) }) }
        }

    val twinRunName: Flow<String> get() = repository.observeKv(KV_TWIN_RUN_NAME).map(::runName)

    /** No server keeps a leaderboard yet; sending a score there needs its own privacy switch. */
    val twinRunBoard = RunBoard { null }

    private val runBoardLock = Mutex()

    /** Puts [run] on the board, or renames it there, and keeps its initials for the next run. */
    fun addTwinRunScore(run: RunScore) {
        appScope.launch {
            runBoardLock.withLock {
                val board = twinRunScores.first().withRun(run)
                val now = System.currentTimeMillis()
                repository.putKvBatch(mapOf(KV_TWIN_RUN_SCORES to encodeRunScores(board), KV_TWIN_RUN_NAME to run.name), now)
            }
        }
    }

    /** null clears the edit, so the trait follows the scan again. */
    fun setTwinOverride(key: String, value: Double?) {
        appScope.launch {
            if (value == null) repository.clearTwinOverride(key)
            else repository.setTwinOverride(key, value, System.currentTimeMillis())
        }
    }

    fun clearTwinOverrides() {
        appScope.launch { repository.clearTwinOverrides() }
    }

    fun resetTwinVitals() {
        appScope.launch {
            repository.stripTwinOutputs(com.polyphemus.core.model.TwinVital.KEYS, clearOverrides = false)
            repository.deleteMeasurementsBySource(
                com.polyphemus.core.model.TwinVital.MEASURED.values.map { it.key },
                com.polyphemus.core.model.MeasurementSource.CAMERA,
                System.currentTimeMillis(),
            )
        }
    }

    fun resetTwinBody() {
        appScope.launch { repository.stripTwinOutputs(com.polyphemus.core.model.TwinTrait.KEYS, clearOverrides = true) }
    }

    /** Local only: no outbound path reads the measurement table. */
    val latestMeasurements: Flow<List<com.polyphemus.core.model.Measurement>> get() = repository.observeLatestMeasurements()

    fun measurements(types: List<String>): Flow<List<com.polyphemus.core.model.Measurement>> =
        repository.observeMeasurements(types)

    /** The height the user set; a scanned height is mock output, so BMI never reads it. */
    val userHeightCm: Flow<Double?> get() = twinOverrides.map { it[com.polyphemus.core.model.TwinTrait.HEIGHT.key] }

    /** Canonical units; returns the ids written, for an undo. A pressure's pulse is its own row. */
    suspend fun logMeasurement(
        type: com.polyphemus.core.model.MeasurementType,
        tsMs: Long,
        value: Double,
        value2: Double?,
        note: String?,
        pulse: Double?,
    ): List<Long> {
        val main = com.polyphemus.core.model.Measurement(
            id = 0, type = type.key, tsMs = tsMs, tzOffsetMin = tzOffsetMin(tsMs), value = value, value2 = value2,
            note = note, source = com.polyphemus.core.model.MeasurementSource.MANUAL, updatedAtMs = System.currentTimeMillis(),
        )
        val withPulse = pulse?.let {
            main.copy(type = com.polyphemus.core.model.MeasurementType.PULSE.key, value = it, value2 = null, note = null)
        }
        return repository.insertMeasurements(listOfNotNull(main, withPulse))
    }

    suspend fun editMeasurement(row: com.polyphemus.core.model.Measurement, tsMs: Long, value: Double, value2: Double?, note: String?) =
        repository.updateMeasurement(
            row.copy(
                tsMs = tsMs, tzOffsetMin = tzOffsetMin(tsMs), value = value, value2 = value2, note = note,
                updatedAtMs = System.currentTimeMillis(),
            ),
        )

    /** Returns the deleted rows; [restoreMeasurements] puts them back under their own ids. */
    suspend fun deleteMeasurements(ids: List<Long>): List<com.polyphemus.core.model.Measurement> =
        repository.deleteMeasurements(ids, System.currentTimeMillis())

    suspend fun restoreMeasurements(rows: List<com.polyphemus.core.model.Measurement>) {
        repository.restoreMeasurements(rows)
    }

    /** Record and reminder only: reads and writes its two tables, nothing of dosing or alarms. */
    val medicationReminders: com.polyphemus.app.medication.MedicationReminders by lazy {
        com.polyphemus.app.medication.MedicationReminders(
            appContext, repository, { settingsStore.currentMedHideNames() },
            // No screen answers a reminder; each sync cancels what an earlier build armed.
            enabled = { false },
        )
    }

    val trackers: Flow<Set<String>> get() = settingsStore.trackers

    suspend fun migrateTrackers() = settingsStore.migrateTrackers()

    suspend fun setTracker(id: String, on: Boolean) {
        settingsStore.setTracker(id, on)
        if (id == com.polyphemus.core.model.Trackers.MEDICATIONS) medicationReminders.sync()
    }

    val medications: Flow<List<com.polyphemus.core.model.Medication>> get() = repository.observeMedications()

    fun intakesFor(medicationId: Long): Flow<List<com.polyphemus.core.model.MedicationIntake>> =
        repository.observeIntakes(medicationId)

    fun intakesSince(fromMs: Long): Flow<List<com.polyphemus.core.model.MedicationIntake>> =
        repository.observeIntakesSince(fromMs)

    suspend fun saveMedication(m: com.polyphemus.core.model.Medication): Long {
        val id = repository.saveMedication(m, System.currentTimeMillis())
        if (!m.active || !m.remind) medicationReminders.answered(id)
        medicationReminders.sync()
        return id
    }

    /** Returns the row written and the answer it replaced, so an undo can put that back. */
    suspend fun recordIntake(
        medicationId: Long,
        slotMs: Long?,
        status: String,
    ): Pair<Long, com.polyphemus.core.model.MedicationIntake?> {
        val now = System.currentTimeMillis()
        val before = slotMs?.let { repository.intakeForSlot(medicationId, it) }
        val id = repository.recordIntake(medicationId, slotMs, now, tzOffsetMin(now), status, now)
        if (slotMs != null) medicationReminders.answered(medicationId)
        return id to before
    }

    suspend fun undoIntake(id: Long, before: com.polyphemus.core.model.MedicationIntake?) {
        if (before != null) repository.updateIntake(before, System.currentTimeMillis())
        else repository.deleteIntakes(listOf(id), System.currentTimeMillis())
    }

    suspend fun editIntake(row: com.polyphemus.core.model.MedicationIntake, atMs: Long, status: String, note: String?) =
        repository.updateIntake(
            row.copy(atMs = atMs, tzOffsetMin = tzOffsetMin(atMs), status = status, note = note),
            System.currentTimeMillis(),
        )

    suspend fun deleteIntakes(ids: List<Long>): List<com.polyphemus.core.model.MedicationIntake> =
        repository.deleteIntakes(ids, System.currentTimeMillis())

    suspend fun restoreIntakes(rows: List<com.polyphemus.core.model.MedicationIntake>) {
        repository.restoreIntakes(rows)
    }

    suspend fun deleteMedication(id: Long): com.polyphemus.data.db.DeletedMedication? {
        val gone = repository.deleteMedication(id, System.currentTimeMillis()) ?: return null
        medicationReminders.answered(id)
        medicationReminders.sync()
        return gone
    }

    suspend fun restoreMedication(d: com.polyphemus.data.db.DeletedMedication) {
        repository.restoreMedication(d)
        medicationReminders.sync()
    }

    val sensorPlacements: Flow<Map<String, com.polyphemus.core.model.SensorPlacement>>
        get() = repository.observeSensorPlacements()

    fun placeCgm(p: com.polyphemus.core.model.SensorPlacement) {
        appScope.launch { repository.setSensorPlacement(p, System.currentTimeMillis()) }
    }

    /** Every listed CGM as the twin draws it; one median window per collector. */
    val twinSensors: Flow<List<com.polyphemus.feature.twin.TwinSensor>>
        get() = flow {
            val median = com.polyphemus.feature.twin.RssiMedian()
            emitAll(
                combine(
                    cgmPanel,
                    sensorPlacements,
                    allSources,
                    settingsStore.showSensorNames,
                ) { panel, placed, sources, showNames ->
                    median.retain(panel.sensors.mapTo(HashSet()) { it.id })
                    val byId = sources.associateBy { it.id.value }
                    panel.sensors.map { row ->
                        com.polyphemus.feature.twin.TwinSensor(
                            id = row.id,
                            placement = placed[row.id],
                            rssiDbm = median.feed(row.id, row.rssiDbm),
                            lastReadingMs = row.readingTsMs,
                            focus = row.authoritative,
                            label = row.shortName,
                            serial = byId[row.id]?.incidentalSerial(showNames),
                        )
                    }
                },
            )
        }

    /** Published by [com.polyphemus.app.service.ExerciseService]; null whenever no bout is running. */
    val activeExercise = MutableStateFlow<ActiveExercise?>(null)

    /** Why no bout could start; a running bout has its own reason in [ActiveExercise.degraded]. */
    val exerciseRefusal = MutableStateFlow<UiText?>(null)

    /** One degraded-exercise reason to render. Derived, not stored, so the two can't disagree. */
    val exerciseDegraded: StateFlow<UiText?> =
        combine(activeExercise, exerciseRefusal) { active, refusal -> active?.degraded ?: refusal }
            .stateIn(appScope, SharingStarted.WhileSubscribed(5_000), null)

    private val exerciseSource by lazy {
        AppExerciseSource(
            controller = exerciseController,
            settings = settingsStore,
            active = activeExercise,
            onStart = { kind -> ExerciseService.start(appContext, kind) },
            onStop = { ExerciseService.stop(appContext) },
        )
    }

    val exercise: ExerciseSource get() = exerciseSource

    /** The mood last folded into the wide sample. */
    val latestMood: Flow<Int?> = repository.observeLatestMood()

    /** The exact carb appearance (Ra) curve the model will see for a GI. */
    val previewCarbCurve: suspend (Double, Double) -> DoubleArray = { grams, gi ->
        val (k, theta, dur) = CurveEngine.Presets.carbGammaForGi(gi)
        curveEngine.gamma(grams, k, theta, dur)
    }

    /** Disposal curve a bout lays into the exercise channel; empty if it disposes nothing. */
    val previewExerciseCurve: suspend (Double) -> DoubleArray = { durationMin ->
        val p = ExerciseDisposal.paramsFor(durationMin, settingsStore.currentCarbEquivPerMin())
        if (p.grams <= 0.0) DoubleArray(0) else curveEngine.gamma(p.grams, p.k, p.theta, p.durationMin)
    }

    /** Bit-for-bit the curve logBolus/logBasal persist. Preset by value: a chip tap redraws it. */
    val previewDoseCurve: suspend (Double, InsulinPresetSpec) -> DoubleArray = { units, spec ->
        curveEngine.presetCurve(units, spec)
    }

    /** Model consumes the combined insulin channel; has no use for the basal series. */
    suspend fun dashboardCurveChannels(
        gridStartMs: Long,
        nSteps: Int,
        builder: ChannelBuilder = channelBuilder,
    ): ModelChannels {
        val ch = builder.contextChannels(gridStartMs, nSteps)
        return ModelChannels(ch.carb, ch.insulin, ch.events)
    }

    /** From `sample`, not bout records: rebuilding would re-rate every bout at today's rate. */
    suspend fun exerciseChannel(gridStartMs: Long, nSteps: Int): DoubleArray {
        val out = DoubleArray(nSteps)
        if (nSteps <= 0) return out
        val endMs = gridStartMs + (nSteps - 1).toLong() * CurveEngine.STEP_MS
        val rows = runCatching { repository.samplesInRange(gridStartMs, endMs) }.getOrElse {
            Timber.w(it, "exercise channel read failed; the panel draws no disposal")
            return out
        }
        return exerciseChannelOf(rows, gridStartMs, nSteps)
    }

    /** [rows] may overhang the window; only its slots are read. */
    private fun exerciseChannelOf(rows: List<SampleEntity>, gridStartMs: Long, nSteps: Int): DoubleArray {
        val out = DoubleArray(nSteps)
        for (r in rows) {
            val g = r.exercise ?: continue
            val i = Math.floorDiv(r.ts - gridStartMs, CurveEngine.STEP_MS).toInt()
            if (r.ts >= gridStartMs && i in 0 until nSteps && g.isFinite() && g > 0.0) out[i] = g
        }
        return out
    }

    /** Carbs, combined insulin, and the basal-only sub-channel over one grid window, one gather. */
    suspend fun dashboardOverlayChannels(gridStartMs: Long, nSteps: Int): OverlayInput {
        val ch = channelBuilder.overlayChannels(gridStartMs, nSteps)
        return OverlayInput(ch.carb, ch.insulin, ch.basal, ch.exercise)
    }

    /** `out[i]` = steps in `[gridStartMs + i*GRID_MS, +GRID_MS)`. Densified, never a Room row. */
    suspend fun dashboardStepSeries(gridStartMs: Long, nSteps: Int): IntArray {
        if (nSteps <= 0) return IntArray(0)
        val step = PolyphemusRepository.GRID_MS
        // NOT-MEASURED sentinel, not zero: a bucket with no row was never watched, not still.
        val out = IntArray(nSteps) { StepsFrame.NO_DATA }
        val endMs = gridStartMs + (nSteps - 1).toLong() * step
        for (row in repository.stepSeriesInRange(gridStartMs, endMs)) {
            val i = ((row.ts - gridStartMs) / step).toInt()
            if (i in 0 until nSteps) out[i] = row.steps
        }
        return out
    }

    /** Committed dose tails (§3.3). `announced`/`candidate` empty: passing again double-counts. */
    suspend fun dashboardFutureChannels(
        rollStartMs: Long,
        nFutureSteps: Int,
        builder: ChannelBuilder = channelBuilder,
    ): ModelChannels {
        val fc = builder.futureOverrides(rollStartMs, nFutureSteps, announced = emptyList(), candidate = null)
        return ModelChannels(fc.carb, fc.insulin, fc.events)
    }

    /** §3.6-F provenance: logged doses only. */
    suspend fun iobCobNow(): IobCobReadout {
        val now = System.currentTimeMillis()
        val iob = channelBuilder.onBoard(now, CurveKind.INSULIN)
        val cob = channelBuilder.onBoard(now, CurveKind.CARB)
        val lastLogged = repository.latestLoggedInsulinTs()
        val hasBasal = repository.activeBasalDoses().isNotEmpty()
        return IobCobReadout(
            atMs = now,
            iobU = iob,
            cobG = cob,
            minsSinceLastLoggedInsulin = lastLogged?.let { (now - it) / 60_000L },
            hasBasalSchedule = hasBasal,
        )
    }

    private val selectedModelProvider = SelectedModelProvider {
        val info = inferenceController.authorityModelInfo()
        if (info == null || !info.real) null
        else object : SelectedModelHandle {
            override val descriptor = info.descriptor
            override val backendInfo = calcBackendInfo(info)
            override suspend fun run(input: GraphTensors): com.polyphemus.inference.backend.GraphOutput =
                inferenceController.runSelectedAuthority(info, input)

            override suspend fun adapt(
                out: com.polyphemus.inference.backend.GraphOutput,
                gi: com.polyphemus.core.model.GraphInput,
            ): List<Double>? = inferenceController.adaptedHeadRawFor(info, out, gi)
        }
    }

    /** fp32 XNNPACK CPU authority (§3.6-E) or nothing; `:calc` never sees another backend. */
    private fun calcBackendInfo(info: com.polyphemus.inference.InferenceController.SelectedModelInfo): BackendInfo =
        BackendInfo(backend = info.backend, blind = info.descriptor.blind)

    /** Drives the selected fp32 model, gating each roll on the Rust degeneracy check. */
    private val rollingForecaster by lazy {
        RollingForecaster(
            native = nativeCore,
            dispatchers = dispatchers,
            channels = channelBuilder,
            history = RoomBgHistoryProvider(repository, registry),
            selected = selectedModelProvider,
            smoothingWindowProvider = { smoothingWindow() },
        )
    }

    /** Dose-scaled gamma PK announced-future events (§3.3); searches the last logged insulin. */
    private val bolusResolver = BolusResolver { doseU, atMs ->
        listOf(curveEngine.rapidEvent(doseU, atMs, resolveRapidPreset(null)))
    }

    private val bolusCalculator by lazy { BolusCalculator(rollingForecaster, bolusResolver) }

    /** Probe's meal at a pinned GI: a moving GI surfaces as the patient's own ratio changing. */
    private val probeCarbResolver = CarbResolver { grams, atMs ->
        val (k, theta, dur) = CurveEngine.Presets.carbGammaForGi(PROBE_GI)
        listOf(curveEngine.carbEvent(grams, atMs, k, theta, dur, PROBE_GI))
    }

    private val sensitivityProbe by lazy {
        SensitivityProbe(
            rollingForecaster,
            bolusResolver,
            probeCarbResolver,
            selectedModelId = { inferenceController.authorityModelInfo()?.takeIf { it.real }?.id },
        )
    }

    /** §3.6-D anchor facts from the authoritative source's recent readings (null ⇒ no signal). */
    private val anchorSource = AnchorInfoSource { nowMs -> buildAnchorInfo(nowMs) }

    /** §3.6-F logged-doses-only IOB/COB snapshot (fail-closed: null ⇒ store failure). */
    private val iobSource = IobSource { nowMs -> buildIobSnapshot(nowMs) }

    /** §3.6-E backend/precision provenance; null (⇒ refusal) with no real selected model. */
    private val backendSource = BackendInfoSource {
        val info = inferenceController.authorityModelInfo()
        if (info == null || !info.real) null else calcBackendInfo(info)
    }

    /** Fail-closed: gate → grid search → degeneracy → rails → card. */
    val doseAdvisor: DoseAdvisor by lazy {
        DoseAdvisor(bolusCalculator, anchorSource, iobSource, backendSource, { smoothingWindow() })
    }

    /** Never actuates. */
    sealed interface BolusAdviceUi {
        data object Idle : BolusAdviceUi
        data object Running : BolusAdviceUi

        /** [computedAtMs] is the search start; [targetMgdl] null = the Settings objective. */
        data class Ready(val result: AdviceResult, val computedAtMs: Long, val targetMgdl: Double?) : BolusAdviceUi
    }

    val bolusAdvice = MutableStateFlow<BolusAdviceUi>(BolusAdviceUi.Idle)

    /** Called from [com.polyphemus.app.service.DoseCalcService] on a cancellable foreground job. */
    suspend fun runBolusAdvice(
        announcedCarbG: Double,
        announcedGi: Double,
        manualTargetMgdl: Double? = null,
        config: CalcConfig? = null,
    ) {
        bolusAdvice.value = BolusAdviceUi.Running
        // Loaded fresh per run, so a Settings edit takes effect on the next recommendation.
        val base = config ?: runCatching { settingsStore.currentCalcConfig() }.getOrDefault(CalcConfig())
        // Manual target overrides the objective so the grid lands the median on it; else it stands.
        val cfg = if (manualTargetMgdl != null) base.copy(objective = Objective.HitTargetBg(manualTargetMgdl)) else base
        val now = System.currentTimeMillis()
        val announced: List<CurveEvent> = if (announcedCarbG > 0.0) {
            val (k, theta, dur) = CurveEngine.Presets.carbGammaForGi(announcedGi)
            listOf(curveEngine.carbEvent(announcedCarbG, now, k, theta, dur, announcedGi))
        } else emptyList()
        // Biohacker lifts the §3.6-B degeneracy refusal too, so the advisor emits, not refuses.
        val result = runCatching { doseAdvisor.recommendBolus(now, announced, cfg, bypassDegeneracyGate = biohackerModeSnapshot) }
            .getOrElse {
                val why = it.message ?: it::class.simpleName.toString()
                AdviceResult.Refused(listOf(UiText.res(com.polyphemus.calc.R.string.calc_error, why)))
            }
        bolusAdvice.value = BolusAdviceUi.Ready(result, now, manualTargetMgdl)
    }

    fun clearBolusAdvice() { bolusAdvice.value = BolusAdviceUi.Idle }

    // Ephemeral, display-only: a distinct type, never fed to [doseAdvisor] or notifications.

    val rolledForecast = MutableStateFlow<RolledForecast?>(null)

    val rollComputing = MutableStateFlow(false)

    private var rollJob: Job? = null

    /** On fp32 CPU authority, never the GPU (~4.5x worse per forward). Failure yields a reason. */
    fun requestRollForDisplay(requestedHours: Double) {
        rollJob?.cancel()
        rollJob = appScope.launch {
            rollComputing.value = true
            try {
                val rf = runCatching {
                    rollingForecaster.rollForDisplay(System.currentTimeMillis(), requestedHours)
                }.getOrElse {
                    RolledForecast.missing(
                        requestedHours, 0,
                        UiText.res(com.polyphemus.calc.R.string.calc_roll_failed, it.message ?: it::class.simpleName.toString()),
                    )
                }
                rolledForecast.value = rf
            } finally {
                rollComputing.value = false
            }
        }
    }

    fun clearRoll() {
        rollJob?.cancel()
        rollComputing.value = false
        rolledForecast.value = null
    }

    // Isolated like the rolled forecast: [SensitivityEstimate] is a type nothing else accepts.

    /** Null when no model response was obtained; panels render "N/A" rather than hiding it. */
    val sensitivity = MutableStateFlow<SensitivityEstimate?>(null)

    private var sensitivityJob: Job? = null

    /** When a probe was last STARTED, whatever it returned. */
    private var lastProbeAtMs: Long? = null

    /** Re-probe past TTL_MS; drop past LAPSE_MS. Not tied to the inference cycle. */
    fun refreshSensitivityIfStale() {
        val now = System.currentTimeMillis()
        var held = sensitivity.value

        // Read from the controller, not the UI: `predictions` has no entry until it forecasts.
        val selectedModelId = runCatching { inferenceController.authorityModelInfo()?.id }.getOrNull()
        if (held != null && held.modelId != selectedModelId) {
            sensitivity.value = null
            lastProbeAtMs = null   // the clock belongs to the old model too
            held = null
        }

        // Age is absolute, not elapsed: a backwards clock correction must expire it, not freeze it.
        val age = held?.let { Math.abs(now - it.atMs) }
        if (age != null && age >= SENSITIVITY_LAPSE_MS) sensitivity.value = null

        // Warm-up publishes no forecast; drop what's held rather than just skip the re-probe.
        if (inferenceState.value.warmup != null) {
            sensitivity.value = null
            return
        }
        if (age != null && age < SENSITIVITY_TTL_MS) return
        // Rate-limit attempts, not successes: a withheld probe retries on the shorter interval.
        val sinceAttempt = lastProbeAtMs?.let { Math.abs(now - it) }
        if (sinceAttempt != null && sinceAttempt < (if (held != null) SENSITIVITY_TTL_MS else SENSITIVITY_RETRY_MS)) return
        if (sensitivityJob?.isActive == true) return
        lastProbeAtMs = now
        sensitivityJob = appScope.launch {
            val cfg = runCatching { settingsStore.currentCalcConfig() }.getOrDefault(CalcConfig())
            val pinned = runCatching { smoothingWindow() }.getOrNull()
            sensitivity.value = runCatching {
                sensitivityProbe.probe(System.currentTimeMillis(), cfg, pinned)
            }.getOrElse {
                Timber.tag("Sensitivity").w(it, "probe failed")
                null
            }
        }
    }

    /** Never actuates. A 0 U acceptance logs nothing, no handle (Undo on rowid 0 is unsafe). */
    suspend fun acceptAdvisedBolus(units: Double): LogHandle? =
        if (units.isFinite() && units > 0.0) logBolus(units) else null

    private suspend fun buildAnchorInfo(nowMs: Long): AnchorInfo? {
        val srcId = repository.authoritativeSourceId() ?: return null
        val recent = repository.recentReadings(srcId, 36) // ~3 h of 5-min grid context
        if (recent.isEmpty()) return null
        val lastMeasured = recent
            .filter { isRealMeasurement(it.provenance, it.flag) && it.bgMgdl != null }
            .maxByOrNull { it.tsMs }
        // `newest` is the newest row outright: filtered, warmup goes false on one measured row.
        val newest = recent.maxByOrNull { it.tsMs }!!
        // Fields are only the §3.6-F disclosure.
        val fabricated = recent.count {
            it.provenance == ReadingProvenance.INTERPOLATED || it.flag == ReadingFlag.WARMUP
        }
        return AnchorInfo(
            lastMeasuredTsMs = lastMeasured?.tsMs,
            anchorTsMs = newest.tsMs,
            currentBgMgdl = lastMeasured?.bgMgdl?.toDouble(),
            interpolatedFraction = fabricated.toDouble() / recent.size,
            warmup = newest.flag == ReadingFlag.WARMUP,
        )
    }

    private suspend fun buildIobSnapshot(nowMs: Long): IobSnapshot? = runCatching {
        IobSnapshot(
            iobU = channelBuilder.onBoard(nowMs, CurveKind.INSULIN),
            bolusIobU = channelBuilder.bolusOnBoard(nowMs),
            cobG = channelBuilder.onBoard(nowMs, CurveKind.CARB),
            lastLoggedDoseTsMs = repository.latestLoggedInsulinTs(),
        )
    }.getOrNull()

    /** Window an undo can still recall the Nightscout mirror; delays only the outbox row. */
    private suspend fun pushHoldMs(): Long =
        settingsStore.currentPushHoldMin().toLong() * 60_000L

    /** Repository grid-snaps `ts`, mints `client_id`; the mirror reads the persisted row. */
    suspend fun logCarb(grams: Double, gi: Double, note: String? = null, macros: MealMacros = MealMacros.NONE): LogHandle {
        val now = System.currentTimeMillis()
        val tz = tzOffsetMin(now)
        val (k, theta, dur) = CurveEngine.Presets.carbGammaForGi(gi)
        val meal = repository.logMeal(
            LoggedMealEntity(
                clientId = "", tsMs = now, grams = grams, gi = gi, k = k, theta = theta,
                durationMin = dur, customCurve = null, tzOffsetMin = tz,
                note = note?.trim()?.takeIf { it.isNotEmpty() }, updatedAt = now,
                proteinG = macros.proteinG, fatG = macros.fatG, kcal = macros.kcal,
            ),
        )
        mirrorToNightscout { nightscoutEnqueuer.enqueueMeal(meal, now, holdMs = pushHoldMs()) }
        reforecastAfterCurveWrite()
        return meal.handle(UiText.res(R.string.app_log_label_meal, fmtAmount(grams), fmtAmount(gi)))
    }

    /** Multi-food path: [MealsController] resolves the combined curve into `customCurve`. */
    suspend fun logBuilderMeal(components: List<MealComponent>): LogHandle {
        val now = System.currentTimeMillis()
        val meal = mealsController.logMeal(components)
        mirrorToNightscout { nightscoutEnqueuer.enqueueMeal(meal, now, holdMs = pushHoldMs()) }
        reforecastAfterCurveWrite()
        val foods = components.size
        return meal.handle(UiText.plural(R.plurals.app_log_label_builder, foods, fmtAmount(meal.grams), foods))
    }

    /** Insulins the Insulin screen writes; [insulinChoices] unions this with `insulin_type`. */
    suspend fun insulinPresetCatalog(): List<InsulinPresetSpec> = curveEngine.presetCatalog()

    /** Throws on an empty catalogue: a dose with invented PK is worse than no row at all. */
    private suspend fun resolvePreset(family: InsulinFamily, requestedLabel: String?): InsulinPresetSpec =
        resolveInsulinPreset(
            catalog = insulinPresetCatalog(),
            family = family,
            requested = requestedLabel,
            lastLogged = when (family) {
                InsulinFamily.RapidGamma -> settingsStore.lastRapidPreset()
                InsulinFamily.BasalBateman -> settingsStore.lastBasalPreset()
            },
        ) ?: refuse(R.string.app_log_no_preset, family.toString())

    private suspend fun resolveRapidPreset(label: String?) = resolvePreset(InsulinFamily.RapidGamma, label)

    private suspend fun resolveBasalPreset(label: String?) = resolvePreset(InsulinFamily.BasalBateman, label)

    /** Insulin a dose with no pick would carry: last dose of that kind, else catalogue head. */
    suspend fun resolvedRapidLabel(): String = resolveRapidPreset(null).label

    suspend fun resolvedBasalLabel(): String = resolveBasalPreset(null).label

    /** `units > 0.0` alone admits +Infinity, which settles as NaN, defeating the §3.6-C ceiling. */
    private fun requireLoggableDose(units: Double) {
        if (!(units.isFinite() && units > 0.0)) refuse(R.string.app_log_dose_units_invalid, units.toString())
    }

    /** Row carries the dose's gamma k/theta/DIA (§3.1); null label falls to last logged. */
    suspend fun logBolus(units: Double, presetLabel: String? = null): LogHandle {
        requireLoggableDose(units)
        val now = System.currentTimeMillis()
        val tz = tzOffsetMin(now)
        val rapid = resolveRapidPreset(presetLabel)
        val pk = curveEngine.bolusPk(units, rapid)
        val dose = repository.logLoggedDose(
            LoggedDoseEntity(
                clientId = "", tsMs = now, kind = DoseKind.BOLUS, units = units, durationMin = pk.durationMin,
                k = pk.k, theta = pk.theta, kaPerHour = null, kePerHour = null,
                tzOffsetMin = tz, note = rapid.label, updatedAt = now,
            ),
        )
        rememberLoggedPreset(rapid, presetLabel)
        mirrorToNightscout { nightscoutEnqueuer.enqueueDose(dose, now, holdMs = pushHoldMs()) }
        reforecastAfterCurveWrite()
        return dose.handle(UiText.res(R.string.app_log_label_bolus, fmtAmount(units), rapid.label))
    }

    /** Long-acting twin of [logBolus]: row carries the action window + ka/ke, Bateman reconstructs it. */
    suspend fun logBasal(units: Double, presetLabel: String? = null): LogHandle {
        requireLoggableDose(units)
        val now = System.currentTimeMillis()
        val tz = tzOffsetMin(now)
        val basal = resolveBasalPreset(presetLabel)
        val dose = repository.logLoggedDose(
            LoggedDoseEntity(
                clientId = "", tsMs = now, kind = DoseKind.BASAL, units = units, durationMin = basal.actionMin,
                k = null, theta = null, kaPerHour = basal.kaPerHour, kePerHour = basal.kePerHour,
                tzOffsetMin = tz, note = basal.label, updatedAt = now,
            ),
        )
        rememberLoggedPreset(basal, presetLabel)
        mirrorToNightscout { nightscoutEnqueuer.enqueueDose(dose, now, holdMs = pushHoldMs()) }
        reforecastAfterCurveWrite()
        return dose.handle(UiText.res(R.string.app_log_label_basal, fmtAmount(units), basal.label))
    }

    /** Stickiness, not a setting. Called after persisting, only when caller named a preset. */
    private suspend fun rememberLoggedPreset(spec: InsulinPresetSpec, requestedLabel: String?) {
        if (requestedLabel == null) return
        when (spec.family) {
            InsulinFamily.RapidGamma -> settingsStore.setLastRapidPreset(spec.label)
            InsulinFamily.BasalBateman -> settingsStore.setLastBasalPreset(spec.label)
        }
    }

    /** Dose against a picked insulin type; mirror built from the entity exactly as [logBolus]. */
    suspend fun logTypedDose(type: InsulinType, units: Double): LogHandle {
        requireLoggableDose(units)
        val now = System.currentTimeMillis()
        val dose = insulinController.logDose(type, units)
        mirrorToNightscout { nightscoutEnqueuer.enqueueDose(dose, now, holdMs = pushHoldMs()) }
        // Owed to the row, not the mirror: forecast reads `logged_dose`, never the queue.
        reforecastAfterCurveWrite()
        val label = if (type.kind == InsulinKind.BOLUS) R.string.app_log_label_bolus else R.string.app_log_label_basal
        return dose.handle(UiText.res(label, fmtAmount(units), type.name))
    }

    /** One transaction writes the tombstone and recalls a mirror still queued. */
    suspend fun undoLog(handle: LogHandle) {
        val now = System.currentTimeMillis()
        when (handle.kind) {
            LoggedEventKind.MEAL -> repository.tombstoneLoggedMeal(handle.rowId, now)
            LoggedEventKind.DOSE -> repository.tombstoneLoggedDose(handle.rowId, now)
        }
        reforecastAfterCurveWrite()
    }

    /** Gated and swallowing: nothing here may propagate into the receipt handed to the user. */
    private suspend fun mirrorToNightscout(enqueue: suspend () -> Long) {
        if (!repository.nightscoutBridgeEnabled) return
        runCatching { enqueue() }
            .onFailure { Timber.tag("Nightscout").w(it, "mirror enqueue failed") }
    }

    /** Only where the mirror can be recalled: `/api/v1` has no update, so resend double-counts. */
    private suspend fun remirrorEditedTreatment(clientId: String, enqueue: suspend () -> Long) {
        val withdrawn = runCatching { repository.withdrawEditedBridgedTreatment(clientId) }
            .onFailure { Timber.tag("Nightscout").w(it, "withdrawal of an edited mirror failed") }
            .getOrDefault(false)
        if (!repository.nightscoutBridgeEnabled) return
        if (!withdrawn) {
            Timber.tag("Nightscout").w("an edited event's mirror was not recallable; the host keeps what it has")
            return
        }
        runCatching { enqueue() }
            .onFailure { Timber.tag("Nightscout").w(it, "mirror re-enqueue failed") }
    }

    private fun LoggedMealEntity.handle(label: UiText) = LogHandle(
        kind = LoggedEventKind.MEAL,
        rowId = id,
        clientId = clientId,
        tsMs = tsMs,
        label = label,
    )

    private fun LoggedDoseEntity.handle(label: UiText) = LogHandle(
        kind = LoggedEventKind.DOSE,
        rowId = id,
        clientId = clientId,
        tsMs = tsMs,
        label = label,
    )

    /** Newest meals/doses interleaved. Reduced to [LogMarker] at the panel edge; no queue join. */
    val loggedEntries: Flow<List<LoggedEntry>> = loggedEntryFeed(LOG_FEED_LIMIT)

    fun loggedEntryFeed(limit: Int): Flow<List<LoggedEntry>> = combine(
        repository.observeRecentLoggedMeals(limit),
        repository.observeRecentLoggedDoses(limit),
        repository.observeRecentLoggedExercise(limit),
    ) { meals, doses, exercise ->
        val rows = meals.map { it.toLoggedEntry() } + doses.map { it.toLoggedEntry() } +
            exercise.map { it.toLoggedEntry() }
        rows
            // Totally ordered, not sorted: an unstable order reshuffles the list on any emission.
            .sortedWith(
                compareByDescending<LoggedEntry> { it.tsMs }
                    .thenBy { it.kind }
                    .thenByDescending { it.rowId },
            )
            .take(limit)
    }

    /** [loggedEntryFeed] over a fixed window instead of a row budget; oldest first. */
    fun loggedEntriesIn(fromMs: Long, toMs: Long): Flow<List<LoggedEntry>> = combine(
        repository.observeLoggedMealsInRange(fromMs, toMs),
        repository.observeLoggedDosesInRange(fromMs, toMs),
        repository.observeLoggedExerciseInRange(fromMs, toMs),
    ) { meals, doses, exercise ->
        (meals.map { it.toLoggedEntry() } + doses.map { it.toLoggedEntry() } + exercise.map { it.toLoggedEntry() })
            .sortedWith(compareBy<LoggedEntry> { it.tsMs }.thenBy { it.kind }.thenBy { it.rowId })
    }

    suspend fun deleteLoggedEntry(entry: LoggedEntry) {
        val now = System.currentTimeMillis()
        when (entry.kind) {
            CurveKind.CARB -> repository.tombstoneLoggedMeal(entry.rowId, now)
            CurveKind.INSULIN -> repository.tombstoneLoggedDose(entry.rowId, now)
            CurveKind.EXERCISE -> exerciseController.deleteLoggedExercise(entry.rowId)
        }
        reforecastAfterCurveWrite()
    }

    /** [source] replayed at [startMs]; its disposal lands in `sample.exercise`, no model input. */
    suspend fun replayExercise(source: ExerciseSession, startMs: Long) {
        exerciseController.replay(source, startMs) ?: return
        reforecastAfterCurveWrite()
    }

    /** Time only: §5 makes the magnitude a function of duration, and the duration is the bout's. */
    suspend fun shiftLoggedExercise(entry: LoggedEntry, tsMs: Long) {
        exerciseController.shiftLoggedExercise(entry.rowId, tsMs) ?: return
        reforecastAfterCurveWrite()
    }

    /** One entry point for every editing surface; a bout carries no amount of its own. */
    suspend fun applyLogEdit(entry: LoggedEntry, edit: LogEdit) {
        when (entry.kind) {
            CurveKind.CARB -> editLoggedMeal(entry, edit.amount, edit.gi, edit.note, edit.tsMs, edit.macros)
            CurveKind.INSULIN -> editLoggedDose(entry, edit.amount, edit.insulin, edit.tsMs)
            CurveKind.EXERCISE -> shiftLoggedExercise(entry, edit.tsMs)
        }
    }

    /** Keeps the row identity; re-mirrors only if the queued copy was still recallable. */
    suspend fun editLoggedMeal(
        entry: LoggedEntry,
        grams: Double,
        gi: Double?,
        note: String?,
        tsMs: Long,
        macros: MealMacros? = null,
    ) {
        val now = System.currentTimeMillis()
        val old = repository.loggedMealById(entry.rowId) ?: return
        val shape = gi?.let { GiToGamma.paramsForGi(it) }
        val edited = repository.editLoggedMeal(
            old.copy(
                tsMs = tsMs,
                grams = grams,
                gi = gi,
                k = shape?.k ?: old.k,
                theta = shape?.theta ?: old.theta,
                durationMin = shape?.durationMin ?: old.durationMin,
                note = note,
                proteinG = if (macros != null) macros.proteinG else old.proteinG,
                fatG = if (macros != null) macros.fatG else old.fatG,
                kcal = if (macros != null) macros.kcal else old.kcal,
            ),
            now,
        ) ?: return
        // Macros alone reach neither the bridge nor a forecast.
        if (edited.tsMs == old.tsMs && edited.grams == old.grams && edited.gi == old.gi && edited.note == old.note) return
        remirrorEditedTreatment(edited.clientId) {
            nightscoutEnqueuer.enqueueMeal(edited, now, holdMs = pushHoldMs())
        }
        reforecastAfterCurveWrite()
    }

    /** Twin of [editLoggedMeal]; a pick, or new units of a dose-scaled insulin, re-resolve PK. */
    suspend fun editLoggedDose(entry: LoggedEntry, units: Double, insulin: InsulinChoice?, tsMs: Long) {
        requireLoggableDose(units)
        val now = System.currentTimeMillis()
        val old = repository.loggedDoseById(entry.rowId) ?: return
        val choice = insulin ?: if (units == old.units) null else {
            doseScaledOwnChoice(insulinChoices.first(), entry.insulin, entry.detail)
        }
        val edited = when (choice) {
            is InsulinChoice.Preset -> repository.editLoggedDose(old.retypedTo(choice.spec, units, tsMs), now)
            else -> insulinController.editDose(old, (choice as? InsulinChoice.Type)?.type, units, tsMs, now)
        } ?: return
        remirrorEditedTreatment(edited.clientId) {
            nightscoutEnqueuer.enqueueDose(edited, now, holdMs = pushHoldMs())
        }
        reforecastAfterCurveWrite()
    }

    /** Every PK field set as [logBolus]/[logBasal] set it. */
    private suspend fun LoggedDoseEntity.retypedTo(
        spec: InsulinPresetSpec,
        units: Double,
        tsMs: Long,
    ): LoggedDoseEntity = when (spec.family) {
        InsulinFamily.RapidGamma -> {
            val pk = curveEngine.bolusPk(units, spec)
            copy(
                tsMs = tsMs, units = units, kind = DoseKind.BOLUS, durationMin = pk.durationMin,
                k = pk.k, theta = pk.theta, kaPerHour = null, kePerHour = null,
                customCurve = null, note = spec.label,
            )
        }
        InsulinFamily.BasalBateman -> copy(
            tsMs = tsMs, units = units, kind = DoseKind.BASAL, durationMin = spec.actionMin,
            k = null, theta = null, kaPerHour = spec.kaPerHour, kePerHour = spec.kePerHour,
            customCurve = null, note = spec.label,
        )
    }

    /** Minutes. */
    val pushHoldMin: Flow<Int> get() = settingsStore.pushHoldMin

    suspend fun setPushHoldMin(minutes: Int) = settingsStore.setPushHoldMin(minutes)

    private fun LoggedMealEntity.toLoggedEntry() = LoggedEntry(
        rowId = id,
        clientId = clientId,
        kind = CurveKind.CARB,
        insulin = null,
        tsMs = tsMs,
        tzOffsetMin = tzOffsetMin,
        amount = grams,
        // Both carried as stored: a builder meal has a combined curve, no single index.
        gi = gi,
        detail = note,
        updatedAtMs = updatedAt,
        mutatedAtMs = mutatedAtMs,
        macros = MealMacros(proteinG, fatG, kcal),
    )

    /** [LoggedEntry.amount] is minutes here, [LoggedEntry.detail] the bout kind. */
    private fun LoggedExerciseEntity.toLoggedEntry() = LoggedEntry(
        rowId = id,
        clientId = clientId,
        kind = CurveKind.EXERCISE,
        insulin = null,
        tsMs = tsMs,
        tzOffsetMin = tzOffsetMin,
        amount = durationMin,
        gi = null,
        detail = exerciseKindLabel(kind),
        updatedAtMs = updatedAt,
        mutatedAtMs = mutatedAtMs,
    )

    private fun LoggedDoseEntity.toLoggedEntry() = LoggedEntry(
        rowId = id,
        clientId = clientId,
        kind = CurveKind.INSULIN,
        insulin = if (kind == DoseKind.BOLUS) InsulinKind.BOLUS else InsulinKind.BASAL,
        tsMs = tsMs,
        tzOffsetMin = tzOffsetMin,
        amount = units,
        gi = null,
        // Insulin the writer persisted — the curve this row reconstructs through.
        detail = note,
        updatedAtMs = updatedAt,
        mutatedAtMs = mutatedAtMs,
    )

    /** Integral amounts read as "45", a half unit still as "4.5". */
    private fun fmtAmount(v: Double): String =
        if (v == Math.rint(v) && !v.isInfinite()) v.toLong().toString() else "%.1f".format(v)

    /** Mood rides the six-scalar `POST /v1/ingest`; there is no separate curve push. */
    suspend fun saveMood(mood: Int) {
        val now = System.currentTimeMillis()
        val tz = tzOffsetMin(now)
        val gridTs = snapToGrid(now)
        repository.recordMood(gridTs, tz, mood, now)
    }

    private fun tzOffsetMin(nowMs: Long): Int =
        java.time.ZoneId.systemDefault().rules.getOffset(java.time.Instant.ofEpochMilli(nowMs)).totalSeconds / 60

    private fun snapToGrid(ts: Long): Long = Math.floorDiv(ts + 150_000L, 300_000L) * 300_000L

    val authoritativeSource: Flow<CgmSourceDescriptor?> = repository.observeAuthoritativeSource()

    val allSources: Flow<List<CgmSourceDescriptor>> = repository.observeSources()

    /** Every sensor with a reading, hidden ones included, oldest first. */
    val backtestSensors: Flow<List<BacktestSensor>> =
        combine(allSources.distinctUntilChanged(), settingsStore.showSensorNames) { all, show -> all to show }
            .mapLatest { (all, show) ->
                all.mapNotNull { d ->
                    val extent = repository.readingExtent(d.id) ?: return@mapNotNull null
                    val label = if (show) d.displayName else d.ordinalLabel()
                    BacktestSensor(d.id.value, label, extent.newestMs)
                }
            }

    /** Null means "whichever is authoritative"; unpersisted, must not survive a restart. */
    private val viewedSourceId = MutableStateFlow<com.polyphemus.core.model.CgmSourceId?>(null)

    /** Viewed source when chosen and active, else authoritative; `active` self-corrects it. */
    val viewedSource: Flow<CgmSourceDescriptor?> =
        combine(viewedSourceId, authoritativeSource, repository.observeActiveSources()) { viewed, auth, active ->
            viewed?.let { id -> active.firstOrNull { it.id == id } } ?: auth
        }.distinctUntilChanged()

    /** The id, not the descriptor: a descriptor re-emits on any field, dissolving the chart. */
    val viewedSourceKey: Flow<String?> =
        viewedSource.map { it?.id?.value }.distinctUntilChanged()

    /** True while looking at a non-authoritative sensor: overlay/sweep/roll are withheld then. */
    val viewingNonAuthoritative: Flow<Boolean> =
        combine(viewedSource, authoritativeSource) { viewed, auth ->
            viewed != null && auth != null && viewed.id != auth.id
        }.distinctUntilChanged()

    /** What to call the viewed sensor with the name-privacy setting applied. */
    val viewedSourceLabel: Flow<String?> =
        combine(viewedSource, settingsStore.showSensorNames) { d, showNames ->
            d?.incidentalName(showNames)
        }.distinctUntilChanged()

    /** Its serial, same privacy setting; masked it is the ordinal digit, never the real one. */
    val viewedSourceSerial: Flow<String?> =
        combine(viewedSource, settingsStore.showSensorNames) { d, showNames ->
            d?.incidentalSerial(showNames)
        }.distinctUntilChanged()

    /** Its lifecycle state; Idle stands in before a source is adopted. */
    val viewedStatus: Flow<com.polyphemus.core.model.CgmSourceStatus> =
        viewedSource.flatMapLatest { d ->
            if (d == null) flowOf(com.polyphemus.core.model.CgmSourceStatus.Idle) else registry.statusOf(d.id)
        }.distinctUntilChanged()

    /** The same, for the believed sensor. */
    val authoritativeSourceLabel: Flow<String?> =
        combine(authoritativeSource, settingsStore.showSensorNames) { d, showNames ->
            d?.incidentalName(showNames)
        }.distinctUntilChanged()

    /** Step to the next active sensor, wrapping through the authoritative one. */
    fun cycleViewedSource() {
        val order = registry.sources.value.map { it.id }.filter { it in registry.activeIds.value }
        if (order.size < 2) {
            viewedSourceId.value = null
            return
        }
        val authoritativeId = registry.authoritative.value
        val current = viewedSourceId.value ?: authoritativeId
        val next = order[(order.indexOf(current) + 1).mod(order.size)]
        // Null rather than the id when the step lands back on the believed sensor.
        viewedSourceId.value = if (next == authoritativeId) null else next
    }

    /** How far back the BG panel has loaded. Moves backwards only; windowed to bound cost. */
    private val historyLoadedFromMs = MutableStateFlow(
        System.currentTimeMillis() - INITIAL_HISTORY_WINDOW_MS,
    )

    /** Clamped forward to now; monotone backwards so panning out and back does not re-query. */
    fun extendHistoryBackTo(fromMs: Long) {
        val target = fromMs.coerceAtMost(System.currentTimeMillis())
        historyLoadedFromMs.update { current -> if (target < current) target else current }
    }

    /** The viewed sensor's own readings; two sensors never share a trace. */
    val dashboardReadings: Flow<List<CgmReading>> =
        combine(viewedSource, historyLoadedFromMs) { d, from -> d to from }
            .flatMapLatest { (d, from) ->
                if (d == null) flowOf(emptyList())
                else repository.observeReadingsForSource(d.id, from, Long.MAX_VALUE)
            }

    /** Where the viewed sensor's record begins, or null while empty. One aggregate, not window. */
    val historyFloorMs: Flow<Long?> = viewedSource.flatMapLatest { d ->
        if (d == null) flowOf(null) else repository.observeOldestTsForSource(d.id)
    }

    /** Active source's trailing [SMOOTHING_PREVIEW_HOURS] of mg/dL, oldest to newest. */
    val smoothingPreviewMgdl: Flow<DoubleArray> = authoritativeSource.flatMapLatest { d ->
        if (d == null) flowOf(emptyList()) else {
            val from = System.currentTimeMillis() - SMOOTHING_PREVIEW_HOURS * 3_600_000L
            repository.observeReadings(d.id, from, Long.MAX_VALUE)
        }
    }.map { readings ->
        readings.asSequence()
            .filter { it.bgMgdl != null && it.flag != ReadingFlag.INVALID }
            .sortedBy { it.tsMs }
            .map { it.bgMgdl!!.toDouble() }
            .toList()
            .toDoubleArray()
    }

    /** Freehand annotation layer, read over the whole store: strokes are few and display-only. */
    val paintStrokes: Flow<List<PaintStroke>> = repository.observePaintStrokes(0L, Long.MAX_VALUE)

    /** Row id the store minted; the only write path the annotation layer has. */
    suspend fun addPaintStroke(stroke: PaintStroke): Long = repository.addPaintStroke(stroke)

    /** Whole strokes only — the eraser and undo never work in units of geometry. */
    suspend fun deletePaintStroke(id: Long) = repository.deletePaintStroke(id)

    val latestReading: Flow<CgmReading?> = authoritativeSource.flatMapLatest { d ->
        if (d == null) flowOf(null) else repository.observeLatestReading(d.id)
    }

    /** Two readings every glance surface needs, and [directionOf]'s arrow, as one value. */
    val glanceReadings: Flow<Pair<GlanceReadings, BgDirection?>> = authoritativeSource.flatMapLatest { d ->
        if (d == null) {
            flowOf(GlanceReadings.EMPTY to null)
        } else {
            combine(
                repository.observeLatestReading(d.id),
                repository.observeLastMeasuredReading(d.id),
                registry.telemetryOf(d.id),
            ) { latest, measured, sensor -> Triple(latest, measured, sensor) }
                .mapLatest { (latest, measured, sensor) ->
                    GlanceReadings.of(latest, measured) to
                        directionOf(latest, sensor) { repository.recentReadings(d.id, TREND_FIT_POINTS) }
                }
        }
    }

    /** Viewed source's newest reading, for the bottom chip; latestReading stays authoritative. */
    val viewedReading: Flow<CgmReading?> = viewedSource.flatMapLatest { d ->
        if (d == null) flowOf(null) else repository.observeLatestReading(d.id)
    }

    /** Viewed sensor's live link strength while its session is held; null with no session. */
    val viewedLinkRssi: Flow<Int?> = viewedSource.flatMapLatest { d ->
        if (d == null) flowOf(null) else registry.rssiOf(d.id)
    }

    /** Follows [viewedReading], so the arrow and the number beside it describe the same sensor. */
    val viewedDirection: Flow<BgDirection?> = viewedSource.flatMapLatest { d ->
        if (d == null) {
            flowOf(null)
        } else {
            combine(repository.observeLatestReading(d.id), registry.telemetryOf(d.id)) { latest, sensor ->
                latest to sensor
            }.mapLatest { (latest, sensor) ->
                directionOf(latest, sensor) { repository.recentReadings(d.id, TREND_FIT_POINTS) }
            }
        }
    }

    /** IOB/COB (§3.6-F), recomputed off-main on any trigger; mapLatest cancels an in-flight run. */
    val iobCob: StateFlow<IobCobReadout?> =
        merge(
            latestReading.map { },
            repository.observeSampleWrites().map { },
            repository.logEvents.map { },
        )
            .onStart { emit(Unit) }
            .mapLatest { runCatching { iobCobNow() }.getOrNull() }
            .stateIn(appScope, SharingStarted.WhileSubscribed(5_000), null)

    val serviceRunning = MutableStateFlow(false)

    /** Deterministic alarm picture (§3.6-A); cosmetic consumers never influence when it fires. */
    val alarmState = MutableStateFlow(AlarmState.CLEAR)

    /** Model-predictive urgent alert; gated, suppressed under a breach, cleared under biohacker. */
    val predictiveAlertRaised = MutableStateFlow(false)

    /** [fromMs] through the newest reading. One-shot, never subscribed. */
    suspend fun gameReadings(fromMs: Long): List<CgmReading> {
        val source = repository.observeAuthoritativeSource().first() ?: return emptyList()
        return repository.observeReadingsForSource(source.id, fromMs, Long.MAX_VALUE).first()
    }

    /** The bout's own sensor, not today's: a bout worn on a replaced sensor keeps its trace. */
    suspend fun sessionReadings(fromMs: Long, toMs: Long): List<CgmReading> {
        val source = repository.sourceWithMostReadingsIn(fromMs, toMs) ?: return emptyList()
        return repository.observeReadingsForSource(source, fromMs, toMs).first()
    }

    val graphSettings: GraphSettingsStore by lazy { GraphSettingsStore(repository) }

    /** Eager: a minigame keys its scene on this, and a first emission after mount reloads it. */
    val gameProps: StateFlow<GamePropDensity> =
        settingsStore.gameProps.stateIn(appScope, SharingStarted.Eagerly, GamePropDensity.Sparse)

    val gameBests: StateFlow<GameBests> =
        combine(repository.observeKv(KV_GAME_DRIVE_BEST), repository.observeKv(KV_GAME_GOLF_BEST)) { drive, golf ->
            GameBests(drive?.toIntOrNull() ?: 0, golf?.toIntOrNull())
        }.stateIn(appScope, SharingStarted.Eagerly, GameBests())

    private val gameBestLock = Mutex()

    /** Kept only when it beats the stored one; read back under the lock, not off the flow. */
    fun recordDriveRun(perKm: Int) {
        if (perKm <= 0) return
        appScope.launch {
            gameBestLock.withLock {
                val best = repository.getKv(KV_GAME_DRIVE_BEST)?.toIntOrNull() ?: 0
                if (perKm > best) repository.putKv(KV_GAME_DRIVE_BEST, perKm.toString(), System.currentTimeMillis())
            }
        }
    }

    fun recordGolfRound(vsPar: Int) {
        appScope.launch {
            gameBestLock.withLock {
                val best = repository.getKv(KV_GAME_GOLF_BEST)?.toIntOrNull()
                if (best == null || vsPar < best) {
                    repository.putKv(KV_GAME_GOLF_BEST, vsPar.toString(), System.currentTimeMillis())
                }
            }
        }
    }

    fun clearGameBests() {
        appScope.launch {
            gameBestLock.withLock { repository.deleteKv(listOf(KV_GAME_DRIVE_BEST, KV_GAME_GOLF_BEST)) }
        }
    }

    val graphRange: Flow<BgRange> get() = graphSettings.range
    val graphWindowHours: Flow<Int> get() = graphSettings.windowHours

    suspend fun setGraphWindowHours(hours: Int) = graphSettings.setWindowHours(hours)

    suspend fun setGraphRange(minMgdl: Int, maxMgdl: Int) = graphSettings.setRange(minMgdl, maxMgdl)

    /** So the lights age without a new emission. 15 s is ample for a 5-min data cadence. */
    private val reachabilityTicker: Flow<Long> = flow {
        while (true) { emit(System.currentTimeMillis()); delay(15_000L) }
    }

    /** Neutral-typed so `:feature:dashboard` never sees `:link`. */
    val bgReachability: Flow<BgReachability> by lazy {
        combine(latestReading, linkSecurity, reachabilityTicker) { latest, link, now ->
            BgReachability(
                cgm = cgmLight(latest, now),
                link = linkLight(link.phase),
            )
        }
    }

    /** Per-channel "last activity" tokens: a change fires a flash; the value itself is opaque. */
    val bgPulses: Flow<BgPulses> by lazy {
        combine(latestReading, linkSecurity) { latest, link ->
            BgPulses(
                cgm = latest?.tsMs ?: 0L,
                link = link.lastPushMs ?: 0L,
            )
        }
    }

    /** Sensor's own start plus the wear it states or is rated for. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val sensorExpiryMs: Flow<Long?> by lazy {
        latestReading.flatMapLatest { latest ->
            if (latest == null) return@flatMapLatest flowOf(null)
            combine(
                registry.sensorStartMsOf(latest.sourceId),
                registry.lifetimeMinOf(latest.sourceId),
            ) { heldStartMs, lifeMin ->
                val startMs = sensorStartMs(latest, heldStartMs) ?: return@combine null
                lifeMin?.let { startMs + it.toLong() * 60_000L }
            }
        }
    }

    /** When the active sensor's warm-up ends, or null. Anchor is `rxWallMs`, not the grid stamp. */
    val sensorWarmupEndMs: Flow<Long?> by lazy {
        combine(latestReading, authoritativeSource) { latest, active ->
            if (latest == null || latest.flag != ReadingFlag.WARMUP) return@combine null
            val mfs = latest.minFromStart ?: return@combine null
            val window = active?.warmupWindowMin ?: return@combine null
            latest.rxWallMs - mfs.toLong() * 60_000L + window.toLong() * 60_000L
        }
    }

    /** ReachLight holds a String; resolved per emission, so a locale switch takes the next tick. */
    private fun light(health: LinkHealth, id: Int, vararg args: Any) =
        ReachLight(health, appContext.localized().getString(id, *args))

    private fun cgmLight(latest: CgmReading?, nowMs: Long): ReachLight {
        if (latest == null) return light(LinkHealth.DOWN, R.string.app_reach_cgm_none)
        val ageMin = ((nowMs - latest.tsMs) / 60_000L).toInt()
        val measured = latest.provenance == ReadingProvenance.MEASURED && latest.flag != ReadingFlag.WARMUP
        return when {
            ageMin <= 7 && measured -> light(LinkHealth.OK, R.string.app_reach_cgm_receiving, ageMin)
            ageMin <= alarmConfig.lossMin -> light(LinkHealth.DEGRADED, R.string.app_reach_cgm_aging, ageMin)
            else -> light(LinkHealth.DOWN, R.string.app_reach_cgm_lost, ageMin)
        }
    }

    private fun linkLight(phase: LinkPhase): ReachLight = when (phase) {
        LinkPhase.UNPAIRED -> light(LinkHealth.OFF, R.string.app_reach_link_unpaired)
        LinkPhase.LIVE -> light(LinkHealth.OK, R.string.app_reach_link_live)
        LinkPhase.SUSPENDED_LOW_POWER -> light(LinkHealth.DEGRADED, R.string.app_reach_link_low_power)
        LinkPhase.ERROR -> light(LinkHealth.DOWN, R.string.app_reach_link_error)
        else -> light(LinkHealth.DEGRADED, R.string.app_reach_link_connecting, phase.name.lowercase().replace('_', ' '))
    }

    val statsRepository: StatsRepository by lazy { StatsRepository(repository, nativeCore, dispatchers) }

    private val statsSource by lazy { AppStatsSource(statsRepository, nativeCore) }

    /** App-lifetime, so the window and composite survive Activity churn. */
    val statsViewModel: StatsViewModel by lazy { StatsViewModel(statsSource, appScope) }

    fun setUnitSpace(space: com.polyphemus.core.model.UnitSpace) {
        appScope.launch { statsRepository.setUnitSpace(space) }
    }

    // ESP32-C3 accessory as a clean removable seam: deleting this block excises the whole feature.

    /** Reads its knobs fresh per call. */
    private val lowPower: AndroidLowPowerProvider by lazy {
        AndroidLowPowerProvider(
            context = appContext,
            enabled = { settingsStore.currentLowPowerEnabled() },
            thresholdPercent = { settingsStore.currentLowPowerPercent() },
            useOsSaver = { settingsStore.currentLowPowerUseOsSaver() },
        )
    }

    /** Polled off-main every 30 s. A read failure fails OPEN (not low-power). */
    val lowPowerActive: Flow<Boolean> = flow {
        while (true) {
            emit(withContext(dispatchers.io) { runCatching { lowPower.isLowPower() }.getOrDefault(false) })
            delay(30_000)
        }
    }

    private val linkScanner by lazy { LinkScanner(appContext) }

    val linkHub: LinkHub by lazy {
        LinkHub(
            centralProvider = { AndroidLinkCentral(appContext, dispatchers, linkScanner) },
            sessionFactory = UniffiLinkSessionFactory(),
            stores = RoomLinkStores(repository, appContext),
            codec = UniffiLinkCodec(),
            glanceSource = AppLinkGlanceSource(
                repository = repository,
                inferenceState = inferenceState,
                // Read live each glance, so a Settings threshold edit reaches the link.
                thresholdsProvider = { alarmConfig.thresholds },
                edgesProvider = { alarmFanEdges },
                lossMinProvider = { alarmConfig.lossMin },
                sensorTelemetry = { registry.telemetryOf(it).first() },
                resolveText = { it.resolve(appContext) },
            ),
            extendedSource = AppLinkExtendedSource(
                repository = repository,
                inferenceState = inferenceState,
                calibratedBands = { p ->
                    calibratedBands(
                        repository.observeBandCalibrations().first(),
                        p.modelId, p.bandsMgdl, p.horizonSteps, p.nQuantiles,
                    )
                },
                stats = statsRepository,
                display = ::linkDisplay,
            ),
            lowPower = lowPower,
            dispatchers = dispatchers,
            config = LinkConfig(enabled = true, autoConnect = true),
        )
    }

    /** SPEC/link.md §5.7: the theme, thresholds and graph frame the phone itself draws with. */
    private suspend fun linkDisplay(): LinkDisplay {
        val p = com.polyphemus.core.design.resolvePalette(settingsStore.currentThemeId())
        val t = alarmConfig.thresholds
        val range = graphSettings.currentRange()
        return LinkDisplay(
            dark = p.dark,
            palette = LinkPalette(
                background = p.background.toArgb(),
                surface = p.surface.toArgb(),
                surfaceVariant = p.surfaceVariant.toArgb(),
                primary = p.primary.toArgb(),
                onPrimary = p.onPrimary.toArgb(),
                secondary = p.secondary.toArgb(),
                onSecondary = p.onSecondary.toArgb(),
                ink = p.ink.toArgb(),
                inkMuted = p.inkMuted.toArgb(),
                grid = p.grid.toArgb(),
                urgentLow = p.urgentLow.toArgb(),
                low = p.low.toArgb(),
                inRange = p.inRange.toArgb(),
                high = p.high.toArgb(),
                urgentHigh = p.urgentHigh.toArgb(),
            ),
            thresholds = intArrayOf(t.urgentLowMgdl, t.lowMgdl, t.highMgdl, t.urgentHighMgdl),
            rangeMin = range.minMgdl,
            rangeMax = range.maxMgdl,
            windowH = graphSettings.currentWindowHours(),
            staleMin = AppLinkGlanceSource.STALE_MIN,
            lossMin = alarmConfig.lossMin,
            name = p.displayName,
        )
    }

    /** Pushes the display on any change it carries, and the forecast on each inference cycle. */
    fun startLinkFeeds(scope: CoroutineScope) {
        scope.launch(dispatchers.default) {
            combine(
                settingsStore.themeId,
                alarmConfigFlow,
                graphSettings.range,
                graphSettings.windowHours,
            ) { a, b, c, d -> listOf(a, b, c, d) }
                .distinctUntilChanged()
                .drop(1)
                .collect { runCatching { linkHub.pushDisplay(System.currentTimeMillis()) } }
        }
        scope.launch(dispatchers.default) {
            inferenceState.map { it.lastCycleTsMs }
                .distinctUntilChanged()
                .drop(1)
                .collect { runCatching { linkHub.pushForecast(System.currentTimeMillis()) } }
        }
    }

    /** The best-connected pairing, for the dashboard light. */
    val linkSecurity: StateFlow<LinkSecurityState> get() = linkHub.summary
    val linkDevices: StateFlow<List<LinkSecurityState>> get() = linkHub.devices
    val linkPairing: StateFlow<LinkSecurityState?> get() = linkHub.pairing

    fun pairLink() = linkHub.beginPairing()
    fun cancelLinkPairing() = linkHub.cancelPairing()
    /** Null [id] confirms the pairing in progress; otherwise that pairing's rotation. */
    fun confirmLinkSas(id: String?) = linkHub.confirmSas(id)
    fun rotateLinkKeys(id: String?) = linkHub.rotate(id)
    fun unpairLink(id: String?) = linkHub.unpair(id)

    /** One sensor's live read-outs, folded (combine's arity is 5; panel draws N sensors). */
    private fun cgmSensorLive(
        descriptor: CgmSourceDescriptor,
        recoverable: Set<com.polyphemus.core.model.CgmSourceId>,
    ): Flow<com.polyphemus.feature.cgm.CgmSensorLive> {
        val id = descriptor.id
        val facts = registry.factsFor(descriptor.vendorId)
        // The typed combine tops out at five flows; the head is folded first.
        val head = combine(
            registry.statusOf(id),
            registry.rssiOf(id),
            registry.telemetryOf(id),
            registry.bindableOf(id),
            registry.sensorStartMsOf(id),
        ) { status, rssi, telemetry, bindable, startMs ->
            CgmSensorHead(
                status = status,
                rssiDbm = rssi,
                telemetry = telemetry,
                bindable = bindable,
                sensorStartMs = startMs,
            )
        }
        val history = combine(
            registry.backfillInFlightOf(id),
            registry.historyExhaustedOf(id),
        ) { inFlight, exhausted -> inFlight to exhausted }
        return combine(
            head,
            history,
            registry.failureOf(id),
            // This sensor's own newest reading, not the believed sensor's.
            repository.observeLatestReading(id),
            registry.lifetimeMinOf(id),
        ) { h, (backfilling, exhausted), failure, latest, lifetimeMin ->
            com.polyphemus.feature.cgm.CgmSensorLive(
                status = h.status,
                // Polled link RSSI; null while no session is held, unlike a reading's own RSSI.
                rssiDbm = h.rssiDbm,
                telemetry = h.telemetry,
                bindable = h.bindable,
                sensorAgeMin = latest?.let { sensorAgeMin(it, h.sensorStartMs) },
                readingTsMs = latest?.tsMs,
                lifetimeMin = lifetimeMin,
                ratedCycleDays = facts.ratedCycleDays,
                supportsActivate = facts.supportsActivate,
                supportsHistory = facts.supportsHistory,
                backfillInFlight = backfilling,
                historyExhausted = exhausted,
                failureNote = failure?.resolve(appContext),
                supportsHistoryRepair = facts.supportsHistoryRepair,
                supportsProvision = facts.supportsProvision,
                supportsFrameCrypto = facts.supportsFrameCrypto,
                keyRecoverable = descriptor.id in recoverable,
            )
        }
    }

    /** Every sensor's live read-outs, keyed by id. Rebuilt only when the sensor set changes. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val cgmSensorsLive: Flow<Map<String, com.polyphemus.feature.cgm.CgmSensorLive>> by lazy {
        combine(
            registry.sources
                .map { list -> list.filterNot { it.hidden } }
                .distinctUntilChangedBy { list -> list.map { it.id.value } },
            registry.recoverable,
        ) { list, recoverable -> list to recoverable }
            .flatMapLatest { (list, recoverable) ->
                if (list.isEmpty()) {
                    flowOf(emptyMap())
                } else {
                    combine(list.map { d -> cgmSensorLive(d, recoverable).map { d.id.value to it } }) { it.toMap() }
                }
            }
    }

    val cgmPanel: StateFlow<com.polyphemus.feature.cgm.CgmPanelState> by lazy {
        combine(
            combine(
                registry.sources, registry.authoritative, registry.activeIds, registry.admittedIds,
            ) { sources, authoritativeId, activeIds, admittedIds ->
                CgmRaw(sources, authoritativeId, activeIds, admittedIds)
            },
            cgmSensorsLive,
            registry.scanning,
            registry.unidentified,
        ) { raw, live, scanning, unidentified ->
            com.polyphemus.feature.cgm.cgmPanelState(
                sources = raw.sources,
                authoritativeId = raw.authoritativeId?.value,
                activeIds = raw.activeIds.mapTo(HashSet()) { it.value },
                admittedIds = raw.admittedIds.mapTo(HashSet()) { it.value },
                live = live,
                maxSessions = ConnectedCgmRegistry.MAX_CONCURRENT_SESSIONS,
                scanning = scanning,
                unidentified = unidentified.count,
                unidentifiedRssiDbm = unidentified.bestRssiDbm,
            )
        }.stateIn(appScope, SharingStarted.WhileSubscribed(5_000), com.polyphemus.feature.cgm.CgmPanelState())
    }

    /** Authoritative sensor changed: drop the forecast fit to the outgoing sensor's history. */
    fun invalidateInferenceOnSourceChange() = inferenceController.onCgmSourceChanged()

    fun makeAuthoritativeCgm(id: String) =
        registry.setAuthoritative(com.polyphemus.core.model.CgmSourceId(id))

    /** Additive — nothing else stops. */
    fun activateCgm(id: String) = registry.activate(com.polyphemus.core.model.CgmSourceId(id))

    /** Refused for the authoritative one. */
    fun deactivateCgm(id: String) = registry.deactivate(com.polyphemus.core.model.CgmSourceId(id))

    /** A display flag: the source stays on record, so its readings stay in the panel's history. */
    fun hideCgm(id: String) {
        val source = com.polyphemus.core.model.CgmSourceId(id)
        // The registry refuses to hide the authoritative sensor; its pin stays with it.
        if (registry.authoritative.value == source) return
        registry.hide(source)
        appScope.launch { repository.clearSensorPlacement(id) }
    }

    /** Force this family's fresh-sensor activation on one sensor's session, chosen by the user. */
    fun activateCgmSensor(id: String) = registry.activateSensor(com.polyphemus.core.model.CgmSourceId(id))

    /** Claim an unclaimed sensor, irreversibly: the frames it writes cannot be undone. */
    fun bindCgmSensor(id: String) = registry.bindSensor(com.polyphemus.core.model.CgmSourceId(id))

    /** One NFC tap: patch-info → activate/switch → state saved, sighting becomes adoptable. */
    suspend fun provisionLibre3Sensor(
        accountId: String,
        region: com.polyphemus.cgm.Libre3Region,
        link: com.polyphemus.cgm.Libre3NfcProvision.NfcVLink,
    ): com.polyphemus.cgm.Libre3NfcProvision.Outcome {
        val outcome = com.polyphemus.cgm.Libre3NfcProvision(
            link = link,
            native = com.polyphemus.cgm.UniffiLibre3Native(),
            nowMs = System::currentTimeMillis,
        ).provision(accountId, region)
        if (outcome is com.polyphemus.cgm.Libre3NfcProvision.Outcome.Provisioned) {
            val address = outcome.state.bleAddress
            // The sensor already changed; a Stop now must not drop its only PIN.
            withContext(kotlinx.coroutines.NonCancellable) {
                cgmRepository.saveSensorSecret(
                    com.polyphemus.cgm.libre3SourceId(address),
                    outcome.state.encode(),
                )
                registry.rescanNow()
            }
        }
        return outcome
    }

    suspend fun libre3AccountPrefs(): Pair<String?, String?> =
        repository.getKv(KEY_LIBRE3_ACCOUNT) to repository.getKv(KEY_LIBRE3_REGION)

    suspend fun setLibre3AccountPrefs(accountId: String, region: String) {
        val now = System.currentTimeMillis()
        repository.putKv(KEY_LIBRE3_ACCOUNT, accountId, now)
        repository.putKv(KEY_LIBRE3_REGION, region, now)
    }

    fun rescanCgm() = registry.rescanNow()

    fun reconnectCgm(id: String) = registry.reconnect(com.polyphemus.core.model.CgmSourceId(id))

    fun fetchCgmHistory(id: String) = registry.fetchHistory(com.polyphemus.core.model.CgmSourceId(id))

    fun recoverCgmKey(id: String) = registry.recoverKey(com.polyphemus.core.model.CgmSourceId(id))

    /** Console only; null while no Libre 3 data plane is open for [id]. */
    fun libre3DataPlane(id: String): com.polyphemus.cgm.Libre3DataPlaneHandle? =
        (registry.sessionOf(com.polyphemus.core.model.CgmSourceId(id)) as? com.polyphemus.cgm.Libre3ConnectedSource)?.dataPlane

    /** DESTRUCTIVE: drops the sensor's readings and re-dates its wear. */
    fun repairCgmHistory(id: String) = registry.repairHistory(com.polyphemus.core.model.CgmSourceId(id))

    fun cgmLog(id: String): Flow<List<com.polyphemus.core.model.CgmLogEntry>> =
        cgmLogs.follow(com.polyphemus.core.model.CgmSourceId(id))

    fun echoCgmConsole(id: String, line: String) =
        cgmLogs.of(com.polyphemus.core.model.CgmSourceId(id)).i("CgmConsole", line)

    suspend fun cgmReadingStats(id: String): com.polyphemus.feature.cgm.CgmReadingStats {
        val sourceId = com.polyphemus.core.model.CgmSourceId(id)
        val counts = repository.readingCounts(sourceId)
        val extent = repository.readingExtent(sourceId)
        return com.polyphemus.feature.cgm.CgmReadingStats(counts.total, counts.measured, extent?.oldestMs, extent?.newestMs)
    }

    /** Newest first. */
    suspend fun recentCgmReadings(id: String, n: Int): List<com.polyphemus.core.model.CgmReading> =
        repository.recentReadings(com.polyphemus.core.model.CgmSourceId(id), n)

    /** Any sensor's window, unlike [setSensorWarmupMin]; the registry clamps it. */
    fun setCgmWarmupMin(id: String, minutes: Int) =
        registry.setWarmupWindowMin(com.polyphemus.core.model.CgmSourceId(id), minutes)

    /** One line per entry, nothing folded; false when the file could not be written. */
    suspend fun exportCgmLog(id: String, name: String, uri: android.net.Uri): Boolean = withContext(dispatchers.io) {
        val entries = cgmLogs.snapshot(com.polyphemus.core.model.CgmSourceId(id))
        runCatching {
            val out = appContext.contentResolver.openOutputStream(uri, "wt") ?: error("no stream for $uri")
            out.bufferedWriter().use { w ->
                com.polyphemus.feature.cgm.writeCgmLogExport(
                    out = w,
                    name = name,
                    id = id,
                    entries = entries,
                    zone = java.time.ZoneId.systemDefault(),
                    nowMs = System.currentTimeMillis(),
                )
            }
        }.onFailure { Timber.w(it, "CGM log export failed") }.isSuccess
    }

    /** Active source's sensor warm-up window, minutes — nothing to do with [setWarmupHours]. */
    suspend fun setSensorWarmupMin(minutes: Int) {
        val id = repository.authoritativeSourceId() ?: return
        registry.setWarmupWindowMin(id, minutes)
    }

    /** Suspends in low-power mode. */
    suspend fun pushToLink(nowMs: Long) = linkHub.tick(nowMs)

    companion object {
        private const val CT5_IMPORT_FILE = "cgm_import.json"

        /** Hysteresis: resumes at `thresholdC - this`, so a hovering reading cannot flap it. */
        const val THERMAL_RESUME_MARGIN_C = 2.0

        /** The mixed-meal default the bolus advisor also falls back to. */
        const val PROBE_GI = 55.0

        /** How long a probed ISF/ICR estimate stands before a displaying panel re-probes. */
        const val SENSITIVITY_TTL_MS = 30 * 60_000L

        /** A probe that withheld a figure waits this long — one inference cycle. */
        const val SENSITIVITY_RETRY_MS = 5 * 60_000L

        /** Past this the figures describe a context that is no longer the patient's. */
        const val SENSITIVITY_LAPSE_MS = 2 * 60 * 60_000L
    }
}
