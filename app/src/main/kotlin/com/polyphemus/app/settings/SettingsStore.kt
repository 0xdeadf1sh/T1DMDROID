package com.polyphemus.app.settings

import com.polyphemus.alerts.AlarmConfig
import com.polyphemus.analyze.AnalyzeKeys
import com.polyphemus.alerts.AlarmSeverity
import com.polyphemus.alerts.VibrationPreset
import com.polyphemus.app.BiohackerFlavor
import com.polyphemus.app.R
import com.polyphemus.app.refuse
import com.polyphemus.calc.Asymmetry
import com.polyphemus.calc.CalcConfig
import com.polyphemus.calc.GridSpec
import com.polyphemus.calc.Objective
import com.polyphemus.calc.RailToggles
import com.polyphemus.calc.TargetRange as CalcTargetRange
import com.polyphemus.core.design.HapticStrength
import com.polyphemus.core.design.normalizeThemeId
import com.polyphemus.core.i18n.AppLanguage
import com.polyphemus.core.model.AlertThresholds
import com.polyphemus.core.model.GamePropDensity
import com.polyphemus.core.model.Trackers
import com.polyphemus.data.PolyphemusRepository
import com.polyphemus.data.curve.ExerciseDisposal
import com.polyphemus.feature.cgm.CGM_LOG_FONT_SP_DEFAULT
import com.polyphemus.feature.cgm.clampCgmLogFontSp
import com.polyphemus.inference.InferenceControllerDefaults
import com.polyphemus.sync.nightscout.NightscoutKeys
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.json.JSONObject

class BackupRunOk(val atMs: Long, val bytes: Long, val rows: Int)

/** Kept beside [BackupRunOk] rather than replacing it: a stopped destination stays visible. */
class BackupRunError(val atMs: Long, val message: String)

/** kv-backed config surface. Thresholds UNBOUNDED, floored non-negative, never clinical-capped. */
class SettingsStore(
    private val repository: PolyphemusRepository,
    private val clock: () -> Long = System::currentTimeMillis,
    /** The language lives with the framework, not in kv; export reads it, import applies it. */
    private val chosenLanguage: () -> String? = { null },
    private val applyLanguage: (AppLanguage) -> Unit = {},
) {
    private fun intFlow(key: String, default: Int): Flow<Int> =
        repository.observeKv(key).map { it?.toIntOrNull() ?: default }

    private fun doubleFlow(key: String, default: Double): Flow<Double> =
        repository.observeKv(key).map { it?.toDoubleOrNull() ?: default }

    private fun boolFlow(key: String, default: Boolean): Flow<Boolean> =
        repository.observeKv(key).map { it?.let { s -> s == "1" || s == "true" } ?: default }

    private suspend fun getInt(key: String, default: Int): Int =
        repository.getKv(key)?.toIntOrNull() ?: default

    private suspend fun getDouble(key: String, default: Double): Double =
        repository.getKv(key)?.toDoubleOrNull() ?: default

    private suspend fun getBool(key: String, default: Boolean): Boolean =
        repository.getKv(key)?.let { it == "1" || it == "true" } ?: default

    private suspend fun put(key: String, value: String) = repository.putKv(key, value, clock())

    // §3.6-A. Unbounded, floored at 0. Ordering is NOT enforced; the Settings screen warns instead.

    val alarmUrgentLow: Flow<Int> = intFlow(K_ALARM_URGENT_LOW, DEF.thresholds.urgentLowMgdl)
    val alarmLow: Flow<Int> = intFlow(K_ALARM_LOW, DEF.thresholds.lowMgdl)
    val alarmHigh: Flow<Int> = intFlow(K_ALARM_HIGH, DEF.thresholds.highMgdl)
    val alarmUrgentHigh: Flow<Int> = intFlow(K_ALARM_URGENT_HIGH, DEF.thresholds.urgentHighMgdl)

    suspend fun setAlarmThresholds(urgentLow: Int, low: Int, high: Int, urgentHigh: Int) {
        put(K_ALARM_URGENT_LOW, urgentLow.coerceAtLeast(0).toString())
        put(K_ALARM_LOW, low.coerceAtLeast(0).toString())
        put(K_ALARM_HIGH, high.coerceAtLeast(0).toString())
        put(K_ALARM_URGENT_HIGH, urgentHigh.coerceAtLeast(0).toString())
    }

    val lossMin: Flow<Int> = intFlow(K_LOSS_MIN, DEF.lossMin)
    val lossEscalatedMin: Flow<Int> = intFlow(K_LOSS_ESCALATED_MIN, DEF.lossEscalatedMin)
    val repeatCadenceMin: Flow<Int> = intFlow(K_REPEAT_CADENCE, DEF.repeatCadenceMin)
    val minActuationMin: Flow<Int> = intFlow(K_MIN_ACTUATION, DEF.minActuationIntervalMin)

    /** §3.6 C1: a snooze is time-bounded. Floored at 1 minute. */
    val snoozeMin: Flow<Int> = intFlow(K_SNOOZE_MIN, DEFAULT_SNOOZE_MIN)

    suspend fun setLossWindows(lossMin: Int, lossEscalatedMin: Int) {
        put(K_LOSS_MIN, lossMin.coerceAtLeast(1).toString())
        put(K_LOSS_ESCALATED_MIN, lossEscalatedMin.coerceAtLeast(1).toString())
    }

    suspend fun setRepeatCadence(min: Int) = put(K_REPEAT_CADENCE, min.coerceAtLeast(1).toString())
    suspend fun setMinActuationMin(min: Int) = put(K_MIN_ACTUATION, min.coerceAtLeast(0).toString())
    suspend fun currentSnoozeMin(): Int = decodeSnoozeMin(repository.getKv(K_SNOOZE_MIN))
    suspend fun setSnoozeMin(min: Int) = put(K_SNOOZE_MIN, encodeSnoozeMin(min))

    // RSSI (dBm) below which the link is weak, sustained; distinct from age-based loss-of-signal.
    val weakSignalEnabled: Flow<Boolean> = boolFlow(K_WEAK_SIGNAL_ON, DEF.weakSignalEnabled)
    val weakSignalDbm: Flow<Int> = intFlow(K_WEAK_SIGNAL_DBM, DEF.weakSignalDbm)
    val weakSignalSustainMin: Flow<Int> = intFlow(K_WEAK_SIGNAL_SUSTAIN, DEF.weakSignalSustainMin)

    suspend fun setWeakSignal(enabled: Boolean, dbm: Int, sustainMin: Int) {
        put(K_WEAK_SIGNAL_ON, if (enabled) "1" else "0")
        put(K_WEAK_SIGNAL_DBM, dbm.toString())
        put(K_WEAK_SIGNAL_SUSTAIN, sustainMin.coerceAtLeast(0).toString())
    }

    suspend fun currentAlarmConfig(): AlarmConfig = AlarmConfig(
        thresholds = AlertThresholds(
            urgentLowMgdl = getInt(K_ALARM_URGENT_LOW, DEF.thresholds.urgentLowMgdl),
            lowMgdl = getInt(K_ALARM_LOW, DEF.thresholds.lowMgdl),
            highMgdl = getInt(K_ALARM_HIGH, DEF.thresholds.highMgdl),
            urgentHighMgdl = getInt(K_ALARM_URGENT_HIGH, DEF.thresholds.urgentHighMgdl),
        ),
        lossMin = getInt(K_LOSS_MIN, DEF.lossMin),
        lossEscalatedMin = getInt(K_LOSS_ESCALATED_MIN, DEF.lossEscalatedMin),
        repeatCadenceMin = getInt(K_REPEAT_CADENCE, DEF.repeatCadenceMin),
        minActuationIntervalMin = getInt(K_MIN_ACTUATION, DEF.minActuationIntervalMin),
        overTempEnabled = getBool(K_OVERTEMP_ENABLED, DEFAULT_OVERTEMP_ENABLED),
        overTempAlertC = getDouble(K_OVERTEMP_ALERT_C, DEFAULT_OVERTEMP_ALERT_C),
        overTempClearC = getDouble(K_OVERTEMP_CLEAR_C, DEFAULT_OVERTEMP_CLEAR_C),
        overTempSeverity = if (getBool(K_OVERTEMP_CRITICAL, DEFAULT_OVERTEMP_CRITICAL))
            AlarmSeverity.CRITICAL else AlarmSeverity.WARNING,
        weakSignalEnabled = getBool(K_WEAK_SIGNAL_ON, DEF.weakSignalEnabled),
        weakSignalDbm = getInt(K_WEAK_SIGNAL_DBM, DEF.weakSignalDbm),
        weakSignalSustainMin = getInt(K_WEAK_SIGNAL_SUSTAIN, DEF.weakSignalSustainMin),
    )

    val warningVibration: Flow<String> = repository.observeKv(K_VIB_WARN).map { it ?: DEFAULT_WARNING_VIBRATION.name }
    val criticalVibration: Flow<String> = repository.observeKv(K_VIB_CRIT).map { it ?: DEFAULT_CRITICAL_VIBRATION.name }
    val bypassDnd: Flow<Boolean> = boolFlow(K_BYPASS_DND, DEFAULT_BYPASS_DND)
    val criticalSoundOn: Flow<Boolean> = boolFlow(K_CRIT_SOUND_ON, DEFAULT_CRITICAL_SOUND_ON)
    val warningSoundOn: Flow<Boolean> = boolFlow(K_WARN_SOUND_ON, DEFAULT_WARNING_SOUND_ON)

    suspend fun currentWarningVibration(): VibrationPreset = vibOrDefault(repository.getKv(K_VIB_WARN), DEFAULT_WARNING_VIBRATION)
    suspend fun currentCriticalVibration(): VibrationPreset = vibOrDefault(repository.getKv(K_VIB_CRIT), DEFAULT_CRITICAL_VIBRATION)
    suspend fun currentBypassDnd(): Boolean = getBool(K_BYPASS_DND, DEFAULT_BYPASS_DND)
    suspend fun currentCriticalSoundOn(): Boolean = getBool(K_CRIT_SOUND_ON, DEFAULT_CRITICAL_SOUND_ON)
    suspend fun currentWarningSoundOn(): Boolean = getBool(K_WARN_SOUND_ON, DEFAULT_WARNING_SOUND_ON)

    private fun vibOrDefault(raw: String?, fallback: VibrationPreset): VibrationPreset =
        raw?.let { runCatching { VibrationPreset.valueOf(it) }.getOrNull() } ?: fallback

    suspend fun setWarningVibration(preset: VibrationPreset) = put(K_VIB_WARN, preset.name)
    suspend fun setCriticalVibration(preset: VibrationPreset) = put(K_VIB_CRIT, preset.name)
    suspend fun setBypassDnd(on: Boolean) = put(K_BYPASS_DND, if (on) "1" else "0")
    suspend fun setCriticalSoundOn(on: Boolean) = put(K_CRIT_SOUND_ON, if (on) "1" else "0")
    suspend fun setWarningSoundOn(on: Boolean) = put(K_WARN_SOUND_ON, if (on) "1" else "0")

    /** Stored by enum name; an unknown name reads as the default rather than as a crash. */
    val gameProps: Flow<GamePropDensity> = repository.observeKv(K_GAME_PROPS).map { v ->
        GamePropDensity.entries.firstOrNull { it.name == v } ?: GamePropDensity.Sparse
    }

    suspend fun setGameProps(density: GamePropDensity) = put(K_GAME_PROPS, density.name)

    /** Set by the first About easter egg; until then Settings shows no trace of the games. */
    val gamesFound: Flow<Boolean> = boolFlow(K_GAMES_FOUND, false)

    suspend fun setGamesFound() = put(K_GAMES_FOUND, "1")

    val runMusic: Flow<Boolean> = boolFlow(K_RUN_MUSIC, true)
    val runEffects: Flow<Boolean> = boolFlow(K_RUN_EFFECTS, true)
    val runStats: Flow<Boolean> = boolFlow(K_RUN_STATS, false)

    suspend fun setRunMusic(on: Boolean) = put(K_RUN_MUSIC, if (on) "1" else "0")
    suspend fun setRunEffects(on: Boolean) = put(K_RUN_EFFECTS, if (on) "1" else "0")
    suspend fun setRunStats(on: Boolean) = put(K_RUN_STATS, if (on) "1" else "0")

    val lowPowerEnabled: Flow<Boolean> = boolFlow(K_POWER_ENABLED, true)
    val lowPowerPercent: Flow<Int> = intFlow(K_POWER_PCT, DEFAULT_LOW_POWER_PCT)
    val lowPowerUseOsSaver: Flow<Boolean> = boolFlow(K_POWER_OS_SAVER, true)

    suspend fun setLowPowerEnabled(on: Boolean) = put(K_POWER_ENABLED, if (on) "1" else "0")
    suspend fun setLowPowerPercent(pct: Int) = put(K_POWER_PCT, pct.coerceIn(0, 100).toString())
    suspend fun setLowPowerUseOsSaver(on: Boolean) = put(K_POWER_OS_SAVER, if (on) "1" else "0")

    suspend fun currentLowPowerEnabled(): Boolean = getBool(K_POWER_ENABLED, true)
    suspend fun currentLowPowerPercent(): Int = getInt(K_POWER_PCT, DEFAULT_LOW_POWER_PCT)
    suspend fun currentLowPowerUseOsSaver(): Boolean = getBool(K_POWER_OS_SAVER, true)

    // Not exportable: whether THIS install has shown the battery-exemption prompt.
    suspend fun batteryPromptShown(): Boolean = getBool(K_BATTERY_PROMPTED, false)
    suspend fun setBatteryPromptShown() = put(K_BATTERY_PROMPTED, "1")

    // Not exportable: a lock needs this phone's screen lock, so it never travels in a config file.
    val appLockEnabled: Flow<Boolean> = boolFlow(K_APP_LOCK, false)
    val appLockTimeoutMin: Flow<Int> =
        repository.observeKv(K_APP_LOCK_TIMEOUT).map(::decodeAppLockTimeoutMin)

    suspend fun setAppLockEnabled(on: Boolean) = put(K_APP_LOCK, if (on) "1" else "0")
    suspend fun setAppLockTimeoutMin(min: Int) = put(K_APP_LOCK_TIMEOUT, decodeAppLockTimeoutMin(min.toString()).toString())

    val blockScreenshots: Flow<Boolean> = boolFlow(K_BLOCK_SCREENSHOTS, false)
    suspend fun setBlockScreenshots(on: Boolean) = put(K_BLOCK_SCREENSHOTS, if (on) "1" else "0")

    val hideRecents: Flow<Boolean> = boolFlow(K_HIDE_RECENTS, false)
    suspend fun setHideRecents(on: Boolean) = put(K_HIDE_RECENTS, if (on) "1" else "0")

    // Outlives a lost key on purpose: a backup then fails rather than falling back to plaintext.
    val backupEncrypted: Flow<Boolean> = boolFlow(K_BACKUP_ENCRYPTED, false)
    suspend fun currentBackupEncrypted(): Boolean = getBool(K_BACKUP_ENCRYPTED, false)
    suspend fun setBackupEncrypted(on: Boolean) = put(K_BACKUP_ENCRYPTED, if (on) "1" else "0")

    // Not exportable: a restored file must not silently cut this phone off, or reconnect it.
    val offline: Flow<Boolean> = boolFlow(K_OFFLINE, false)
    suspend fun currentOffline(): Boolean = getBool(K_OFFLINE, false)
    suspend fun setOffline(on: Boolean) = put(K_OFFLINE, if (on) "1" else "0")

    // Not exportable, like Offline. Encrypted analysis: off until switched on.
    val analyze: Flow<Boolean> = boolFlow(AnalyzeKeys.ENABLED, false)
    suspend fun setAnalyze(on: Boolean) = put(AnalyzeKeys.ENABLED, if (on) "1" else "0")
    val analyzeUrl: Flow<String?> = repository.observeKv(AnalyzeKeys.URL).map { it?.ifBlank { null } }
    val analyzeCleartext: Flow<Boolean> = repository.observeKv(AnalyzeKeys.CLEARTEXT_HOST).map { !it.isNullOrBlank() }
    val analyzeMeteredOk: Flow<Boolean> = boolFlow(AnalyzeKeys.METERED_OK, false)
    val analyzeKeepFaces: Flow<Boolean> = boolFlow(AnalyzeKeys.KEEP_FACES, true)
    val analyzeKeepReports: Flow<Boolean> = boolFlow(AnalyzeKeys.KEEP_REPORTS, true)

    // Not exportable: whether this phone's OS backup may copy the record is this phone's choice.
    val systemBackup: Flow<Boolean> = boolFlow(K_SYSTEM_BACKUP, false)
    suspend fun setSystemBackup(on: Boolean) = put(K_SYSTEM_BACKUP, if (on) "1" else "0")

    // Not exportable either. A cloud backup without client-side encryption copies nothing.
    val systemBackupE2eOnly: Flow<Boolean> = boolFlow(K_SYSTEM_BACKUP_E2E, true)
    suspend fun setSystemBackupE2eOnly(on: Boolean) = put(K_SYSTEM_BACKUP_E2E, if (on) "1" else "0")

    // Not exportable: what this phone's lock screen and shade may show.
    val medHideNames: Flow<Boolean> = boolFlow(K_MED_HIDE_NAMES, true)
    suspend fun setMedHideNames(on: Boolean) = put(K_MED_HIDE_NAMES, if (on) "1" else "0")
    suspend fun currentMedHideNames(): Boolean = getBool(K_MED_HIDE_NAMES, true)

    // Not exportable: it follows this phone's ACTIVITY_RECOGNITION grant.
    val recordSteps: Flow<Boolean> = boolFlow(K_RECORD_STEPS, false)
    suspend fun setRecordSteps(on: Boolean) = put(K_RECORD_STEPS, if (on) "1" else "0")
    suspend fun currentRecordSteps(): Boolean = getBool(K_RECORD_STEPS, false)

    /** Once per install: an install that already held the grant keeps recording. */
    suspend fun migrateRecordSteps(granted: Boolean) {
        if (repository.getKv(K_RECORD_STEPS) == null) setRecordSteps(granted)
    }

    /** Only an explicit switch is stored; an id never switched takes [Trackers.defaultOn]. */
    val trackers: Flow<Set<String>> =
        repository.observeKv(K_TRACKER_CHOICES).map { Trackers.resolve(Trackers.decode(it)) }
    suspend fun currentTrackers(): Set<String> = Trackers.resolve(Trackers.decode(repository.getKv(K_TRACKER_CHOICES)))
    suspend fun setTracker(id: String, on: Boolean) {
        if (id !in Trackers.ALL) return
        put(K_TRACKER_CHOICES, Trackers.encode(Trackers.decode(repository.getKv(K_TRACKER_CHOICES)) + (id to on)))
    }

    /** Once: carries the medications switch over from the old whole-set key. */
    suspend fun migrateTrackers() {
        if (repository.getKv(K_TRACKER_CHOICES) != null) return
        val legacy = repository.getKv(K_TRACKERS_LEGACY) ?: return
        put(K_TRACKER_CHOICES, Trackers.encode(Trackers.fromLegacy(legacy)))
    }

    val mapTiles: Flow<Boolean> = boolFlow(K_MAP_TILES, true)
    suspend fun setMapTiles(on: Boolean) = put(K_MAP_TILES, if (on) "1" else "0")

    /** The exercise map's only network switch: its own setting, forced off by Offline. */
    val mapTilesAllowed: Flow<Boolean> = combine(mapTiles, offline) { tiles, off -> tiles && !off }

    // Read-only views of the bridge's own keys, for the outbound-destinations list.
    val nightscoutUrl: Flow<String?> = repository.observeKv(NightscoutKeys.URL).map { it?.ifBlank { null } }
    val nightscoutSwitch: Flow<Boolean> = repository.observeKv(NightscoutKeys.ENABLED).map { it == "1" }
    val nightscoutLastSentMs: Flow<Long?> = repository.observeKv(NightscoutKeys.LAST_SENT).map { it?.toLongOrNull() }

    // ADAPTIVE re-forecasts on every CGM reading; TIMED fires on a phone-clock grid of N minutes.

    val forecastMode: Flow<String> =
        repository.observeKv(K_FORECAST_MODE).map { it ?: FORECAST_MODE_ADAPTIVE }
    val forecastPeriodMin: Flow<Int> = intFlow(K_FORECAST_PERIOD_MIN, DEFAULT_FORECAST_PERIOD_MIN)

    suspend fun currentForecastMode(): String = repository.getKv(K_FORECAST_MODE) ?: FORECAST_MODE_ADAPTIVE
    suspend fun currentForecastPeriodMin(): Int = getInt(K_FORECAST_PERIOD_MIN, DEFAULT_FORECAST_PERIOD_MIN)
    suspend fun setForecastMode(mode: String) = put(K_FORECAST_MODE, mode)
    suspend fun setForecastPeriodMin(min: Int) =
        put(K_FORECAST_PERIOD_MIN, min.coerceIn(FORECAST_PERIOD_MIN_MIN, FORECAST_PERIOD_MIN_MAX).toString())

    // Wait before re-run on moved channels; coalesces meal+bolus, not the cadence above.
    val logReforecastDebounceS: Flow<Int> =
        repository.observeKv(K_INF_LOG_DEBOUNCE_S).map { decodeLogReforecastDebounceS(it) }
    suspend fun currentLogReforecastDebounceS(): Int =
        decodeLogReforecastDebounceS(repository.getKv(K_INF_LOG_DEBOUNCE_S))
    suspend fun setLogReforecastDebounceS(seconds: Int) =
        put(K_INF_LOG_DEBOUNCE_S, encodeLogReforecastDebounceS(seconds))

    // Pauses inference on BATTERY-sensor °C (die temp unreadable); stays active in biohacker mode.

    val thermalGateEnabled: Flow<Boolean> = boolFlow(K_INF_THERMAL_ON, DEFAULT_THERMAL_ON)
    val inferenceMaxTempC: Flow<Double> = doubleFlow(K_INF_MAX_TEMP_C, DEFAULT_MAX_TEMP_C)
    val thermalWarnMarginC: Flow<Double> = doubleFlow(K_INF_WARN_MARGIN_C, DEFAULT_WARN_MARGIN_C)

    suspend fun currentThermalGateEnabled(): Boolean = getBool(K_INF_THERMAL_ON, DEFAULT_THERMAL_ON)
    suspend fun currentInferenceMaxTempC(): Double = getDouble(K_INF_MAX_TEMP_C, DEFAULT_MAX_TEMP_C)
    suspend fun currentThermalWarnMarginC(): Double = getDouble(K_INF_WARN_MARGIN_C, DEFAULT_WARN_MARGIN_C)

    suspend fun setThermalGateEnabled(on: Boolean) = put(K_INF_THERMAL_ON, if (on) "1" else "0")
    suspend fun setInferenceMaxTempC(c: Double) = put(K_INF_MAX_TEMP_C, c.coerceAtLeast(0.0).toString())
    suspend fun setThermalWarnMarginC(c: Double) = put(K_INF_WARN_MARGIN_C, c.coerceAtLeast(0.0).toString())

    // INFERENCE.md §7.1: window must be odd, snapped to a detent; Rust guard rejects else.

    val savgolWindow: Flow<Int> = repository.observeKv(K_INF_SAVGOL_WINDOW)
        .map { InferenceControllerDefaults.nearestSmoothingStop(it?.toIntOrNull() ?: DEFAULT_SAVGOL_WINDOW) }

    suspend fun currentSavgolWindow(): Int = InferenceControllerDefaults.nearestSmoothingStop(
        repository.getKv(K_INF_SAVGOL_WINDOW)?.toIntOrNull() ?: DEFAULT_SAVGOL_WINDOW,
    )

    suspend fun setSavgolWindow(window: Int) =
        put(K_INF_SAVGOL_WINDOW, InferenceControllerDefaults.nearestSmoothingStop(window).toString())

    suspend fun dropRetiredKeys() = repository.deleteKv(RETIRED_KEYS)

    // Battery-°C alert, distinct from inference gate; fires/clears at alertC/clearC, no bypass.

    val overTempEnabled: Flow<Boolean> = boolFlow(K_OVERTEMP_ENABLED, DEFAULT_OVERTEMP_ENABLED)
    val overTempAlertC: Flow<Double> = doubleFlow(K_OVERTEMP_ALERT_C, DEFAULT_OVERTEMP_ALERT_C)
    val overTempClearC: Flow<Double> = doubleFlow(K_OVERTEMP_CLEAR_C, DEFAULT_OVERTEMP_CLEAR_C)
    val overTempCritical: Flow<Boolean> = boolFlow(K_OVERTEMP_CRITICAL, DEFAULT_OVERTEMP_CRITICAL)

    suspend fun setOverTempConfig(enabled: Boolean, alertC: Double, clearC: Double, critical: Boolean) {
        put(K_OVERTEMP_ENABLED, if (enabled) "1" else "0")
        put(K_OVERTEMP_ALERT_C, alertC.coerceAtLeast(0.0).toString())
        put(K_OVERTEMP_CLEAR_C, clearC.coerceAtLeast(0.0).toString())
        put(K_OVERTEMP_CRITICAL, if (critical) "1" else "0")
    }

    // §3.6. Every threshold user-set and unbounded.

    private val calcDef = CalcConfig()

    val calcTargetLow: Flow<Double> = doubleFlow(K_CALC_TARGET_LOW, calcDef.target.lowMgdl)
    val calcTargetHigh: Flow<Double> = doubleFlow(K_CALC_TARGET_HIGH, calcDef.target.highMgdl)
    val calcTargetMid: Flow<Double> = doubleFlow(K_CALC_TARGET_MID, calcDef.target.targetMgdl)
    val calcObjective: Flow<String> = repository.observeKv(K_CALC_OBJECTIVE).map { it ?: OBJ_KOVATCHEV }
    val calcHypoWeight: Flow<Double> = doubleFlow(K_CALC_HYPO_W, calcDef.asymmetry.hypoWeight)
    val calcHyperWeight: Flow<Double> = doubleFlow(K_CALC_HYPER_W, calcDef.asymmetry.hyperWeight)
    val calcPredictedLow: Flow<Double> = doubleFlow(K_CALC_PRED_LOW, calcDef.predictedLowThresholdMgdl)
    val calcIobCeiling: Flow<Double> = doubleFlow(K_CALC_IOB_CEIL, calcDef.iobCeilingU)
    val calcGridMaxU: Flow<Double> = doubleFlow(K_CALC_GRID_MAX, calcDef.grid.maxU)
    val calcGridStepU: Flow<Double> = doubleFlow(K_CALC_GRID_STEP, calcDef.grid.stepU)

    val railPredictedLow: Flow<Boolean> = boolFlow(K_RAIL_PREDLOW, calcDef.rails.predictedLowVeto)
    val railIobCeiling: Flow<Boolean> = boolFlow(K_RAIL_IOB, calcDef.rails.iobCeiling)
    val railConfirm: Flow<Boolean> = boolFlow(K_RAIL_CONFIRM, calcDef.rails.mandatoryConfirmation)
    val railHypoTreatment: Flow<Boolean> = boolFlow(K_RAIL_HYPO, calcDef.rails.hypoTreatment)

    suspend fun setCalcTarget(low: Double, high: Double, mid: Double) {
        put(K_CALC_TARGET_LOW, low.coerceAtLeast(0.0).toString())
        put(K_CALC_TARGET_HIGH, high.coerceAtLeast(0.0).toString())
        put(K_CALC_TARGET_MID, mid.coerceAtLeast(0.0).toString())
    }

    suspend fun setCalcObjective(key: String) = put(K_CALC_OBJECTIVE, key)
    suspend fun setCalcAsymmetry(hypo: Double, hyper: Double) {
        put(K_CALC_HYPO_W, hypo.coerceAtLeast(0.0).toString())
        put(K_CALC_HYPER_W, hyper.coerceAtLeast(0.0).toString())
    }

    suspend fun setCalcPredictedLow(v: Double) = put(K_CALC_PRED_LOW, v.coerceAtLeast(0.0).toString())
    suspend fun setCalcIobCeiling(v: Double) = put(K_CALC_IOB_CEIL, v.coerceAtLeast(0.0).toString())
    suspend fun setCalcGrid(maxU: Double, stepU: Double) {
        put(K_CALC_GRID_MAX, maxU.coerceAtLeast(0.0).toString())
        put(K_CALC_GRID_STEP, stepU.coerceAtLeast(0.1).toString())
    }

    suspend fun setRail(rail: String, on: Boolean) {
        val key = when (rail) {
            RAIL_PREDICTED_LOW -> K_RAIL_PREDLOW
            RAIL_IOB -> K_RAIL_IOB
            RAIL_CONFIRM -> K_RAIL_CONFIRM
            RAIL_HYPO -> K_RAIL_HYPO
            else -> return
        }
        put(key, if (on) "1" else "0")
    }

    suspend fun currentCalcConfig(): CalcConfig {
        val objective = when (repository.getKv(K_CALC_OBJECTIVE)) {
            OBJ_MIN_TOR -> Objective.MinTimeOutOfRange
            OBJ_HIT_TARGET -> Objective.HitTargetAtTime(60 * 60_000L)
            else -> Objective.MinKovatchevRisk
        }
        val assembled = calcDef.copy(
            target = CalcTargetRange(
                lowMgdl = getDouble(K_CALC_TARGET_LOW, calcDef.target.lowMgdl),
                highMgdl = getDouble(K_CALC_TARGET_HIGH, calcDef.target.highMgdl),
                targetMgdl = getDouble(K_CALC_TARGET_MID, calcDef.target.targetMgdl),
            ),
            objective = objective,
            asymmetry = Asymmetry(
                hypoWeight = getDouble(K_CALC_HYPO_W, calcDef.asymmetry.hypoWeight),
                hyperWeight = getDouble(K_CALC_HYPER_W, calcDef.asymmetry.hyperWeight),
            ),
            rails = RailToggles(
                predictedLowVeto = getBool(K_RAIL_PREDLOW, calcDef.rails.predictedLowVeto),
                iobCeiling = getBool(K_RAIL_IOB, calcDef.rails.iobCeiling),
                mandatoryConfirmation = getBool(K_RAIL_CONFIRM, calcDef.rails.mandatoryConfirmation),
                hypoTreatment = getBool(K_RAIL_HYPO, calcDef.rails.hypoTreatment),
            ),
            grid = GridSpec(
                minU = calcDef.grid.minU,
                maxU = getDouble(K_CALC_GRID_MAX, calcDef.grid.maxU),
                stepU = getDouble(K_CALC_GRID_STEP, calcDef.grid.stepU).coerceAtLeast(0.1),
            ),
            predictedLowThresholdMgdl = getDouble(K_CALC_PRED_LOW, calcDef.predictedLowThresholdMgdl),
            iobCeilingU = getDouble(K_CALC_IOB_CEIL, calcDef.iobCeilingU),
        )
        if (!currentBiohackerMode()) return assembled
        // §3.6 biohacker override: rails off, thresholds neutral; DoseAdvisor refusals untouched.
        return assembled.copy(
            // ALL_OFF, not a rewritten list: a missed rail keeps its default while others are down.
            rails = RailToggles.ALL_OFF,
            predictedLowThresholdMgdl = 0.0,
            iobCeilingU = Double.MAX_VALUE,
        )
    }

    // Total-silence override, NOT exportable; flavor-gated so public flavor always reads false.
    val biohackerMode: Flow<Boolean> =
        if (BiohackerFlavor.SUPPORTED) boolFlow(K_BIOHACKER, false) else flowOf(false)
    suspend fun currentBiohackerMode(): Boolean = BiohackerFlavor.SUPPORTED && getBool(K_BIOHACKER, false)
    suspend fun setBiohackerMode(on: Boolean) {
        if (BiohackerFlavor.SUPPORTED) put(K_BIOHACKER, if (on) "1" else "0")
    }

    /** Carries the pre-rename key forward once; the new key, once written, wins. */
    suspend fun migrateBiohackerKey() {
        if (!BiohackerFlavor.SUPPORTED || repository.getKv(K_BIOHACKER) != null) return
        repository.getKv(K_BIOHACKER_LEGACY)?.let { put(K_BIOHACKER, it) }
    }

    val animationsEnabled: Flow<Boolean> = boolFlow(K_UI_ANIMATIONS, true)
    suspend fun setAnimationsEnabled(on: Boolean) = put(K_UI_ANIMATIONS, if (on) "1" else "0")

    // Display-only: the CGM service, alarms and storage run the same in both modes.
    val diabeticMode: Flow<Boolean> = boolFlow(K_UI_DIABETIC_MODE, false)
    suspend fun setDiabeticMode(on: Boolean) = put(K_UI_DIABETIC_MODE, if (on) "1" else "0")

    // Measurement type key -> display unit key; display-only, storage stays canonical.
    val healthUnits: Flow<Map<String, String>> = repository.observeKv(K_UI_HEALTH_UNITS).map(::decodeHealthUnits)

    suspend fun setHealthUnit(type: String, unit: String) =
        put(K_UI_HEALTH_UNITS, encodeHealthUnits(decodeHealthUnits(repository.getKv(K_UI_HEALTH_UNITS)) + (type to unit)))

    // Volume up=Meals, down=Insulin; stands down during any alarm, gated at dispatch site.
    val volumeNavEnabled: Flow<Boolean> = boolFlow(K_UI_VOLUME_NAV, true)
    suspend fun setVolumeNavEnabled(on: Boolean) = put(K_UI_VOLUME_NAV, if (on) "1" else "0")

    // Not alerts.vib.* presets: those are §3.6-A alarm actuation, never attenuated by UI comfort.
    val hapticsLevel: Flow<String> = repository.observeKv(K_UI_HAPTICS).map { it ?: DEFAULT_HAPTICS }
    suspend fun currentHapticsLevel(): HapticStrength = HapticStrength.forKey(repository.getKv(K_UI_HAPTICS))
    suspend fun setHapticsLevel(level: HapticStrength) = put(K_UI_HAPTICS, level.name)

    // Background image opacity, 0-100 %; 0 = off.
    val backgroundAlphaPct: Flow<Int> = intFlow(K_UI_BG_ALPHA, DEFAULT_BG_ALPHA_PCT)
    suspend fun currentBackgroundAlphaPct(): Int = getInt(K_UI_BG_ALPHA, DEFAULT_BG_ALPHA_PCT)
    suspend fun setBackgroundAlphaPct(pct: Int) = put(K_UI_BG_ALPHA, pct.coerceIn(0, 100).toString())

    val cgmLogFontSp: Flow<Int> = repository.observeKv(K_UI_CGM_LOG_FONT_SP).map(::decodeCgmLogFontSp)
    suspend fun setCgmLogFontSp(sp: Int) = put(K_UI_CGM_LOG_FONT_SP, encodeCgmLogFontSp(sp))

    // C, F or K.
    val temperatureUnit: Flow<String> = repository.observeKv(K_UI_TEMP_UNIT).map { it ?: DEFAULT_TEMP_UNIT }
    suspend fun setTemperatureUnit(key: String) = put(K_UI_TEMP_UNIT, key)

    // Both read seams normalise a retired id.
    val themeId: Flow<String> =
        repository.observeKv(K_UI_THEME).map { normalizeThemeId(it ?: DEFAULT_THEME) }
    val fontId: Flow<String> = repository.observeKv(K_UI_FONT).map { it ?: DEFAULT_FONT }

    suspend fun currentThemeId(): String = normalizeThemeId(repository.getKv(K_UI_THEME) ?: DEFAULT_THEME)
    suspend fun currentFontId(): String = repository.getKv(K_UI_FONT) ?: DEFAULT_FONT

    /** Returns the coerced id, or null if unchanged; run once so a retired id isn't re-exported. */
    suspend fun coerceRetiredThemeId(): String? {
        val raw = repository.getKv(K_UI_THEME) ?: return null
        val id = normalizeThemeId(raw)
        if (id == raw) return null
        put(K_UI_THEME, id)
        return id
    }

    suspend fun setThemeId(id: String) = put(K_UI_THEME, id)
    suspend fun setFontId(id: String) = put(K_UI_FONT, id)

    // Stored as the compact `BezierCurve.encode` string.
    val carbBezier: Flow<String?> = repository.observeKv(K_CURVE_CARB_BEZIER)
    val insulinBezier: Flow<String?> = repository.observeKv(K_CURVE_INSULIN_BEZIER)
    suspend fun setCarbBezier(encoded: String) = put(K_CURVE_CARB_BEZIER, encoded)
    suspend fun setInsulinBezier(encoded: String) = put(K_CURVE_INSULIN_BEZIER, encoded)

    // Privacy switch, not exportable: governs what's DRAWN only, serial withheld from wire always.
    val showSensorNames: Flow<Boolean> = boolFlow(K_CGM_SHOW_SENSOR_NAMES, DEFAULT_SHOW_SENSOR_NAMES)
    suspend fun setShowSensorNames(on: Boolean) = put(K_CGM_SHOW_SENSOR_NAMES, if (on) "1" else "0")

    // Stickiness, not a setting: last-committed preset label, unvalidated; catalogue is authority.
    suspend fun lastRapidPreset(): String? = repository.getKv(K_LAST_RAPID_PRESET)
    suspend fun lastBasalPreset(): String? = repository.getKv(K_LAST_BASAL_PRESET)
    suspend fun setLastRapidPreset(label: String) = put(K_LAST_RAPID_PRESET, label)
    suspend fun setLastBasalPreset(label: String) = put(K_LAST_BASAL_PRESET, label)

    // Kilograms; kcal figure needs it or shows nothing. Not exportable. Blank = not supplied.
    val bodyMassKg: Flow<Double?> = repository.observeKv(K_EXERCISE_BODY_MASS_KG).map(::decodeBodyMassKg)

    suspend fun currentBodyMassKg(): Double? = decodeBodyMassKg(repository.getKv(K_EXERCISE_BODY_MASS_KG))

    suspend fun setBodyMassKg(kg: Double?) = put(K_EXERCISE_BODY_MASS_KG, encodeBodyMassKg(kg))

    // §5 disposal gamma: duration_min · carb_equiv_per_min grams. Exact-key export, forward-only.
    val carbEquivPerMin: Flow<Double> =
        repository.observeKv(K_EXERCISE_CARB_EQUIV).map(::decodeCarbEquivPerMin)

    suspend fun currentCarbEquivPerMin(): Double =
        decodeCarbEquivPerMin(repository.getKv(K_EXERCISE_CARB_EQUIV))

    suspend fun setCarbEquivPerMin(gPerMin: Double) =
        put(K_EXERCISE_CARB_EQUIV, encodeCarbEquivPerMin(gPerMin))

    // Minutes before first send, withdrawal window; MEAL/DOSE only, stamped at enqueue.
    val pushHoldMin: Flow<Int> = repository.observeKv(K_PUSH_HOLD_MIN).map { decodePushHoldMin(it) }
    suspend fun currentPushHoldMin(): Int = decodePushHoldMin(repository.getKv(K_PUSH_HOLD_MIN))
    suspend fun setPushHoldMin(min: Int) = put(K_PUSH_HOLD_MIN, encodePushHoldMin(min))

    // Recent queries, newest first, one kv row; not exportable, ui. key would ship typed queries.
    val recentSearches: Flow<List<String>> =
        repository.observeKv(K_SEARCH_RECENT).map { decodeRecentSearches(it) }

    suspend fun pushRecentSearch(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        val kept = decodeRecentSearches(repository.getKv(K_SEARCH_RECENT))
            .filterNot { it.equals(q, ignoreCase = true) }
        put(K_SEARCH_RECENT, encodeRecentSearches(listOf(q) + kept))
    }

    suspend fun clearRecentSearches() = put(K_SEARCH_RECENT, encodeRecentSearches(emptyList()))

    // Not exportable: folder is a SAF grant for THIS install; last-run fields are state.

    val backupCadenceHours: Flow<Int> = repository.observeKv(K_BACKUP_CADENCE_H).map(::decodeBackupCadence)
    val backupKeep: Flow<Int> = repository.observeKv(K_BACKUP_KEEP).map(::decodeBackupKeep)

    /** Blank reads as null, so revoking the grant is a write rather than a row deletion. */
    val backupFolderUri: Flow<String?> = repository.observeKv(K_BACKUP_TREE).map { it?.ifBlank { null } }

    /** Captured at grant time: URI resolve would put a ContentResolver query in composition. */
    val backupFolderLabel: Flow<String?> = repository.observeKv(K_BACKUP_LABEL).map { it?.ifBlank { null } }

    val backupLastOk: Flow<BackupRunOk?> = repository.observeKv(K_BACKUP_LAST_OK).map(::decodeBackupOk)
    val backupLastError: Flow<BackupRunError?> = repository.observeKv(K_BACKUP_LAST_ERR).map(::decodeBackupError)

    suspend fun currentBackupCadenceHours(): Int = decodeBackupCadence(repository.getKv(K_BACKUP_CADENCE_H))
    suspend fun currentBackupKeep(): Int = decodeBackupKeep(repository.getKv(K_BACKUP_KEEP))
    suspend fun currentBackupFolder(): String? = repository.getKv(K_BACKUP_TREE)?.ifBlank { null }

    suspend fun currentBackupFolderLabel(): String? = repository.getKv(K_BACKUP_LABEL)?.ifBlank { null }

    suspend fun setBackupCadenceHours(hours: Int) = put(K_BACKUP_CADENCE_H, encodeBackupCadence(hours))
    suspend fun setBackupKeep(keep: Int) = put(K_BACKUP_KEEP, encodeBackupKeep(keep))

    suspend fun setBackupFolder(treeUri: String, label: String) {
        put(K_BACKUP_TREE, treeUri)
        put(K_BACKUP_LABEL, label)
    }

    /** A success/failure never clear each other; both are shown. */
    suspend fun recordBackupOk(atMs: Long, bytes: Long, rows: Int) =
        put(K_BACKUP_LAST_OK, encodeBackupOk(atMs, bytes, rows))

    suspend fun recordBackupError(atMs: Long, message: String) =
        put(K_BACKUP_LAST_ERR, encodeBackupError(atMs, message))

    suspend fun clearBackupError() = put(K_BACKUP_LAST_ERR, "")

    // Allowlisted keys only, never runtime state: cross-device nonce import risks reuse.

    suspend fun exportJson(): String {
        val kv = repository.allKv().filterKeys(::isConfigKey).toMutableMap()
        chosenLanguage()?.let { kv[K_UI_LANGUAGE] = it }
        val body = JSONObject()
        for ((k, v) in kv.toSortedMap()) body.put(k, v)
        return JSONObject()
            .put("format", CONFIG_FORMAT)
            .put("version", CONFIG_VERSION)
            .put("exportedAtMs", clock())
            .put("kv", body)
            .toString(2)
    }

    /** Fail-closed: bad doc/tag throws; only allowlisted keys write, tampered file can't inject. */
    suspend fun importJson(text: String): Int {
        val root = runCatching { JSONObject(text) }
            .getOrElse { refuse(R.string.app_config_not_json) }
        if (root.optString("format") != CONFIG_FORMAT) {
            refuse(R.string.app_config_wrong_format)
        }
        val kv = root.optJSONObject("kv")
            ?: refuse(R.string.app_config_no_settings_block)
        val pairs = mutableMapOf<String, String>()
        var language: AppLanguage? = null
        for (key in kv.keys()) {
            if (!isConfigKey(key)) continue
            val raw = kv.getString(key)
            if (key == K_UI_LANGUAGE) {
                language = AppLanguage.of(raw)
                continue
            }
            val coerce = CONFIG_COERCE[key]
            val value = if (coerce == null) raw else coerce(raw)
            if (value != null) pairs[key] = value
        }
        if (pairs.isEmpty() && language == null) {
            refuse(R.string.app_config_no_recognised)
        }
        if (pairs.isNotEmpty()) repository.putKvBatch(pairs, clock())
        language?.let { applyLanguage(it) }
        return pairs.size + (if (language != null) 1 else 0)
    }

    companion object {
        private val DEF = AlarmConfig.DEFAULT

        internal fun isConfigKey(key: String): Boolean =
            CONFIG_PREFIXES.any { key.startsWith(it) } || key in CONFIG_EXACT_KEYS

        /** Per-key import check; absent key copied verbatim, null rejects it (stays default). */
        internal val CONFIG_COERCE: Map<String, (String) -> String?> = mapOf(
            K_SNOOZE_MIN to { raw -> raw.toIntOrNull()?.let(::encodeSnoozeMin) },
            K_PUSH_HOLD_MIN to { raw -> raw.toIntOrNull()?.let(::encodePushHoldMin) },
            K_EXERCISE_CARB_EQUIV to { raw -> raw.toDoubleOrNull()?.let(::encodeCarbEquivPerMin) },
            K_UI_CGM_LOG_FONT_SP to { raw -> raw.toIntOrNull()?.let(::encodeCgmLogFontSp) },
        )

        const val DEFAULT_LOW_POWER_PCT = 20

        const val OBJ_KOVATCHEV = "kovatchev"
        const val OBJ_MIN_TOR = "min_tor"
        const val OBJ_HIT_TARGET = "hit_target"

        const val RAIL_PREDICTED_LOW = "predicted_low"
        const val RAIL_IOB = "iob"
        const val RAIL_CONFIRM = "confirm"
        const val RAIL_HYPO = "hypo"

        private const val CONFIG_FORMAT = "t1dm.config"
        private const val CONFIG_VERSION = 1

        private val CONFIG_PREFIXES = listOf("alarm.", "alerts.", "power.", "calc.", "ui.", "graph.", "stats.")
        // No blanket `inference.` prefix: it would sweep runtime telemetry into the export.
        private val CONFIG_EXACT_KEYS = setOf(
            "inference.warmup_hours",
            K_FORECAST_MODE,
            K_FORECAST_PERIOD_MIN,
            K_INF_LOG_DEBOUNCE_S,
            K_INF_THERMAL_ON,
            K_INF_MAX_TEMP_C,
            K_INF_WARN_MARGIN_C,
            K_INF_SAVGOL_WINDOW,
            K_PUSH_HOLD_MIN,
            // By exact key: `exercise.body_mass_kg` sits beside it and is not exportable.
            K_EXERCISE_CARB_EQUIV,
        )

        const val K_FORECAST_MODE = "inference.forecast_mode"
        const val K_FORECAST_PERIOD_MIN = "inference.forecast_period_min"
        const val FORECAST_MODE_ADAPTIVE = "adaptive"
        const val FORECAST_MODE_TIMED = "timed"
        const val DEFAULT_FORECAST_PERIOD_MIN = 5
        const val FORECAST_PERIOD_MIN_MIN = 1
        const val FORECAST_PERIOD_MIN_MAX = 60

        const val K_INF_LOG_DEBOUNCE_S = "inference.log_reforecast_debounce_s"
        const val DEFAULT_LOG_REFORECAST_DEBOUNCE_S = 4

        /** Far below the 5-min grid: past it a re-run lands after the tick it should anticipate. */
        const val MAX_LOG_REFORECAST_DEBOUNCE_S = 60

        /** 0 = re-run at once; read clamps too, wider-ceiling value can't outlive this build. */
        internal fun encodeLogReforecastDebounceS(seconds: Int): String =
            seconds.coerceIn(0, MAX_LOG_REFORECAST_DEBOUNCE_S).toString()
        internal fun decodeLogReforecastDebounceS(raw: String?): Int =
            raw?.toIntOrNull()?.coerceIn(0, MAX_LOG_REFORECAST_DEBOUNCE_S) ?: DEFAULT_LOG_REFORECAST_DEBOUNCE_S

        const val K_INF_THERMAL_ON = "inference.thermal_gate_enabled"
        const val K_INF_MAX_TEMP_C = "inference.max_temp_c"
        const val K_INF_WARN_MARGIN_C = "inference.thermal_warn_margin_c"
        const val DEFAULT_THERMAL_ON = true
        const val DEFAULT_MAX_TEMP_C = 45.0
        const val DEFAULT_WARN_MARGIN_C = 3.0

        const val K_INF_SAVGOL_WINDOW = "inference.savgol_window"
        const val DEFAULT_SAVGOL_WINDOW = InferenceControllerDefaults.SAVGOL_WINDOW
        val SAVGOL_STOPS: List<Int> = InferenceControllerDefaults.SAVGOL_STOPS

        // Exact keys, not a `death.` prefix: K_BIOHACKER_LEGACY shares it.
        private val RETIRED_KEYS = listOf(
            "death.dka_after_iob_zero_h",
            "death.coma_after_dka_h",
            "death.death_after_coma_h",
        )

        private const val K_WEAK_SIGNAL_ON = "alarm.weak_signal_enabled"
        private const val K_WEAK_SIGNAL_DBM = "alarm.weak_signal_dbm"
        private const val K_WEAK_SIGNAL_SUSTAIN = "alarm.weak_signal_sustain_min"

        const val K_OVERTEMP_ENABLED = "alarm.overtemp_enabled"
        const val K_OVERTEMP_ALERT_C = "alarm.overtemp_alert_c"
        const val K_OVERTEMP_CLEAR_C = "alarm.overtemp_clear_c"
        const val K_OVERTEMP_CRITICAL = "alarm.overtemp_critical"
        const val DEFAULT_OVERTEMP_ENABLED = true
        const val DEFAULT_OVERTEMP_ALERT_C = 44.0
        const val DEFAULT_OVERTEMP_CLEAR_C = 41.0
        const val DEFAULT_OVERTEMP_CRITICAL = false

        private const val K_ALARM_URGENT_LOW = "alarm.urgent_low_mgdl"
        private const val K_ALARM_LOW = "alarm.low_mgdl"
        private const val K_ALARM_HIGH = "alarm.high_mgdl"
        private const val K_ALARM_URGENT_HIGH = "alarm.urgent_high_mgdl"
        private const val K_LOSS_MIN = "alarm.loss_min"
        private const val K_LOSS_ESCALATED_MIN = "alarm.loss_escalated_min"
        private const val K_REPEAT_CADENCE = "alarm.repeat_cadence_min"
        private const val K_MIN_ACTUATION = "alarm.min_actuation_min"
        private const val K_SNOOZE_MIN = "alarm.snooze_min"
        const val DEFAULT_SNOOZE_MIN = 15

        /** §3.6 C1: no writer, not the UI and not [importJson], may persist a longer silence. */
        const val MAX_SNOOZE_MIN = 60

        /** The read clamps too, so a value persisted by an older build cannot outlive this one. */
        internal fun encodeSnoozeMin(min: Int): String = min.coerceIn(1, MAX_SNOOZE_MIN).toString()
        internal fun decodeSnoozeMin(raw: String?): Int =
            raw?.toIntOrNull()?.coerceIn(1, MAX_SNOOZE_MIN) ?: DEFAULT_SNOOZE_MIN

        const val K_PUSH_HOLD_MIN = "sync.push_hold_min"
        const val DEFAULT_PUSH_HOLD_MIN = 15

        /** Withdrawal window: past a couple hours, the Nightscout host lags the phone's record. */
        const val MAX_PUSH_HOLD_MIN = 120

        /** 0 = send immediately; read clamps too, wider-ceiling value can't outlive this build. */
        internal fun encodePushHoldMin(min: Int): String = min.coerceIn(0, MAX_PUSH_HOLD_MIN).toString()
        internal fun decodePushHoldMin(raw: String?): Int =
            raw?.toIntOrNull()?.coerceIn(0, MAX_PUSH_HOLD_MIN) ?: DEFAULT_PUSH_HOLD_MIN

        const val K_BACKUP_CADENCE_H = "backup.cadence_h"
        const val K_BACKUP_KEEP = "backup.keep"
        const val K_BACKUP_TREE = "backup.tree_uri"
        const val K_BACKUP_LABEL = "backup.tree_label"
        const val K_BACKUP_LAST_OK = "backup.last_ok"
        const val K_BACKUP_LAST_ERR = "backup.last_err"

        /** 0 = OFF, default: backup writes outside app storage, needs a granted folder to begin. */
        const val BACKUP_CADENCE_OFF = 0
        val BACKUP_CADENCE_STOPS: List<Int> = listOf(BACKUP_CADENCE_OFF, 6, 24, 24 * 7)
        const val DEFAULT_BACKUP_CADENCE_H = BACKUP_CADENCE_OFF

        val BACKUP_KEEP_STOPS: List<Int> = listOf(3, 7, 14, 30)
        const val DEFAULT_BACKUP_KEEP = 7

        /** Snapped to a stop, not clamped: an in-between cadence has no stepper or display. */
        internal fun encodeBackupCadence(hours: Int): String = nearestStop(hours, BACKUP_CADENCE_STOPS).toString()
        internal fun decodeBackupCadence(raw: String?): Int =
            raw?.toIntOrNull()?.takeIf { it in BACKUP_CADENCE_STOPS } ?: DEFAULT_BACKUP_CADENCE_H

        internal fun encodeBackupKeep(keep: Int): String = nearestStop(keep, BACKUP_KEEP_STOPS).toString()
        internal fun decodeBackupKeep(raw: String?): Int =
            raw?.toIntOrNull()?.takeIf { it in BACKUP_KEEP_STOPS } ?: DEFAULT_BACKUP_KEEP

        private fun nearestStop(value: Int, stops: List<Int>): Int =
            stops.minByOrNull { kotlin.math.abs(it - value) } ?: stops.first()

        /** Pipe-separated; pipes/newlines in message fold to spaces, can't forge a boundary. */
        internal fun encodeBackupOk(atMs: Long, bytes: Long, rows: Int): String = "$atMs|$bytes|$rows"

        internal fun decodeBackupOk(raw: String?): BackupRunOk? {
            val parts = raw?.split('|') ?: return null
            if (parts.size != 3) return null
            val at = parts[0].toLongOrNull() ?: return null
            val bytes = parts[1].toLongOrNull() ?: return null
            val rows = parts[2].toIntOrNull() ?: return null
            return BackupRunOk(at, bytes, rows)
        }

        internal fun encodeBackupError(atMs: Long, message: String): String {
            val flat = message.replace('|', ' ').replace('\n', ' ').replace('\r', ' ').trim()
            return "$atMs|${flat.take(MAX_BACKUP_ERROR_CHARS)}"
        }

        internal fun decodeBackupError(raw: String?): BackupRunError? {
            val at = raw?.substringBefore('|')?.toLongOrNull() ?: return null
            val message = raw.substringAfter('|', "")
            if (message.isBlank()) return null
            return BackupRunError(at, message)
        }

        /** Short enough that a driver stack trace cannot fill the row. */
        private const val MAX_BACKUP_ERROR_CHARS = 160

        private const val K_SEARCH_RECENT = "search.recent_settings"
        const val RECENT_SEARCH_LIMIT = 3

        /** Newline-separated, not JSONArray: org.json is stubbed/untestable on host JVM. */
        internal fun encodeRecentSearches(queries: List<String>): String =
            queries
                .map { it.replace('\n', ' ').replace('\r', ' ').trim() }
                .filter { it.isNotEmpty() }
                .take(RECENT_SEARCH_LIMIT)
                .joinToString("\n")

        internal fun decodeRecentSearches(raw: String?): List<String> =
            raw?.split('\n').orEmpty()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .take(RECENT_SEARCH_LIMIT)

        private const val K_VIB_WARN = "alerts.vib.warning"
        private const val K_VIB_CRIT = "alerts.vib.critical"
        private const val K_BYPASS_DND = "alerts.bypass_dnd_bool"
        private const val K_CRIT_SOUND_ON = "alerts.sound.critical_on"
        private const val K_WARN_SOUND_ON = "alerts.sound.warning_on"
        val DEFAULT_WARNING_VIBRATION = VibrationPreset.DOUBLE
        val DEFAULT_CRITICAL_VIBRATION = VibrationPreset.INSISTENT
        const val DEFAULT_BYPASS_DND = true
        const val DEFAULT_CRITICAL_SOUND_ON = true
        const val DEFAULT_WARNING_SOUND_ON = false

        private const val K_GAME_PROPS = "game.props"
        private const val K_GAMES_FOUND = "game.found"
        private const val K_RUN_MUSIC = "game.run.music"
        private const val K_RUN_EFFECTS = "game.run.effects"
        private const val K_RUN_STATS = "game.run.stats"

        private const val K_POWER_ENABLED = "power.low_enabled"
        private const val K_POWER_PCT = "power.low_pct"
        private const val K_POWER_OS_SAVER = "power.use_os_saver"
        private const val K_BATTERY_PROMPTED = "background.battery_prompted"

        private const val K_APP_LOCK = "privacy.app_lock"
        private const val K_APP_LOCK_TIMEOUT = "privacy.app_lock_timeout_min"
        private const val K_BLOCK_SCREENSHOTS = "privacy.block_screenshots"
        private const val K_HIDE_RECENTS = "privacy.hide_recents"
        private const val K_BACKUP_ENCRYPTED = "privacy.backup_encrypted"
        private const val K_OFFLINE = "privacy.offline"
        private const val K_MAP_TILES = "privacy.map_tiles"
        private const val K_SYSTEM_BACKUP = "privacy.system_backup"
        private const val K_SYSTEM_BACKUP_E2E = "privacy.system_backup_e2e"
        private const val K_MED_HIDE_NAMES = "privacy.med_hide_names"
        internal const val K_RECORD_STEPS = "privacy.record_steps"
        internal const val K_TRACKERS_LEGACY = "health.trackers"
        internal const val K_TRACKER_CHOICES = "health.tracker_choices"
        val APP_LOCK_TIMEOUTS_MIN = listOf(0, 1, 5, 15)
        internal fun decodeAppLockTimeoutMin(raw: String?): Int =
            raw?.toIntOrNull()?.takeIf { it in APP_LOCK_TIMEOUTS_MIN } ?: APP_LOCK_TIMEOUTS_MIN.first()

        private const val K_CALC_TARGET_LOW = "calc.target_low"
        private const val K_CALC_TARGET_HIGH = "calc.target_high"
        private const val K_CALC_TARGET_MID = "calc.target_mid"
        private const val K_CALC_OBJECTIVE = "calc.objective"
        private const val K_CALC_HYPO_W = "calc.hypo_weight"
        private const val K_CALC_HYPER_W = "calc.hyper_weight"
        private const val K_CALC_PRED_LOW = "calc.predicted_low"
        private const val K_CALC_IOB_CEIL = "calc.iob_ceiling"
        private const val K_CALC_GRID_MAX = "calc.grid_max_u"
        private const val K_CALC_GRID_STEP = "calc.grid_step_u"
        private const val K_RAIL_PREDLOW = "calc.rail_predicted_low"
        private const val K_RAIL_IOB = "calc.rail_iob"
        private const val K_RAIL_CONFIRM = "calc.rail_confirm"
        private const val K_RAIL_HYPO = "calc.rail_hypo"

        private const val K_BIOHACKER = "biohacker.enabled"
        private const val K_BIOHACKER_LEGACY = "death.enabled"

        private const val K_UI_ANIMATIONS = "ui.animations"
        private const val K_UI_DIABETIC_MODE = "ui.diabetic_mode"
        private const val K_UI_HEALTH_UNITS = "ui.health_units"

        /** `type=unit;…`; a malformed pair is dropped and its type shows the default unit. */
        internal fun decodeHealthUnits(raw: String?): Map<String, String> =
            raw.orEmpty().split(';').mapNotNull { pair ->
                val (k, v) = pair.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
                if (k.isBlank() || v.isBlank()) null else k to v
            }.toMap()

        internal fun encodeHealthUnits(units: Map<String, String>): String =
            units.toSortedMap().entries.joinToString(";") { "${it.key}=${it.value}" }
        /** Never written to kv; only the export document carries it. */
        internal const val K_UI_LANGUAGE = "ui.language"
        private const val K_UI_VOLUME_NAV = "ui.volume_nav"
        private const val K_UI_HAPTICS = "ui.haptics"
        val DEFAULT_HAPTICS: String = HapticStrength.DEFAULT.name
        private const val K_UI_BG_ALPHA = "ui.background_alpha"
        const val DEFAULT_BG_ALPHA_PCT = 15
        private const val K_UI_THEME = "ui.theme"
        private const val K_UI_FONT = "ui.font"
        private const val K_UI_TEMP_UNIT = "ui.temp_unit"
        const val DEFAULT_TEMP_UNIT = "C"
        private const val K_UI_CGM_LOG_FONT_SP = "ui.cgm_log_font_sp"
        internal fun encodeCgmLogFontSp(sp: Int): String = clampCgmLogFontSp(sp).toString()
        internal fun decodeCgmLogFontSp(raw: String?): Int =
            raw?.toIntOrNull()?.let(::clampCgmLogFontSp) ?: CGM_LOG_FONT_SP_DEFAULT
        private const val K_CURVE_CARB_BEZIER = "graph.curve_carb_bezier"
        private const val K_CURVE_INSULIN_BEZIER = "graph.curve_insulin_bezier"
        /** Panel-owned per-device state outside [CONFIG_PREFIXES] — see [bodyMassKg]. */
        internal const val K_EXERCISE_BODY_MASS_KG = "exercise.body_mass_kg"

        /** A sanity floor only; no ceiling, per the rule leaving alarm thresholds unbounded. */
        const val MIN_BODY_MASS_KG = 20.0

        internal fun decodeBodyMassKg(raw: String?): Double? =
            raw?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= MIN_BODY_MASS_KG }

        internal fun encodeBodyMassKg(kg: Double?): String =
            kg?.takeIf { it.isFinite() && it >= MIN_BODY_MASS_KG }?.toString().orEmpty()

        /** Grams of carbohydrate equivalent disposed per minute of exercise. */
        const val K_EXERCISE_CARB_EQUIV = "exercise.carb_equiv_per_min"

        /** Default/rails: ExerciseDisposal's (SPEC/invariants.md §5); a garbled row falls back. */
        internal fun encodeCarbEquivPerMin(gPerMin: Double): String =
            (if (gPerMin.isFinite()) clampCarbEquiv(gPerMin) else ExerciseDisposal.DEFAULT_CARB_EQUIV_PER_MIN)
                .toString()

        internal fun decodeCarbEquivPerMin(raw: String?): Double =
            raw?.toDoubleOrNull()?.takeIf { it.isFinite() }?.let(::clampCarbEquiv)
                ?: ExerciseDisposal.DEFAULT_CARB_EQUIV_PER_MIN

        private fun clampCarbEquiv(v: Double): Double = v.coerceIn(
            ExerciseDisposal.MIN_CARB_EQUIV_PER_MIN,
            ExerciseDisposal.MAX_CARB_EQUIV_PER_MIN,
        )

        internal const val K_CGM_SHOW_SENSOR_NAMES = "cgm.show_sensor_names"
        /** Hidden: a name that leaks a serial cannot be un-leaked from a screenshot. */
        const val DEFAULT_SHOW_SENSOR_NAMES = false
        /** No default label: catalogue's first entry is the fallback, no dropped-insulin name. */
        internal const val K_LAST_RAPID_PRESET = "insulin.last_rapid_preset"
        internal const val K_LAST_BASAL_PRESET = "insulin.last_basal_preset"
        const val DEFAULT_THEME = com.polyphemus.core.design.ThemeIds.POLYPHEMUS
        const val DEFAULT_FONT = "polyphemus"
    }
}
