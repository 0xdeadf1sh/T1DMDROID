package com.t1dm.app

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.t1dm.app.notify.STALE_MIN
import kotlinx.coroutines.delay
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import com.t1dm.core.model.LoggedEntry
import com.t1dm.core.model.ExportKind
import com.t1dm.core.model.dailyMealTotals
import com.t1dm.core.i18n.AppLanguage
import com.t1dm.core.i18n.AppLocale
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.t1dm.core.design.LocalT1dmFonts
import com.t1dm.core.design.HapticEvent
import com.t1dm.core.design.HapticStrength
import com.t1dm.core.design.LocalAnimationsEnabled
import com.t1dm.core.design.LocalBiohackerMode
import com.t1dm.core.design.LocalT1dmHaptics
import com.t1dm.core.design.T1dmHaptics
import com.t1dm.core.design.LocalT1dmSemantics
import com.t1dm.core.design.CgmStatusIcon
import com.t1dm.core.design.SignalBars
import com.t1dm.core.design.PolyphemusEye
import com.t1dm.core.design.hapticClickable
import com.t1dm.core.design.ThemeBackdrop
import com.t1dm.core.design.BackdropBars
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import com.t1dm.core.design.navEnter
import com.t1dm.core.design.navExit
import com.t1dm.app.di.AppContainer.BolusAdviceUi
import com.t1dm.app.di.LogHandle
import com.t1dm.app.di.logReceipt
import com.t1dm.app.di.undoReceipt
import com.t1dm.app.service.BackgroundControls
import com.t1dm.app.service.DoseCalcService
import com.t1dm.app.service.ExerciseService
import com.t1dm.app.service.STEPS_PERMISSION
import com.t1dm.app.service.stepsGranted
import com.t1dm.calc.AdviceGate
import com.t1dm.feature.insulin.BolusCalculatorScreen
import com.t1dm.ui.graph.MaskControls
import com.t1dm.app.notify.GlanceReadings
import com.t1dm.app.notify.GlyStatus
import com.t1dm.core.model.CgmReading
import com.t1dm.core.model.CgmSourceStatus
import com.t1dm.core.model.InferenceCause
import com.t1dm.core.model.InferenceState
import com.t1dm.core.model.ReadingFlag
import com.t1dm.core.model.ReadingProvenance
import com.t1dm.core.model.RUN_NAME_DEFAULT
import com.t1dm.core.model.RunPrefs
import com.t1dm.core.model.InsulinPresetSpec
import com.t1dm.core.model.BezierCurve
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.t1dm.app.di.AppContainer
import com.t1dm.app.backup.BackupRoute
import com.t1dm.app.backup.ExportRoute
import com.t1dm.feature.settings.NightscoutSettingsScreen
import com.t1dm.feature.settings.BiohackerModeScreen
import androidx.navigation.NavType
import androidx.navigation.navArgument
import com.t1dm.analyze.store.CaptureKind
import com.t1dm.feature.analyze.AccountActions
import com.t1dm.feature.analyze.AnalyzeCamera
import com.t1dm.feature.analyze.AnalyzeGate
import com.t1dm.feature.analyze.CapturesActions
import com.t1dm.feature.analyze.CapturesScreen
import com.t1dm.feature.analyze.PolyphemusAccount
import com.t1dm.feature.twin.TwinPlaceScreen
import com.t1dm.feature.twin.TwinRun
import com.t1dm.feature.twin.TwinScanScreen
import com.t1dm.feature.twin.bodySpot
import com.t1dm.feature.twin.TwinScreen
import com.t1dm.feature.twin.TWIN_TRAITS
import com.t1dm.feature.twin.TWIN_VITALS
import com.t1dm.feature.twin.TwinRange
import com.t1dm.feature.twin.TwinTrendsContent
import com.t1dm.feature.health.HealthScreen
import com.t1dm.feature.settings.TrackerRow
import com.t1dm.feature.settings.TrackersSettingsScreen
import com.t1dm.core.model.Trackers
import com.t1dm.feature.health.HealthTrackerScreen
import com.t1dm.feature.health.labelRes
import com.t1dm.feature.health.measurementTrends
import com.t1dm.feature.health.measurementTrendsOf
import com.t1dm.feature.health.mealTotalTrends
import com.t1dm.feature.health.trendCards
import kotlinx.coroutines.flow.flowOf
import com.t1dm.core.model.MeasurementType
import com.t1dm.core.model.IntakeStatus
import com.t1dm.feature.health.MedicationDetailScreen
import com.t1dm.feature.health.MedicationEditScreen
import com.t1dm.feature.health.MedicationsScreen
import com.t1dm.app.notify.BgFormat
import com.t1dm.app.notify.BgGlanceComputer
import com.t1dm.core.model.SensitivityEstimate
import com.t1dm.core.model.UnitSpace
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.t1dm.feature.dashboard.DashboardScreen
import com.t1dm.feature.exercise.ExerciseScreen
import com.t1dm.feature.exercise.ExerciseSessionScreen
import com.t1dm.feature.exercise.reviewWindow
import com.t1dm.core.model.ExerciseKind
import com.t1dm.core.model.ExerciseSession
import com.t1dm.core.model.TrackPoint
import com.t1dm.feature.game.GameScreen
import com.t1dm.feature.game.GolfScreen
import com.t1dm.core.model.CarTuning
import com.t1dm.core.model.GameKind
import com.t1dm.core.model.GamePropDensity
import com.t1dm.core.model.GolfTuning
import com.t1dm.feature.insulin.InsulinScreen
import com.t1dm.feature.insulin.InsulinTypeBuilderScreen
import com.t1dm.feature.meals.FoodEditorScreen
import com.t1dm.feature.meals.MealBuilderScreen
import com.t1dm.feature.meals.MealEditorScreen
import com.t1dm.feature.logs.LogsScreen
import com.t1dm.feature.meals.MealsScreen
import com.t1dm.core.model.Food
import com.t1dm.core.model.SavedMeal
import com.t1dm.feature.models.ModelDetailScreen
import com.t1dm.feature.models.LoraPanel
import com.t1dm.feature.models.ModelsScreen
import com.t1dm.core.model.CgEga
import com.t1dm.core.model.BandCalibration
import com.t1dm.core.model.BandCalibrationOutcome
import com.t1dm.core.model.ErrorGridLattices
import com.t1dm.core.model.ModelMetrics
import com.t1dm.core.model.ModelPrediction
import com.t1dm.core.model.displayed
import com.t1dm.core.model.CgmSourceId
import com.t1dm.feature.security.SecurityPanelState
import com.t1dm.feature.security.SecurityScreen
import com.t1dm.feature.security.LinkPanelDevice
import com.t1dm.feature.settings.AboutScreen
import com.t1dm.feature.settings.AlarmThresholdsScreen
import com.t1dm.feature.settings.AlertsSettingsScreen
import com.t1dm.feature.settings.CalculatorSettingsScreen
import com.t1dm.feature.settings.CgmSettingsScreen
import com.t1dm.feature.settings.CurveParams
import com.t1dm.feature.settings.CurveParamsScreen
import com.t1dm.feature.settings.DataSettingsScreen
import com.t1dm.feature.settings.DeviceTempAlertScreen
import com.t1dm.feature.settings.DisplaySettingsScreen
import com.t1dm.feature.settings.LocalSettingsFocus
import com.t1dm.feature.settings.SettingsFocusController
import com.t1dm.feature.settings.SettingsScreenKey
import com.t1dm.feature.settings.ForecastSettingsScreen
import com.t1dm.feature.settings.GraphSettingsScreen
import com.t1dm.feature.settings.GameSettingsScreen
import com.t1dm.feature.settings.BackgroundSettingsScreen
import com.t1dm.feature.settings.PowerSettingsScreen
import com.t1dm.feature.settings.PrivacySettingsScreen
import com.t1dm.feature.settings.PolyphemusSettingsScreen
import com.t1dm.feature.settings.OutboundDestinations
import com.t1dm.feature.settings.PermissionRow
import com.t1dm.feature.settings.PermissionsScreen
import com.t1dm.app.privacy.AppLockAuth
import com.t1dm.app.privacy.DeclaredPermissions
import com.t1dm.feature.settings.SettingsScreen
import com.t1dm.feature.settings.SignalSafetyScreen
import com.t1dm.feature.settings.LinkSettingsScreen
import com.t1dm.ui.graph.GraphFrame
import com.t1dm.ui.graph.PredictedClock
import com.t1dm.ui.graph.graphFrameOf
import com.t1dm.alerts.AlarmSeverity
import com.t1dm.alerts.VibrationPreset
import com.t1dm.app.settings.SettingsStore
import com.t1dm.data.T1dmRepository
import com.t1dm.data.curve.ChannelBuilder
import com.t1dm.data.curve.CurveEngine
import com.t1dm.data.curve.ExerciseDisposal
import com.t1dm.data.settings.GraphSettingsStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.t1dm.link.LinkSecurityState
import com.t1dm.feature.cgm.CgmLogScreen
import com.t1dm.feature.cgm.CgmScreen
import com.t1dm.feature.cgm.cgmLogFileName
import com.t1dm.feature.stats.StatsScreen
import com.t1dm.feature.stats.StatsTab
import com.t1dm.feature.dashboard.CircadianScreen
import com.t1dm.core.design.BundledPalettes
import com.t1dm.core.design.T1dmFontId
import com.t1dm.core.design.label
import androidx.compose.ui.res.stringResource
import android.content.res.Resources
import androidx.annotation.StringRes
import com.t1dm.app.notify.PredictiveCrossing
import com.t1dm.core.design.text
import com.t1dm.core.i18n.resolve
import com.t1dm.core.model.UiText

private fun LinkSecurityState.toPanelDevice(res: Resources) = LinkPanelDevice(
    id = deviceId.orEmpty(),
    name = deviceName,
    phase = phase.name.lowercase().replace('_', ' '),
    extended = extended,
    sessionState = sessionState.name.lowercase(),
    epoch = epoch,
    keyFingerprint = keyFingerprint,
    sendSeq = sendSeq,
    recvSeq = recvSeq,
    sas = sas?.digits,
    sasWords = sas?.words,
    lastPush = lastPushMs?.let {
        res.getString(R.string.app_link_last_push_ago, (System.currentTimeMillis() - it) / 1000)
    },
    lastAckSeq = lastAckSeq,
    lowPowerSuspended = lowPowerSuspended,
    rssiDbm = rssiDbm,
    lastError = lastError?.resolve(res),
    canConfirmSas = canConfirmSas,
    canRotate = canRotate,
    canReset = canReset,
)

internal data class Destination(val route: String, @StringRes val label: Int)

// Every top-level destination, in wheel order; [ringFor] is what the wheel and strip show.
internal val destinations = listOf(
    Destination("twin", R.string.app_nav_twin),
    Destination("dashboard", R.string.app_nav_bg),
    Destination("circadian", R.string.app_nav_clock),
    Destination("stats", R.string.app_nav_stats),
    Destination("health", R.string.app_nav_health),
    Destination("models", R.string.app_nav_models),
    Destination("meals", R.string.app_nav_meals),
    Destination("insulin", R.string.app_nav_insulin),
    Destination("exercise", R.string.app_nav_exercise),
    Destination("cgm", R.string.app_nav_cgm),
    Destination("security", R.string.app_nav_link),
    Destination("backup", R.string.app_nav_backup),
    Destination("logs", R.string.app_nav_logs),
    Destination("settings", R.string.app_nav_settings),
)

/** Health leaves the ring while nothing it would list is switched on. */
internal fun ringFor(healthShown: Boolean): List<Destination> =
    if (healthShown) destinations else destinations.filter { it.route != "health" }

/** Health lists only switched-on trackers and medications; unresolved reads as none. */
internal fun healthShown(trackersOn: Set<String>?): Boolean = !trackersOn.isNullOrEmpty()

@Composable
fun T1dmApp(container: AppContainer, openRoute: String? = null, onRouteOpened: () -> Unit = {}) {
    val navController = rememberNavController()
    val startRoute = rememberStartRoute(container)
    LaunchedEffect(openRoute, startRoute) {
        if (openRoute == null || startRoute == null) return@LaunchedEffect
        navController.navigate(openRoute) {
            launchSingleTop = true
            restoreState = true
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
        }
        onRouteOpened()
    }
    // The base is painted here so the motif can sit at a low alpha under a transparent Scaffold.
    val bgAlphaPct by container.settingsStore.backgroundAlphaPct
        .collectAsState(com.t1dm.app.settings.SettingsStore.DEFAULT_BG_ALPHA_PCT)
    val backdropBars = remember { BackdropBars() }
    // Not per-route: route scope dies on exit, killing the undo. Writes go on container.appScope.
    val snackbars = remember { SnackbarHostState() }
    val receiptScope = rememberCoroutineScope()
    val appCtx = LocalContext.current
    val haptics = LocalT1dmHaptics.current
    val trackersOn by container.trackers.collectAsState(null)
    val ring = remember(trackersOn) { ringFor(healthShown(trackersOn)) }
    // Hoisted: the hub is in the `bottomBar` slot, the arc draws over the content. See NavWheel.kt.
    val wheel = rememberNavWheelState(ring.size)
    // Never read here: every field is unwrapped in a draw lambda.
    val wheelMotion = rememberNavWheelMotion()
    val onWheelSelect: (Int) -> Unit = remember(navController, haptics, ring) {
        { index ->
            // The current tab is not re-entered: a re-navigation rebuilds the panel mid-game.
            if (navController.currentBackStackEntry?.destination?.route == ring[index].route) return@remember Unit
            haptics.perform(HapticEvent.NavSwitch)
            navController.navigate(ring[index].route) {
                launchSingleTop = true
                restoreState = true
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            }
        }
    }
    if (startRoute == null) {
        Box(Modifier.fillMaxSize().background(LocalT1dmSemantics.current.background)) {
            ThemeBackdrop(bgAlphaPct, backdropBars)
        }
        return
    }
    // Seeded from the start route, so a diabetic user never sees the strip flash in.
    val diabetic by container.settingsStore.diabeticMode.collectAsState(startRoute == modeRoute(true))
    VolumeKeyShortcuts(navController, container, haptics)
    OpenStartOnModeChange(navController, container, startRoute)
    Box(Modifier.fillMaxSize().background(LocalT1dmSemantics.current.background)) {
        ThemeBackdrop(bgAlphaPct, backdropBars)
        Scaffold(
            containerColor = Color.Transparent,
            // targetSdk 36 never resizes window; imePadding keeps receipts from hiding under it.
            snackbarHost = { SnackbarHost(snackbars, Modifier.imePadding()) },
            // Transparent container derives contentColor from Transparent, collapsing to black.
            contentColor = MaterialTheme.colorScheme.onBackground,
            bottomBar = {
                Box(Modifier.onGloballyPositioned { backdropBars.bottomEdgePx = it.positionInRoot().y }) {
                    T1dmBottomBar(navController, container, diabetic, ring, wheel, wheelMotion, onWheelSelect)
                }
            },
        ) { padding ->
            // Only insets apply here; consumeWindowInsets first avoids doubling with imePadding.
            Column(
                Modifier.fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .imePadding(),
            ) {
                // Flavor-specific: real text in the public build, no-op in the personal build.
                Disclaimer()
                Box(Modifier.onGloballyPositioned { backdropBars.topEdgePx = it.boundsInRoot().bottom }) {
                    Breadcrumb(navController, container)
                }
                T1dmNavHost(
                    navController,
                    container,
                    startRoute,
                    onNotice = { message ->
                        receiptScope.launch {
                            snackbars.currentSnackbarData?.dismiss()
                            snackbars.showSnackbar(message, duration = SnackbarDuration.Long)
                        }
                    },
                    onUndoable = { message, undo ->
                        receiptScope.launch {
                            haptics.perform(HapticEvent.Commit)
                            snackbars.currentSnackbarData?.dismiss()
                            val result = snackbars.showSnackbar(
                                message,
                                actionLabel = appCtx.getString(R.string.app_log_undo),
                                withDismissAction = true,
                                duration = SnackbarDuration.Long,
                            )
                            if (result == SnackbarResult.ActionPerformed) container.appScope.launch { undo() }
                        }
                    },
                ) { handle ->
                    receiptScope.launch { snackbars.postLogReceipt(container, handle, haptics, appCtx) }
                }
            }
        }
        // Outside the Scaffold on purpose: the arc must paint over the content.
        if (diabetic) NavWheelArc(wheel, wheelMotion, ring, onWheelSelect)
    }
}

private fun modeRoute(diabetic: Boolean) = if (diabetic) "dashboard" else "twin"

/** Stats → Vitals adds resting HR; camera pulse and respiration already chart as scan vitals. */
private val STATS_VITAL_TYPES = listOf(MeasurementType.RESTING_HR)

private val STATS_BODY_TYPES = MeasurementType.entries.filter {
    it != MeasurementType.PULSE && it != MeasurementType.RESPIRATION && it != MeasurementType.RESTING_HR
}

private val HEALTH_MEDS = com.t1dm.feature.health.R.string.health_meds

/** Meals → Daily totals: the last week of local days. */
private const val MEAL_TOTAL_DAYS = 7

/** Every tracker but steps, in Health screen order, with its label. */
private fun trackerRows(): List<Pair<String, Int>> =
    listOf(Trackers.MEDICATIONS to HEALTH_MEDS) + MeasurementType.entries.map { it.key to it.labelRes() }

/** The tracker filter for Health, Stats and the PDF; null (unresolved) shows nothing extra. */
private fun List<MeasurementType>.tracked(on: Set<String>?): List<MeasurementType> = filter { on != null && it.key in on }

/** Turning Record steps on asks for the activity grant first; a refusal leaves it off. */
@Composable
private fun rememberRecordStepsSetter(container: AppContainer): (Boolean) -> Unit {
    val ctx = LocalContext.current
    val ss = container.settingsStore
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) container.appScope.launch { ss.setRecordSteps(true) }
    }
    return { on ->
        when {
            !on -> container.appScope.launch { ss.setRecordSteps(false) }
            ctx.stepsGranted() -> container.appScope.launch { ss.setRecordSteps(true) }
            else -> launcher.launch(STEPS_PERMISSION)
        }
    }
}

private fun startOfToday(): Long =
    java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()

/** Null until the mode is read; a stall yields Twin. */
@Composable
private fun rememberStartRoute(container: AppContainer): String? {
    var route by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        if (route != null) return@LaunchedEffect
        val diabetic = withTimeoutOrNull(HYDRATE_WAIT_MS) { container.settingsStore.diabeticMode.first() }
        route = modeRoute(diabetic == true)
    }
    return route
}

private const val HYDRATE_WAIT_MS = 2_000L

/** Longer side of a capture as the gallery decodes it. */
private const val CAPTURE_VIEW_SIDE = 2048

internal const val CAPTURES_ROUTE = "twin/captures?open={open}&ask={ask}"

/** The gallery opened on [id]; [ask] also opens the analyze prompt on it. */
private fun capturesRoute(id: String, ask: Boolean) = "twin/captures?open=$id" + if (ask) "&ask=$id" else ""

@Composable
private fun OpenStartOnModeChange(navController: NavHostController, container: AppContainer, startRoute: String) {
    var shown by rememberSaveable { mutableStateOf(startRoute == modeRoute(true)) }
    LaunchedEffect(navController) {
        container.settingsStore.diabeticMode.distinctUntilChanged().collect { diabetic ->
            if (diabetic != shown) {
                navController.navigate(modeRoute(diabetic)) {
                    launchSingleTop = true
                    restoreState = true
                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                }
            }
            shown = diabetic
        }
    }
}

/** Partial undo: a Nightscout mirror already sent stays on that host. */
private suspend fun SnackbarHostState.postLogReceipt(
    container: AppContainer,
    handle: LogHandle,
    haptics: T1dmHaptics,
    context: Context,
) {
    haptics.perform(HapticEvent.Commit)
    // showSnackbar suspends until the current one dismisses; undo belongs to the newest.
    currentSnackbarData?.dismiss()
    val result = showSnackbar(
        message = logReceipt(handle).resolve(context),
        actionLabel = context.getString(R.string.app_log_undo),
        withDismissAction = true,
        duration = SnackbarDuration.Long,
    )
    if (result == SnackbarResult.ActionPerformed) {
        container.undoLog(handle)
        showSnackbar(undoReceipt(handle).resolve(context), duration = SnackbarDuration.Long)
    }
}

/** [route] non-null ⇒ tappable to ascend to it. */
internal data class Crumb(val label: UiText, val route: String?) {
    constructor(@StringRes label: Int, route: String?) : this(UiText.res(label), route)
}

/** Most-recent last; final crumb never tappable. [editLabel] names the row an editor is open on. */
internal fun crumbsFor(
    route: String?,
    modelId: String?,
    editLabel: String? = null,
    healthType: String? = null,
): List<Crumb> {
    fun settings(vararg tail: Crumb) = listOf(Crumb(R.string.app_nav_settings, "settings"), *tail)
    val twin = R.string.app_nav_twin
    val cgm = R.string.app_nav_cgm
    val models = R.string.app_nav_models
    val meals = R.string.app_nav_meals
    val builder = R.string.app_crumb_meal_builder
    val insulin = R.string.app_nav_insulin
    val exercise = R.string.app_nav_exercise
    val alarms = R.string.app_crumb_alarms
    fun edit(fallback: Int) = editLabel?.let { UiText.res(R.string.app_crumb_edit_named, it) } ?: UiText.res(fallback)
    return when (route) {
        null, "twin" -> listOf(Crumb(twin, null))
        "twin/scan" -> listOf(Crumb(twin, "twin"), Crumb(R.string.app_crumb_scan, null))
        CAPTURES_ROUTE -> listOf(Crumb(twin, "twin"), Crumb(R.string.app_crumb_captures, null))
        "twin/shoot/{kind}" -> listOf(Crumb(twin, "twin"), Crumb(R.string.app_crumb_scan, null))
        "twin/place/{sensorId}" -> listOf(Crumb(cgm, "cgm"), Crumb(R.string.app_crumb_place, null))
        "dashboard" -> listOf(Crumb(R.string.app_nav_bg, null))
        "circadian" -> listOf(Crumb(R.string.app_crumb_circadian, null))
        "stats" -> listOf(Crumb(R.string.app_nav_stats, null))
        "health" -> listOf(Crumb(R.string.app_nav_health, null))
        "health/{type}" -> listOf(
            Crumb(R.string.app_nav_health, "health"),
            healthType?.let(MeasurementType::forKey)?.let { Crumb(it.labelRes(), null) }
                ?: Crumb(UiText.raw(healthType.orEmpty()), null),
        )
        "meds" -> listOf(Crumb(R.string.app_nav_health, "health"), Crumb(HEALTH_MEDS, null))
        "meds/{id}" -> listOf(
            Crumb(R.string.app_nav_health, "health"),
            Crumb(HEALTH_MEDS, "meds"),
            editLabel?.let { Crumb(UiText.raw(it), null) } ?: Crumb(HEALTH_MEDS, null),
        )
        "meds/{id}/edit" -> listOf(
            Crumb(R.string.app_nav_health, "health"),
            Crumb(HEALTH_MEDS, "meds"),
            Crumb(edit(com.t1dm.feature.health.R.string.meds_add), null),
        )
        "models" -> listOf(Crumb(models, null))
        "models/{modelId}/lora" -> listOf(Crumb(models, "models"), Crumb(R.string.app_crumb_adapters, null))
        "models/{modelId}" -> listOf(
            Crumb(models, "models"),
            Crumb(modelId?.let(UiText::raw) ?: UiText.res(R.string.app_crumb_model), null),
        )
        "meals" -> listOf(Crumb(meals, null))
        "meals/builder" -> listOf(Crumb(meals, "meals"), Crumb(builder, null))
        "meals/builder/meal/{mealId}" -> listOf(
            Crumb(meals, "meals"),
            Crumb(builder, "meals/builder"),
            Crumb(edit(R.string.app_crumb_edit_meal), null),
        )
        "meals/builder/food/{foodId}" -> listOf(
            Crumb(meals, "meals"),
            Crumb(builder, "meals/builder"),
            Crumb(edit(R.string.app_crumb_edit_food), null),
        )
        "insulin" -> listOf(Crumb(insulin, null))
        "insulin/types" -> listOf(Crumb(insulin, "insulin"), Crumb(R.string.app_crumb_insulin_types, null))
        "insulin/bolusCalc" -> listOf(Crumb(insulin, "insulin"), Crumb(R.string.app_crumb_bolus_advisor, null))
        "exercise" -> listOf(Crumb(exercise, null))
        "exercise/{sessionId}" -> listOf(Crumb(exercise, "exercise"), Crumb(R.string.app_crumb_session, null))
        "cgm" -> listOf(Crumb(cgm, null))
        "cgm/log/{sensorId}" -> listOf(Crumb(cgm, "cgm"), Crumb(R.string.app_crumb_log, null))
        "security" -> listOf(Crumb(R.string.app_nav_link, null))
        "backup" -> listOf(Crumb(R.string.app_nav_backup, null))
        "export", "export/{types}" -> settings(Crumb(com.t1dm.feature.settings.R.string.settings_data_export_label, null))
        "report" -> settings(Crumb(com.t1dm.feature.settings.R.string.settings_data_report_label, null))
        "logs" -> listOf(Crumb(R.string.app_nav_logs, null))
        "settings" -> listOf(Crumb(R.string.app_nav_settings, null))
        "about" -> settings(Crumb(R.string.app_crumb_about, null))
        "settings/display" -> settings(Crumb(R.string.app_crumb_display, null))
        "settings/graph" -> settings(Crumb(R.string.app_crumb_graph, null))
        "settings/games" -> settings(Crumb(R.string.app_crumb_games, null))
        "settings/alarms" -> settings(Crumb(alarms, "settings"), Crumb(R.string.app_crumb_thresholds, null))
        "settings/signal" -> settings(Crumb(alarms, "settings"), Crumb(R.string.app_crumb_signal, null))
        "settings/alerts" -> settings(Crumb(R.string.app_crumb_sound, null))
        "settings/forecast" -> settings(Crumb(R.string.app_crumb_forecast, null))
        "settings/temperature" -> settings(Crumb(alarms, "settings"), Crumb(R.string.app_crumb_device_heat, null))
        "settings/calculator" -> settings(Crumb(R.string.app_crumb_bolus_calculator, null))
        "settings/curves" -> settings(Crumb(R.string.app_crumb_curves, null))
        "settings/cgm" -> settings(Crumb(R.string.app_crumb_cgm_source, null))
        "settings/nightscout" -> settings(Crumb(UiText.raw("Nightscout"), null))
        "settings/link" -> settings(Crumb(R.string.app_nav_link, null))
        "settings/polyphemus" -> settings(Crumb(R.string.app_crumb_polyphemus, null))
        "settings/power" -> settings(Crumb(R.string.app_crumb_low_power, null))
        "settings/background" -> settings(Crumb(R.string.app_crumb_background, null))
        "settings/privacy" -> settings(Crumb(R.string.app_crumb_privacy, null))
        "settings/permissions" -> settings(Crumb(R.string.app_crumb_permissions, null))
        "settings/trackers" -> settings(Crumb(R.string.app_crumb_trackers, null))
        "settings/data" -> settings(Crumb(R.string.app_crumb_reset, null))
        "settings/biohacker" -> settings(Crumb(R.string.app_crumb_biohacker_mode, null))
        else -> listOf(Crumb(UiText.raw(route), null))
    }
}

/** settings has no route, only SettingsScreenKey; mapping sits beside crumbsFor so tests agree. */
internal fun settingsRouteFor(screen: SettingsScreenKey): String = when (screen) {
    SettingsScreenKey.ROOT -> "settings"
    SettingsScreenKey.DISPLAY -> "settings/display"
    SettingsScreenKey.GRAPH -> "settings/graph"
    SettingsScreenKey.GAMES -> "settings/games"
    SettingsScreenKey.ALARM_THRESHOLDS -> "settings/alarms"
    SettingsScreenKey.SIGNAL -> "settings/signal"
    SettingsScreenKey.ALERTS -> "settings/alerts"
    SettingsScreenKey.DEVICE_TEMP -> "settings/temperature"
    SettingsScreenKey.FORECAST -> "settings/forecast"
    SettingsScreenKey.CALCULATOR -> "settings/calculator"
    SettingsScreenKey.CURVES -> "settings/curves"
    SettingsScreenKey.MODELS -> "models"
    SettingsScreenKey.CGM -> "settings/cgm"
    SettingsScreenKey.NIGHTSCOUT -> "settings/nightscout"
    SettingsScreenKey.LINK -> "settings/link"
    SettingsScreenKey.POLYPHEMUS -> "settings/polyphemus"
    SettingsScreenKey.POWER -> "settings/power"
    SettingsScreenKey.BACKGROUND -> "settings/background"
    SettingsScreenKey.PRIVACY -> "settings/privacy"
    SettingsScreenKey.PERMISSIONS -> "settings/permissions"
    SettingsScreenKey.TRACKERS -> "settings/trackers"
    SettingsScreenKey.DATA -> "settings/data"
    SettingsScreenKey.BACKUP -> "backup"
    SettingsScreenKey.ABOUT -> "about"
    SettingsScreenKey.BIOHACKER_MODE -> "settings/biohacker"
}

/** Fires once: guards press + observed-gone both firing; popBackStack returns before teardown. */
@Composable
private fun rememberSingleAscent(navController: NavHostController): () -> Unit {
    var spent by remember { mutableStateOf(false) }
    return remember(navController) {
        {
            if (!spent) {
                spent = true
                if (!navController.popBackStack()) navController.navigate("meals/builder")
            }
        }
    }
}

/** Null: not yet emitted, or row gone. Scoped to two routes since savedMeals costs a query/meal. */
@Composable
private fun editedRowName(
    container: AppContainer,
    route: String?,
    mealId: Long?,
    foodId: Long?,
    medId: Long?,
): String? = when {
    route == "meals/builder/meal/{mealId}" && mealId != null -> {
        val meals by container.savedMeals.collectAsState(emptyList())
        meals.firstOrNull { it.id == mealId }?.name
    }
    route == "meals/builder/food/{foodId}" && foodId != null -> {
        val foods by container.customFoods.collectAsState(emptyList())
        foods.firstOrNull { it.id == foodId }?.name
    }
    (route == "meds/{id}" || route == "meds/{id}/edit") && medId != null -> {
        val meds by container.medications.collectAsState(emptyList())
        meds.firstOrNull { it.id == medId }?.name
    }
    else -> null
}

@Composable
private fun Breadcrumb(navController: NavHostController, container: AppContainer) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val route = backStackEntry?.destination?.route
    val modelId = backStackEntry?.arguments?.getString("modelId")
    val editLabel = editedRowName(
        container = container,
        route = route,
        mealId = backStackEntry?.arguments?.getString("mealId")?.toLongOrNull(),
        foodId = backStackEntry?.arguments?.getString("foodId")?.toLongOrNull(),
        medId = backStackEntry?.arguments?.getString("id")?.toLongOrNull(),
    )
    val healthType = backStackEntry?.arguments?.getString("type")
    val crumbs = remember(route, modelId, editLabel, healthType) { crumbsFor(route, modelId, editLabel, healthType) }
    val crumbLabels = crumbs.map { it.label.text() }
    val cs = MaterialTheme.colorScheme
    val glance by container.glanceReadings.collectAsState(GlanceReadings.EMPTY to null)
    val readings = glance.first
    val biohacker = LocalBiohackerMode.current
    val inference by container.inferenceState.collectAsState(InferenceState())
    // A flow, not the @Volatile snapshot: a Settings edit has to invalidate this composition.
    val alarmCfg by container.alarmConfigFlow.collectAsState()
    // ADAPTIVE only republishes InferenceState on a reading; this tick keeps STABLE from pinning.
    val nowMs by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(CHROME_TICK_MS)
        }
    }
    val readingAgeMs = readings.latest?.rxWallMs?.let { (nowMs - it).coerceAtLeast(0L) }
    val status = remember(inference, alarmCfg, readingAgeMs, readings.lastMeasured) {
        BgGlanceComputer.status(
            inference, alarmCfg.thresholds, container.alarmFanEdges, nowMs, readingAgeMs, STALE_MIN,
            readings.lastMeasured,
        )
    }
    val animationsOn = LocalAnimationsEnabled.current
    val trailScroll = rememberScrollState()
    val trailWidth = crumbTrailWidth(crumbLabels)
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier
                    .weight(1f)
                    .then(
                        if (animationsOn) Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        else Modifier.horizontalScroll(trailScroll),
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CRUMB_GAP),
            ) {
                crumbs.forEachIndexed { i, crumb ->
                    if (i > 0) {
                        Text(">", style = MaterialTheme.typography.titleMedium, color = cs.onSurfaceVariant)
                    }
                    val isLast = i == crumbs.lastIndex
                    Text(
                        crumbLabels[i],
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (isLast) FontWeight.Bold else FontWeight.Normal,
                        color = when {
                            isLast -> cs.onSurface
                            crumb.route != null -> cs.primary
                            else -> cs.onSurfaceVariant
                        },
                        maxLines = 1,
                        modifier = if (!isLast && crumb.route != null) {
                            Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .hapticClickable(HapticEvent.NavSwitch) {
                                    if (!navController.popBackStack(crumb.route, inclusive = false)) {
                                        navController.navigate(crumb.route) { launchSingleTop = true }
                                    }
                                }
                                .padding(horizontal = CRUMB_H_PAD, vertical = 8.dp)
                        } else {
                            Modifier.padding(horizontal = CRUMB_H_PAD, vertical = 8.dp)
                        },
                    )
                }
            }
            GlycemicStatusBadge(status, status.text(nowMs))
            if (biohacker) {
                Icon(
                    painter = painterResource(R.drawable.ic_biohacker),
                    contentDescription = stringResource(R.string.app_crumb_biohacker_mode),
                    tint = Color.Unspecified,
                    modifier = Modifier.padding(start = 8.dp).size(20.dp),
                )
            }
        }
        // Centred on the bar, not on what the trail leaves: it yields rather than drift.
        if (trailWidth <= maxWidth / 2 - EYE_SIZE / 2 - CRUMB_GAP) {
            PolyphemusEye(EYE_SIZE, distressed = status is GlyStatus.Void, Modifier.align(Alignment.Center))
        }
    }
}

private val CRUMB_H_PAD = 8.dp
private val CRUMB_GAP = 4.dp
private val EYE_SIZE = 36.dp

/** Shared by the arrow and the R/S beneath it, so the two centre on one axis. */
private val TREND_COL_W = 28.dp

/** Laid-out width of the whole trail, so the centred clock can yield before the two meet. */
@Composable
private fun crumbTrailWidth(crumbs: List<String>): Dp {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.titleMedium
    val density = LocalDensity.current
    return remember(crumbs, style, density) {
        if (crumbs.isEmpty()) return@remember 0.dp
        var px = 0
        crumbs.forEachIndexed { i, crumb ->
            if (i > 0) px += measurer.measure(">", style).size.width
            val weight = if (i == crumbs.lastIndex) FontWeight.Bold else FontWeight.Normal
            px += measurer.measure(crumb, style.copy(fontWeight = weight)).size.width
        }
        val gaps = 2 * crumbs.size - 2
        with(density) { px.toDp() } + CRUMB_H_PAD * 2 * crumbs.size + CRUMB_GAP * gaps
    }
}

/** How often the chrome re-judges freshness: fast enough that a stale badge is not stale advice. */
private const val CHROME_TICK_MS = 20_000L

private const val CGM_LOG_REFRESH_MS = 300L

private const val LOG_PAGE_ROWS = 20

/** [start]: position of the first of [entries] in the whole log, from 0. */
private data class LogPage(val start: Int, val entries: List<LoggedEntry>, val hasNext: Boolean)

private val EMPTY_LOG_PAGE = LogPage(0, emptyList(), false)

/** First entry doubles as the label for an unknown key, which the store reads as Kovatchev. */
private val CALC_OBJECTIVES = listOf(
    SettingsStore.OBJ_KOVATCHEV to R.string.app_calc_objective_kovatchev,
    SettingsStore.OBJ_MIN_TOR to R.string.app_calc_objective_min_tor,
    SettingsStore.OBJ_HIT_TARGET to R.string.app_calc_objective_hit_target,
)

@Composable
private fun GlyStatus.text(nowMs: Long): String = when (this) {
    GlyStatus.Stable -> stringResource(R.string.app_gly_stable)
    GlyStatus.Unsure -> stringResource(R.string.app_gly_unsure)
    is GlyStatus.Excursion -> stringResource(
        if (kind == PredictiveCrossing.Kind.HYPO) R.string.app_gly_hypo_in else R.string.app_gly_hyper_in,
        ((atMs - nowMs) / 60_000L).coerceAtLeast(0L),
    )
    is GlyStatus.Now -> stringResource(
        if (kind == PredictiveCrossing.Kind.HYPO) R.string.app_gly_hypo_now else R.string.app_gly_hyper_now,
    )
    is GlyStatus.Void -> stringResource(R.string.app_gly_void)
}

@Composable
private fun GlycemicStatusBadge(status: GlyStatus, text: String) {
    val animationsOn = LocalAnimationsEnabled.current
    val ctx = LocalContext.current
    val color = when (status) {
        is GlyStatus.Stable -> LocalT1dmSemantics.current.inRange
        is GlyStatus.Unsure -> MaterialTheme.colorScheme.onSurface
        is GlyStatus.Excursion, is GlyStatus.Now -> MaterialTheme.colorScheme.error
        is GlyStatus.Void -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val periodMs = when (status) {
        is GlyStatus.Stable -> 2600
        is GlyStatus.Unsure -> 0
        is GlyStatus.Excursion, is GlyStatus.Now -> 700
        is GlyStatus.Void -> 0
    }
    val floor = if (status is GlyStatus.Excursion || status is GlyStatus.Now) 0.35f else 0.8f
    // HELD not unwrapped: reading .value here would recompose this row every frame; see Pulse.kt.
    val alphaState = if (animationsOn && periodMs > 0) {
        val transition = rememberInfiniteTransition(label = "status")
        transition.animateFloat(
            initialValue = 1f,
            targetValue = floor,
            animationSpec = infiniteRepeatable(tween(periodMs), RepeatMode.Reverse),
            label = "statusAlpha",
        )
    } else null
    val mod = if (status is GlyStatus.Void) {
        Modifier
            .clip(RoundedCornerShape(6.dp))
            // Warn, not tap: the answer is always a refusal.
            .hapticClickable(HapticEvent.Warn) {
                android.widget.Toast.makeText(ctx, status.reason.resolve(ctx), android.widget.Toast.LENGTH_LONG).show()
            }
            .padding(horizontal = 8.dp, vertical = 4.dp)
    } else {
        Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
    }
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = color,
        maxLines = 1,
        modifier = if (alphaState != null) {
            mod.graphicsLayer { alpha = alphaState.value }
        } else {
            mod
        },
    )
}

/** Past STALE_MIN the arrow drops, value reddens; a rate-less source draws no arrow, never FLAT. */
@Composable
private fun T1dmBottomBar(
    navController: NavHostController,
    container: AppContainer,
    diabetic: Boolean,
    ring: List<Destination>,
    wheel: NavWheelState,
    motion: NavWheelMotion,
    onWheelSelect: (Int) -> Unit,
) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val current = backStackEntry?.destination?.route
    val cs = MaterialTheme.colorScheme
    val reading by container.latestReading.collectAsState(null)
    val unit by container.statsRepository.unitSpace.collectAsState(UnitSpace.MgDl)
    // Viewed vs authoritative sets ColorScheme.tertiary; label is pre-resolved, privacy-filtered.
    val sourceLabel by container.viewedSourceLabel.collectAsState(null)
    val sourceSerial by container.viewedSourceSerial.collectAsState(null)
    val sourceStatus by container.viewedStatus.collectAsState(CgmSourceStatus.Idle)
    val viewingOther by container.viewingNonAuthoritative.collectAsState(false)
    // The chip's own reading, so its name and its signal bars describe the same sensor.
    val viewedReading by container.viewedReading.collectAsState(null)
    val viewedLinkRssi by container.viewedLinkRssi.collectAsState(null)
    val direction by container.viewedDirection.collectAsState(null)

    // reading stays authoritative: what the alarm engine, statistics, dose calc and wire read.
    val shown = if (viewingOther) viewedReading else reading

    // Fast while the reading is young so the chip counts seconds; coarse after, on every screen.
    val rxWallMs = shown?.rxWallMs
    val nowMs by produceState(System.currentTimeMillis(), rxWallMs) {
        while (true) {
            value = System.currentTimeMillis()
            delay(if (rxWallMs != null && (value - rxWallMs) in 0..60_000L) 1_000L else CHROME_TICK_MS)
        }
    }
    val ageMs = rxWallMs?.let { (nowMs - it).coerceAtLeast(0L) }
    val stale = ageMs == null || ageMs > STALE_MIN * 60_000L
    val shownDirection = direction.takeUnless { stale }

    // No Surface: it clips; the glow and pointer both reach past the bar. Colour set here instead.
    CompositionLocalProvider(LocalContentColor provides cs.onSurface) {
        Row(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 28sp, not displaySmall's 36: a signed risk value plus the icon overruns 132dp.
            val bgStyle = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold)
            val bgText = BgFormat.valueSignAligned(shown?.bgMgdl, unit)
            if (!diabetic) {
                NavStrip(ring, current, onWheelSelect, Modifier.weight(1f))
            } else {
                Column(
                    Modifier
                        // Equal to the sensor panel, or the puck between them leaves the centre.
                        .weight(1f)
                        .hapticClickable(HapticEvent.SegmentTick) {
                            container.setUnitSpace(UnitSpace.entries[(unit.ordinal + 1) % UnitSpace.entries.size])
                        }
                        // Clearance from the puck.
                        .padding(end = 12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = bgText,
                            style = bgStyle,
                            // Order matters: STALE wins over the off-the-believed-sensor tint.
                            color = when {
                                stale -> cs.error
                                viewingOther -> cs.tertiary
                                else -> Color.Unspecified
                            },
                            maxLines = 1,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = BgFormat.arrow(shownDirection?.trend),
                            style = MaterialTheme.typography.headlineSmall,
                            color = if (viewingOther) cs.tertiary else Color.Unspecified,
                            maxLines = 1,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.width(TREND_COL_W),
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = BgFormat.unitLabel(unit).text() + (shown?.let { readingSuffix(it) } ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = when {
                                stale -> cs.error
                                viewingOther -> cs.tertiary
                                else -> cs.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            // Under the first digit: this line is narrower than the value's.
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = leadGlyphWidth(bgText, bgStyle)),
                        )
                        Text(
                            text = shownDirection?.let {
                                stringResource(if (it.reported) R.string.app_trend_reported else R.string.app_trend_fitted)
                            } ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.width(TREND_COL_W),
                        )
                    }
                }
                NavWheelPuck(wheel, motion, ring, current, onWheelSelect)
                SensorPanel(
                    Modifier.weight(1f),
                    sourceLabel = sourceLabel,
                    sourceSerial = sourceSerial,
                    // Held link first; stored RSSI is the ADVERTISEMENT fallback, only while fresh.
                    rssi = viewedLinkRssi ?: viewedReading?.rssi?.takeUnless { stale },
                    status = sourceStatus,
                    ageMs = ageMs,
                    stale = stale,
                    viewingOther = viewingOther,
                    onCycle = container::cycleViewedSource,
                )
            }
        }
    }
}

/** Width of [text]'s first glyph, measured against a digit: a lone space measures zero. */
@Composable
private fun leadGlyphWidth(text: String, style: TextStyle): Dp {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val lead = text.take(1)
    return remember(lead, style, density) {
        if (lead.isEmpty()) {
            0.dp
        } else {
            with(density) {
                (measurer.measure(lead + "0", style).size.width - measurer.measure("0", style).size.width).toDp()
            }
        }
    }
}

/** Unlabelled reads as measured. */
@Composable
private fun readingSuffix(r: CgmReading): String = when {
    r.flag == ReadingFlag.WARMUP -> stringResource(R.string.app_reading_suffix_warmup)
    r.provenance == ReadingProvenance.INTERPOLATED -> stringResource(R.string.app_reading_suffix_interpolated)
    else -> ""
}

/** Name, serial, signal, then state and reading age. Tapping anywhere steps to the next sensor. */
@Composable
private fun SensorPanel(
    modifier: Modifier,
    sourceLabel: String?,
    sourceSerial: String?,
    rssi: Int?,
    status: CgmSourceStatus,
    ageMs: Long?,
    stale: Boolean,
    viewingOther: Boolean,
    onCycle: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val tint = if (viewingOther) cs.tertiary else Color.Unspecified
    val muted = cs.onSurface.copy(alpha = 0.7f)
    Column(
        modifier.hapticClickable(HapticEvent.NavSwitch) { onCycle() },
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = sourceLabel ?: stringResource(R.string.app_no_source),
            style = MaterialTheme.typography.titleMedium,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = sourceSerial ?: "-",
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = LocalT1dmFonts.current.mono,
            color = if (viewingOther) cs.tertiary else muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // Em dash, not a zero: no held link and no fresh advert is an unknown, not a floor.
        if (rssi == null) {
            Text("-", style = MaterialTheme.typography.bodyMedium, color = muted)
        } else {
            SignalBars(rssi)
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            CgmStatusIcon(status)
            ageMs?.let { LastReadingChip(it, stale) }
        }
    }
}

/** Age from rxWallMs, pre grid-snap; this line alone carries freshness. */
@Composable
private fun LastReadingChip(ageMs: Long, stale: Boolean) {
    Text(
        formatReadingAge(ageMs),
        style = MaterialTheme.typography.bodyMedium,
        // Wrapping here would grow the bottomBar slot and move the content inset with it.
        maxLines = 1,
        softWrap = false,
        // Monospace so the per-second tick does not shift the chip.
        fontFamily = LocalT1dmFonts.current.mono,
        color = if (stale) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
        },
    )
}

/** Space-padded to a constant 7 monospace columns; coarse past the hour so the row cannot grow. */
@Composable
private fun formatReadingAge(ms: Long): String {
    val s = ms / 1000
    return when {
        s < 60 -> stringResource(R.string.app_reading_age_s, s)
        s < 3600 -> stringResource(R.string.app_reading_age_m, s / 60)
        s < 86_400 -> stringResource(R.string.app_reading_age_h, s / 3600)
        else -> stringResource(R.string.app_reading_age_d, s / 86_400)
    }
}

/** A ticker not a cycle key: lastCycleTsMs stops on the same paths that stop forecasts. */
@Composable
private fun Libre3Provision(container: AppContainer, name: String, onDismiss: () -> Unit) {
    com.t1dm.app.cgm.Libre3ProvisionSheet(
        name = name,
        onDismiss = onDismiss,
        prefs = { container.libre3AccountPrefs() },
        onPersist = { accountId, regionName -> container.setLibre3AccountPrefs(accountId, regionName) },
        provision = { accountId, region, link -> container.provisionLibre3Sensor(accountId, region, link) },
    )
}

@Composable
private fun rememberSensitivity(container: AppContainer): SensitivityEstimate? {
    val sensitivity by container.sensitivity.collectAsState()
    LaunchedEffect(Unit) {
        while (isActive) {
            container.refreshSensitivityIfStale()
            kotlinx.coroutines.delay(60_000)
        }
    }
    return sensitivity
}

/** Up=Meals, down=Insulin; also checks predictive, which self-suppresses under CRITICAL alarms. */
@Composable
private fun VolumeKeyShortcuts(
    navController: NavHostController,
    container: AppContainer,
    haptics: T1dmHaptics,
) {
    val activity = LocalContext.current.findMainActivity() ?: return
    val enabled by container.settingsStore.volumeNavEnabled.collectAsState(true)
    val alarm by container.alarmState.collectAsState()
    val predictive by container.predictiveAlertRaised.collectAsState()
    val announcing = alarm.isActive || predictive
    DisposableEffect(activity, navController, haptics, enabled, announcing) {
        activity.volumeShortcut = shortcut@{ up ->
            if (!enabled || announcing) return@shortcut false
            haptics.perform(HapticEvent.NavSwitch)
            navController.navigate(if (up) "meals" else "insulin") {
                launchSingleTop = true
                restoreState = true
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            }
            true
        }
        onDispose { activity.volumeShortcut = null }
    }
}

/** Not `LocalActivity`: activity-compose is pinned at 1.9.3 here. */
private tailrec fun Context.findMainActivity(): MainActivity? = when (this) {
    is MainActivity -> this
    is ContextWrapper -> baseContext.findMainActivity()
    else -> null
}

/** [onNotice] posts a bare line with no action: a write with no row left to offer an Undo on. */
@Composable
private fun T1dmNavHost(
    navController: NavHostController,
    container: AppContainer,
    startRoute: String,
    onNotice: (String) -> Unit,
    onUndoable: (String, suspend () -> Unit) -> Unit,
    onLogged: (LogHandle) -> Unit,
) {
    val animationsOn = LocalAnimationsEnabled.current
    val navHaptics = LocalT1dmHaptics.current
    // Not a route argument: crumbsFor matches route literals; an arg would replay pulse on Back.
    val settingsFocus = remember { SettingsFocusController() }
    // Not route arguments either; null tab follows the mode.
    var statsTab by rememberSaveable { mutableStateOf<StatsTab?>(null) }
    var twinRange by rememberSaveable { mutableStateOf(TwinRange.ALL) }
    // An About easter egg's game, held until the dashboard takes it.
    var gameRequest by remember { mutableStateOf<GameKind?>(null) }
    val openGame: (GameKind) -> Unit = { kind ->
        gameRequest = kind
        container.appScope.launch { container.settingsStore.setGamesFound() }
        navController.navigate("dashboard") {
            launchSingleTop = true
            restoreState = true
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
        }
    }
    CompositionLocalProvider(LocalSettingsFocus provides settingsFocus) {
    NavHost(
        navController = navController,
        startDestination = startRoute,
        enterTransition = { navEnter(animationsOn) },
        exitTransition = { navExit(animationsOn) },
        popEnterTransition = { navEnter(animationsOn) },
        popExitTransition = { navExit(animationsOn) },
    ) {
        composable("dashboard") {
            val scope = rememberCoroutineScope()
            val readings by container.dashboardReadings.collectAsState(emptyList())
            val historyFloorMs by container.historyFloorMs.collectAsState(null)
            val inference by container.inferenceState.collectAsState(InferenceState())
            val iobCob by container.iobCob.collectAsState()
            val range by container.graphRange.collectAsState(com.t1dm.data.settings.BgRange.DEFAULT)
            val windowHours by container.graphWindowHours.collectAsState(6)
            val reachability by container.bgReachability.collectAsState(null)
            val tempUnit by container.temperatureUnit.collectAsState(com.t1dm.core.model.TempUnit.CELSIUS)
            val deviceTempC by produceState<Double?>(null) {
                while (true) {
                    value = withContext(container.dispatchers.io) { container.readDeviceTempC() }
                    kotlinx.coroutines.delay(30_000)
                }
            }
            val stepsToday by produceState<Int?>(null) {
                while (true) {
                    value = withContext(container.dispatchers.io) { runCatching { container.stepsToday() }.getOrNull() }
                    kotlinx.coroutines.delay(30_000)
                }
            }
            // Display-only: never reaches alerts or dosing.
            val rolled by container.rolledForecast.collectAsState()
            val rollComputing by container.rollComputing.collectAsState()
            val pulses by container.bgPulses.collectAsState(null)
            val sensorExpiry by container.sensorExpiryMs.collectAsState(null)
            // Non-null only while the active sensor is warming up.
            val sensorWarmupEnd by container.sensorWarmupEndMs.collectAsState(null)
            val lowPowerActive by container.lowPowerActive.collectAsState(false)
            val forecastMode by container.settingsStore.forecastMode.collectAsState(SettingsStore.FORECAST_MODE_ADAPTIVE)
            val forecastPeriod by container.settingsStore.forecastPeriodMin.collectAsState(SettingsStore.DEFAULT_FORECAST_PERIOD_MIN)
            // A disabled gate passes null, so the chip keeps its neutral colour.
            val thermalGateOn by container.thermalGateEnabled.collectAsState(SettingsStore.DEFAULT_THERMAL_ON)
            val thermalMaxC by container.inferenceMaxTempC.collectAsState(SettingsStore.DEFAULT_MAX_TEMP_C)
            val thermalWarn by container.thermalWarnMarginC.collectAsState(SettingsStore.DEFAULT_WARN_MARGIN_C)
            val storedUnit by container.statsRepository.unitSpace.collectAsState(null)
            val glucoseUnit = storedUnit ?: UnitSpace.MgDl
            // INFERENCE.md §7.1: also passed as value, else memoized lambda goes stale on edit.
            val savgolWindow by container.savgolWindow.collectAsState(SettingsStore.DEFAULT_SAVGOL_WINDOW)
            // Memoised: container is Compose-unstable, so an inline lambda re-runs FFI smoothing.
            val smoothMgdl = remember(savgolWindow) {
                { arr: DoubleArray ->
                    container.nativeCore.causalSmooth(arr.toList(), 20.0, 500.0, savgolWindow).toDoubleArray()
                }
            }
            val paintStrokes by container.paintStrokes.collectAsState(emptyList())
            val logEntries by container.loggedEntries.collectAsState(emptyList())
            val insulins by container.insulinChoices.collectAsState(emptyList())
            // §8.4: remembered against the map, so identity changes exactly when a fit lands.
            val bandCalibrations by container.bandCalibrations.collectAsState()
            val calibrateBands: (ModelPrediction) -> List<Double>? = remember(bandCalibrations) {
                { p ->
                    container.calibratedBands(
                        bandCalibrations,
                        p.modelId,
                        p.bandsMgdl,
                        p.horizonSteps,
                        p.nQuantiles,
                    )
                }
            }
            val calibrateFans: (String, () -> List<Double>, Int, Int) -> List<Double>? =
                remember(bandCalibrations) {
                    { modelId, fans, steps, nq ->
                        container.calibratedFanBatch(bandCalibrations, modelId, fans, steps, nq)
                    }
                }
            val sensitivity = rememberSensitivity(container)
            // Each sensor shows its own fan (§7); the band correction is the authoritative one's.
            val viewingOther by container.viewingNonAuthoritative.collectAsState(false)
            val viewedSourceKey by container.viewedSourceKey.collectAsState(null)
            val shownPredictions = if (viewingOther) {
                viewedSourceKey?.let { inference.otherPredictions[it] }.orEmpty()
            } else {
                inference.predictions
            }
            val hindsightIn = remember(viewedSourceKey) {
                val source = viewedSourceKey?.let(::CgmSourceId)
                val fetch: suspend (String, Long, Long) -> List<ModelPrediction> = { modelId, fromMs, toMs ->
                    source?.let { container.repository.predictionsForModelInRange(modelId, it, fromMs, toMs) }.orEmpty()
                }
                fetch
            }
            // Null until both load, so the mg/dL placeholder on entry does not dissolve.
            val swapKey = storedUnit?.let { u -> viewedSourceKey?.let { it to u } }
            // Else the authoritative fan: a sensor still warming up must not move the trace.
            val forecastEndMs = (shownPredictions.firstOrNull { it.selected } ?: inference.selectedPrediction)
                ?.takeIf { it.horizonSteps > 0 }
                ?.displayed()
                ?.let { it.anchorTsMs + it.horizonSteps * it.stepMs }
            // maskControls is null until something has been measured, hiding the gesture.
            val maskNote by container.panelMaskNote.collectAsState()
            val bgEditDepth by container.bgEditDepth.collectAsState()
            var maskControls by remember { mutableStateOf<MaskControls?>(null) }
            // Keyed on the newest reading: a cut can remove the last measurement.
            LaunchedEffect(readings.lastOrNull()?.tsMs) {
                maskControls = runCatching { container.maskControls() }.getOrNull()
            }
            val zooModels by container.zooController.models.collectAsState()
            val tapeModels = remember(zooModels, inference.running) {
                zooModels.map { it.id } + inference.running.map { it.modelId }
            }
            DashboardScreen(
                readings = readings,
                swapKey = swapKey,
                unit = glucoseUnit,
                thresholds = container.alarmConfig.thresholds,
                predictions = shownPredictions,
                kovatchevF = container.nativeCore::kovatchevF,
                kovatchevFClinicalBatch = container.nativeCore::kovatchevFClinicalBatch,
                calibrateBands = if (viewingOther) null else calibrateBands,
                calibrateFans = if (viewingOther) null else calibrateFans,
                iobCob = iobCob,
                sensitivity = sensitivity,
                curveChannels = container::dashboardOverlayChannels,
                stepSeries = container::dashboardStepSeries,
                logEntries = logEntries,
                insulins = insulins,
                onEditLog = { entry, edit ->
                    container.appScope.launch { container.applyLogEdit(entry, edit) }
                },
                onDeleteLog = { entry ->
                    container.appScope.launch { container.deleteLoggedEntry(entry) }
                },
                maskControls = if (viewingOther) null else maskControls,
                maskNote = maskNote?.text(),
                onCutBg = container::cutBgRange,
                onUndoBgEdit = container::undoBgEdit,
                canUndoBgEdit = bgEditDepth > 0,
                historyFloorMs = historyFloorMs,
                onExtendHistory = container::extendHistoryBackTo,
                forecastEndMs = forecastEndMs,
                warmup = inference.warmup,
                rangeMinMgdl = range.minMgdl,
                rangeMaxMgdl = range.maxMgdl,
                initialWindowHours = windowHours,
                onSetWindowHours = { h -> scope.launch { container.setGraphWindowHours(h) } },
                reachability = reachability,
                pulses = pulses,
                deviceTempC = deviceTempC,
                temperatureUnit = tempUnit,
                stepsToday = stepsToday,
                sensorExpiryMs = sensorExpiry,
                sensorWarmupEndMs = sensorWarmupEnd,
                circadianTime = inference.circadianTime,
                circadianAnchorMs = inference.circadianAnchorMs,
                smoothMgdl = smoothMgdl,
                smoothingWindow = savgolWindow,
                // Withheld with the fan, and for the same reason; the control goes with it.
                rolledForecast = if (viewingOther) null else rolled,
                rollComputing = if (viewingOther) false else rollComputing,
                onRoll = if (viewingOther) null else ({ hours: Double -> container.requestRollForDisplay(hours) }),
                onClearRoll = { container.clearRoll() },
                lowPowerActive = lowPowerActive,
                forecastAdaptive = forecastMode == SettingsStore.FORECAST_MODE_ADAPTIVE,
                forecastPeriodMin = forecastPeriod,
                thermalThresholdC = if (thermalGateOn) thermalMaxC else null,
                thermalWarnMarginC = thermalWarn,
                paintStrokes = paintStrokes,
                onAddPaintStroke = container::addPaintStroke,
                onDeletePaintStroke = container::deletePaintStroke,
                hindsightIn = hindsightIn,
                gameSlot = { m, kind, spanMin, clock, ready, exit ->
                    DashboardGamePanel(container, m, kind, spanMin, clock, ready, exit, range, paintStrokes)
                },
                gameRequest = gameRequest,
                onGameRequestTaken = { gameRequest = null },
                // Previews read the authoritative sensor only, so another sensor hides the tape.
                tapeModels = if (viewingOther) emptyList() else tapeModels,
                selectedModelId = inference.selectedModelId,
                previewForecast = container::previewForecast,
                onCommitModel = { id ->
                    scope.launch {
                        container.selectModel(id)
                        container.refreshSensitivityIfStale()
                    }
                },
            )
        }
        composable("twin") {
            val scans by container.twinScans.collectAsState(null)
            val overrides by container.twinOverrides.collectAsState(null)
            val sensors by container.twinSensors.collectAsState(emptyList())
            val lossMin by container.settingsStore.lossMin.collectAsState(20)
            val runScores by container.twinRunScores.collectAsState(emptyList())
            val runName by container.twinRunName.collectAsState(RUN_NAME_DEFAULT)
            val run = remember {
                TwinRun(
                    container.nativeCore::createRunWorld,
                    container.nativeCore::runSound,
                    container.nativeCore::runSong,
                    container.twinRunBoard,
                )
            }
            val runMusic by container.settingsStore.runMusic.collectAsState(true)
            val runEffects by container.settingsStore.runEffects.collectAsState(true)
            val runStats by container.settingsStore.runStats.collectAsState(false)
            // Unloaded would read as no scan, and the body would morph in from neutral.
            val loaded = scans ?: return@composable
            TwinScreen(
                sensors = sensors,
                staleAfterMs = lossMin * 60_000L,
                latest = loaded.lastOrNull(),
                overrides = overrides ?: return@composable,
                onScan = { navController.navigate("twin/scan") { launchSingleTop = true } },
                onOverride = container::setTwinOverride,
                onResetOverrides = container::clearTwinOverrides,
                onScanEye = { navController.navigate("twin/shoot/eye") { launchSingleTop = true } },
                onScanSkin = { navController.navigate("twin/shoot/skin") { launchSingleTop = true } },
                onCaptures = { navController.navigate("twin/captures") { launchSingleTop = true } },
                run = run,
                runScores = runScores,
                runName = runName,
                onRunScore = container::addTwinRunScore,
                runPrefs = RunPrefs(runMusic, runEffects, runStats),
            )
        }
        composable(
            CAPTURES_ROUTE,
            arguments = listOf("open", "ask").map { name ->
                navArgument(name) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            },
        ) { entry ->
            val ss = container.settingsStore
            val ctl = container.analyzeController
            val store = container.captureStore
            val state by ctl.state.collectAsState()
            val enabled by ss.analyze.collectAsState(false)
            val offline by ss.offline.collectAsState(false)
            val url by ss.analyzeUrl.collectAsState(null)
            val cleartext by ss.analyzeCleartext.collectAsState(false)
            val items by store.items.collectAsState()
            LaunchedEffect(Unit) { store.load() }
            LaunchedEffect(enabled, offline, url) { if (enabled && !offline && url != null) ctl.refresh() }
            val list = items ?: return@composable
            CapturesScreen(
                captures = list,
                state = state,
                gate = AnalyzeGate(enabled, offline, url, cleartext),
                openId = entry.arguments?.getString("open"),
                askId = entry.arguments?.getString("ask"),
                actions = CapturesActions(
                    thumb = store::thumb,
                    image = { c -> store.image(c, CAPTURE_VIEW_SIDE) },
                    delete = { ids -> container.appScope.launch { store.delete(ids) } },
                    runFace = { c, cov ->
                        container.appScope.launch { runCatching { store.photo(c) }.onSuccess { ctl.runFace(it, cov, c.id) } }
                    },
                    runSpecialist = { c, skin ->
                        container.appScope.launch {
                            runCatching { store.photo(c) }.onSuccess { ctl.runSpecialist(c.kind.model, it, c.kind.modality, skin, c.id) }
                        }
                    },
                    cancel = ctl::cancel,
                    dismiss = ctl::dismiss,
                    openSettings = { navController.navigate("settings/polyphemus") { launchSingleTop = true } },
                    connect = { u, plain, code ->
                        ss.setAnalyze(true)
                        if (u != null && !ctl.saveServer(u, plain)) {
                            false
                        } else {
                            ctl.connect(code)
                            true
                        }
                    },
                ),
            )
        }
        composable("twin/shoot/{kind}") { entry ->
            val kind = CaptureKind.of(entry.arguments?.getString("kind").orEmpty()) ?: return@composable
            val scope = rememberCoroutineScope()
            val back = { navController.popBackStack("twin", inclusive = false) }
            AnalyzeCamera(
                front = false,
                square = false,
                onCaptured = { shot ->
                    scope.launch {
                        val c = runCatching { container.captureStore.add(kind, shot.jpeg, shot.bitmap, shot.rotation, emptyMap()) }
                            .getOrNull()
                        if (c == null) {
                            back()
                        } else {
                            navController.navigate(capturesRoute(c.id, ask = true)) { popUpTo("twin") }
                        }
                    }
                },
                onError = { back() },
                onCancel = { back() },
            )
        }
        composable("twin/place/{sensorId}") { entry ->
            val id = entry.arguments?.getString("sensorId") ?: return@composable
            val scans by container.twinScans.collectAsState(null)
            val overrides by container.twinOverrides.collectAsState(null)
            val sensors by container.twinSensors.collectAsState(emptyList())
            val lossMin by container.settingsStore.lossMin.collectAsState(20)
            val cgm by container.cgmPanel.collectAsState()
            val loaded = scans ?: return@composable
            TwinPlaceScreen(
                sensorId = id,
                sensorName = cgm.sensors.firstOrNull { it.id == id }?.name ?: id,
                latest = loaded.lastOrNull(),
                overrides = overrides ?: return@composable,
                sensors = sensors,
                staleAfterMs = lossMin * 60_000L,
                onSave = {
                    container.placeCgm(it)
                    navController.popBackStack()
                },
                onCancel = { navController.popBackStack() },
            )
        }
        composable("twin/scan") {
            val keepFaces by container.settingsStore.analyzeKeepFaces.collectAsState(true)
            val scope = rememberCoroutineScope()
            TwinScanScreen(
                keepPhoto = keepFaces,
                onCaptured = { vitals, still ->
                    container.mockTwinScan(vitals)
                    if (still == null) {
                        navController.popBackStack("twin", inclusive = false)
                    } else {
                        scope.launch {
                            val c = runCatching {
                                container.captureStore.add(CaptureKind.FACE, still.jpeg, still.bitmap, still.rotation, vitals)
                            }.getOrNull()
                            if (c == null) {
                                navController.popBackStack("twin", inclusive = false)
                            } else {
                                navController.navigate(capturesRoute(c.id, ask = true)) { popUpTo("twin") }
                            }
                        }
                    }
                },
                onCancel = { navController.popBackStack("twin", inclusive = false) },
            )
        }
        composable("circadian") {
            val inference by container.inferenceState.collectAsState(InferenceState())
            CircadianScreen(
                predictedTime = inference.selectedPredictedTime,
                realBackendAvailable = inference.realBackendAvailable,
                noModel = inference.running.isEmpty(),
                hasTimeSection = inference.selectedHasTimeSection,
                // The real reason during warmup / before the first cycle — never "no time section".
                warmingUp = inference.warmup != null ||
                    inference.lastCause == InferenceCause.COLLECTING_CONTEXT ||
                    inference.lastCycleTsMs == null,
                lowContext = inference.circadianLowContext,
            )
        }
        composable("stats") {
            val statsState by container.statsViewModel.state.collectAsState()
            val scans by container.twinScans.collectAsState(emptyList())
            val trackOn by container.trackers.collectAsState(null)
            // Camera vitals are recorded automatically, so no manual tracker switch gates them.
            val vitalSeries by container.cameraVitalSeries.collectAsState(emptyMap())
            val bodyTypes = STATS_BODY_TYPES.tracked(trackOn)
            val bodyRows by remember { container.measurements(STATS_BODY_TYPES.map { it.key }) }.collectAsState(emptyList())
            val healthUnits by container.settingsStore.healthUnits.collectAsState(emptyMap())
            val heightCm by container.userHeightCm.collectAsState(null)
            val diabetic by container.settingsStore.diabeticMode.collectAsState(null)
            val ctx = LocalContext.current
            val scope = rememberCoroutineScope()
            var exportStatus by remember { mutableStateOf<String?>(null) }
            val pdfLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("application/pdf"),
            ) { uri ->
                if (uri == null) { exportStatus = ctx.getString(R.string.app_export_cancelled) }
                else scope.launch {
                    val discard: () -> Unit = {
                        runCatching { android.provider.DocumentsContract.deleteDocument(ctx.contentResolver, uri) }
                    }
                    exportStatus = runCatching {
                        com.t1dm.data.export.fillOrDiscard(discard) {
                            val composite = container.statsViewModel.fresh()
                            val glucose = composite?.takeUnless { it.local.isEmpty }
                            val since = twinRange.ms?.let { System.currentTimeMillis() - it }
                            val body = measurementTrendsOf(bodyTypes, bodyRows, healthUnits, heightCm, since)
                            if (glucose == null && scans.isEmpty() && body.isEmpty()) {
                                discard()
                                return@runCatching ctx.getString(R.string.app_export_no_stats)
                            }
                            ctx.contentResolver.openOutputStream(uri)?.use {
                                com.t1dm.app.stats.StatsPdf.write(
                                    ctx, it, composite, container.nativeCore.clinicalCuts(), scans, twinRange, vitalSeries, body,
                                )
                            } ?: refuse(R.string.app_could_not_open_file)
                        }
                        ctx.getString(R.string.app_export_report_done)
                    }.getOrElse { ctx.getString(R.string.app_export_failed, it.detail(ctx)) }
                }
            }
            LaunchedEffect(Unit) { container.statsViewModel.refresh() }
            // Null until the mode loads, so a diabetic user never sees Body flash first.
            val tab = statsTab ?: when (diabetic) {
                null -> return@composable
                true -> StatsTab.SUMMARY
                false -> StatsTab.BODY
            }
            StatsScreen(
                state = statsState,
                kovatchevF = container.nativeCore::kovatchevF,
                cuts = remember { container.nativeCore.clinicalCuts() },
                tab = tab,
                onSelectTab = { statsTab = it },
                onSelectWindow = container.statsViewModel::selectWindow,
                onSetUnitSpace = container::setUnitSpace,
                onSetTargetRange = container.statsViewModel::setTargetRange,
                onRecompute = container.statsViewModel::recompute,
                exportEnabled = statsState.composite != null || scans.isNotEmpty() || bodyRows.isNotEmpty(),
                onExportPdf = { exportStatus = null; pdfLauncher.launch("t1dm-stats-${statsState.window.wire}.pdf") },
                onOpenReport = { navController.navigate("report") { launchSingleTop = true } },
                exportStatus = exportStatus,
                scanTab = { t ->
                    val vitals = t == StatsTab.VITALS
                    val types = if (vitals) STATS_VITAL_TYPES else STATS_BODY_TYPES
                    val measured by remember(vitals) { container.measurements(types.map { it.key }) }
                        .collectAsState(emptyList())
                    val units by container.settingsStore.healthUnits.collectAsState(emptyMap())
                    val height by container.userHeightCm.collectAsState(null)
                    val since = twinRange.ms?.let { System.currentTimeMillis() - it }
                    val intake by remember(vitals, twinRange) {
                        if (vitals) flowOf(emptyList()) else container.mealIntakeSince(since ?: 0L)
                    }.collectAsState(emptyList())
                    val mealTrends = remember(intake) { mealTotalTrends(dailyMealTotals(intake)) }
                    TwinTrendsContent(
                        leading = {
                            measurementTrends(types.tracked(trackOn), measured, units, height, since)
                            trendCards(mealTrends)
                        },
                        // Weight and BMI come from measurements; the scan's are mock output.
                        trends = if (vitals) {
                            TWIN_VITALS
                        } else {
                            TWIN_TRAITS.filter { it.key !in com.t1dm.app.stats.StatsPdf.SCAN_BODY_REPLACED }
                        },
                        scans = scans,
                        range = twinRange,
                        onRange = { twinRange = it },
                        resetTitleRes = if (t == StatsTab.VITALS) {
                            com.t1dm.feature.twin.R.string.twin_reset_vitals_title
                        } else {
                            com.t1dm.feature.twin.R.string.twin_reset_body_title
                        },
                        onReset = if (t == StatsTab.VITALS) container::resetTwinVitals else container::resetTwinBody,
                        series = if (t == StatsTab.VITALS) vitalSeries else emptyMap(),
                    )
                },
                correlationTab = { com.t1dm.app.stats.CorrelationRoute(container) },
            )
        }
        composable("health") {
            val latest by container.latestMeasurements.collectAsState(emptyList())
            val units by container.settingsStore.healthUnits.collectAsState(emptyMap())
            val height by container.userHeightCm.collectAsState(null)
            val meds by container.medications.collectAsState(emptyList())
            val on by container.trackers.collectAsState(null)
            val chosen = on ?: return@composable
            HealthScreen(
                latest = latest,
                units = units,
                heightCm = height,
                meds = meds,
                onOpen = { navController.navigate("health/${it.key}") { launchSingleTop = true } },
                onOpenMeds = { navController.navigate("meds") { launchSingleTop = true } },
                types = MeasurementType.entries.tracked(chosen),
                showMeds = Trackers.MEDICATIONS in chosen,
            )
        }
        composable("meds") {
            val ctx = LocalContext.current
            val meds by container.medications.collectAsState(emptyList())
            val midnight = remember { startOfToday() }
            val today by remember(midnight) { container.intakesSince(midnight) }.collectAsState(emptyList())
            MedicationsScreen(
                meds = meds,
                today = today,
                onMark = { m, slot, status ->
                    container.appScope.launch {
                        val (id, before) = container.recordIntake(m.id, slot, status)
                        val res = if (status == IntakeStatus.TAKEN) {
                            com.t1dm.feature.health.R.string.meds_logged_taken
                        } else {
                            com.t1dm.feature.health.R.string.meds_logged_skipped
                        }
                        onUndoable(ctx.getString(res, m.name)) { container.undoIntake(id, before) }
                    }
                },
                onOpen = { navController.navigate("meds/${it.id}") { launchSingleTop = true } },
                onAdd = { navController.navigate("meds/0/edit") { launchSingleTop = true } },
                onExport = { navController.navigate("export/${ExportKind.MEDICATIONS.key}") { launchSingleTop = true } },
            )
        }
        composable("meds/{id}") { entry ->
            val id = entry.arguments?.getString("id")?.toLongOrNull() ?: return@composable
            val ctx = LocalContext.current
            val meds by container.medications.collectAsState(null)
            val med = meds?.firstOrNull { it.id == id } ?: return@composable
            val intakes by remember(id) { container.intakesFor(id) }.collectAsState(emptyList())
            MedicationDetailScreen(
                med = med,
                intakes = intakes,
                onEdit = { navController.navigate("meds/$id/edit") { launchSingleTop = true } },
                onEditIntake = { row, at, status, note -> container.appScope.launch { container.editIntake(row, at, status, note) } },
                onDeleteIntake = { row ->
                    container.appScope.launch {
                        val gone = container.deleteIntakes(listOf(row.id))
                        if (gone.isEmpty()) return@launch
                        onUndoable(ctx.getString(com.t1dm.feature.health.R.string.meds_removed)) {
                            container.restoreIntakes(gone)
                        }
                    }
                },
            )
        }
        composable("meds/{id}/edit") { entry ->
            val id = entry.arguments?.getString("id")?.toLongOrNull() ?: return@composable
            val ctx = LocalContext.current
            val meds by container.medications.collectAsState(null)
            val all = meds ?: return@composable
            val med = all.firstOrNull { it.id == id }
            if (id != 0L && med == null) return@composable
            MedicationEditScreen(
                initial = med,
                onSave = { m ->
                    container.appScope.launch { container.saveMedication(m) }
                    navController.popBackStack()
                },
                onSetActive = { m, active ->
                    container.appScope.launch { container.saveMedication(m.copy(active = active)) }
                    navController.popBackStack()
                },
                onDelete = { m ->
                    val msg = ctx.getString(com.t1dm.feature.health.R.string.meds_deleted)
                    if (!navController.popBackStack("meds", inclusive = false)) navController.popBackStack()
                    container.appScope.launch {
                        val gone = container.deleteMedication(m.id) ?: return@launch
                        onUndoable(msg) { container.restoreMedication(gone) }
                    }
                },
            )
        }
        composable("health/{type}") { entry ->
            val type = entry.arguments?.getString("type")?.let(MeasurementType::forKey) ?: return@composable
            val ctx = LocalContext.current
            val rows by remember(type) { container.measurements(listOf(type.key)) }.collectAsState(emptyList())
            val units by container.settingsStore.healthUnits.collectAsState(emptyMap())
            val height by container.userHeightCm.collectAsState(null)
            val label = stringResource(type.labelRes())
            HealthTrackerScreen(
                type = type,
                rows = rows,
                unitKey = units[type.key],
                onUnit = { u -> container.appScope.launch { container.settingsStore.setHealthUnit(type.key, u) } },
                heightCm = height,
                onLog = { ok ->
                    container.appScope.launch {
                        val ids = container.logMeasurement(type, ok.tsMs, ok.value, ok.value2, ok.note, ok.pulse)
                        onUndoable(ctx.getString(com.t1dm.feature.health.R.string.health_logged, label)) {
                            container.deleteMeasurements(ids)
                        }
                    }
                },
                onEdit = { row, ok ->
                    container.appScope.launch { container.editMeasurement(row, ok.tsMs, ok.value, ok.value2, ok.note) }
                },
                onDelete = { row ->
                    container.appScope.launch {
                        val gone = container.deleteMeasurements(listOf(row.id))
                        if (gone.isEmpty()) return@launch
                        onUndoable(ctx.getString(com.t1dm.feature.health.R.string.health_removed, label)) {
                            container.restoreMeasurements(gone)
                        }
                    }
                },
                onExport = { navController.navigate("export/${type.key}") { launchSingleTop = true } },
            )
        }
        composable("models/{modelId}/lora") { backStackEntry ->
            val id = backStackEntry.arguments?.getString("modelId").orEmpty()
            val lab = container.labController
            val panel by container.loraPanel.collectAsState()
            val scope = rememberCoroutineScope()
            LaunchedEffect(id) { container.refreshLoraPanel(id) }
            LoraPanel(
                state = panel,
                onFit = { spec -> container.fitAdapter(id, spec) },
                onAttach = { adapterId -> scope.launch { container.attachAdapter(id, adapterId) } },
                onProbe = { adapterId -> container.probeAdapter(id, adapterId) },
                onOverride = { adapterId, typedName ->
                    scope.launch { container.overrideAdapterGuard(id, adapterId, typedName) }
                },
                onDetach = { scope.launch { container.detachAdapter(id) } },
                onRename = { adapterId, name ->
                    scope.launch { lab.rename(adapterId, name); container.refreshLoraPanel(id) }
                },
                onDelete = { adapterId ->
                    scope.launch { lab.delete(adapterId); container.refreshLoraPanel(id) }
                },
                onExport = { adapterId -> scope.launch { container.exportAdapter(adapterId) } },
                onImport = { scope.launch { container.importAdapters(id) } },
            )
        }

        composable("models") {
            val inference by container.inferenceState.collectAsState(InferenceState())
            val scope = rememberCoroutineScope()
            var importStatus by remember { mutableStateOf<String?>(null) }
            val importLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument(),
            ) { uri -> uri?.let { scope.launch { importStatus = container.importModel(it) } } }
            val zooModels by container.zooController.models.collectAsState()
            val zooPredictions by container.zooController.predictions.collectAsState()
            val comparison by container.comparison.collectAsState()
            ModelsScreen(
                state = inference,
                importStatus = importStatus,
                onImport = { importLauncher.launch(arrayOf("application/zip", "application/octet-stream")) },
                zooModels = zooModels.map { it.id to it.model },
                zooPredictions = zooPredictions,
                comparison = comparison,
                onCompare = { days -> container.startComparison(days) },
                onCancelCompare = { container.cancelComparison() },
                onSelect = { id ->
                    scope.launch {
                        container.selectModel(id)
                        // The figures belong to the model, and the panel is not composed to notice.
                        container.refreshSensitivityIfStale()
                    }
                },
                onOpen = { id -> navController.navigate("models/$id") },
                onOpenAdapters = { id -> navController.navigate("models/$id/lora") },
                onDelete = { id -> scope.launch { container.removeModel(id) } },
            )
        }
        composable("models/{modelId}") { entry ->
            val modelId = entry.arguments?.getString("modelId") ?: return@composable
            val scope = rememberCoroutineScope()
            val inference by container.inferenceState.collectAsState(InferenceState())
            var accuracy by remember(modelId) { mutableStateOf<ModelMetrics?>(null) }
            var loading by remember(modelId) { mutableStateOf(true) }
            var reloadTick by remember(modelId) { mutableStateOf(0) }
            LaunchedEffect(modelId, reloadTick) {
                loading = true
                accuracy = runCatching { container.modelMetrics(modelId) }.getOrNull()
                loading = false
            }
            // Building it classifies 25 600 cells across the FFI seam; null until it lands.
            var lattices by remember { mutableStateOf<ErrorGridLattices?>(null) }
            LaunchedEffect(Unit) { lattices = container.errorGridLattices() }
            // §6.3: zeroing tick on reload cancels the walk; clearing the result is not enough.
            var cgEga by remember(modelId) { mutableStateOf<CgEga?>(null) }
            var cgEgaLoading by remember(modelId) { mutableStateOf(false) }
            var cgEgaTick by remember(modelId) { mutableStateOf(0) }
            LaunchedEffect(modelId, reloadTick) { cgEga = null; cgEgaLoading = false }
            LaunchedEffect(modelId, cgEgaTick) {
                if (cgEgaTick == 0) return@LaunchedEffect
                cgEgaLoading = true
                val walked = runCatching { container.modelCgEga(modelId) }
                // Uninterruptible: runCatching swallows cancellation; a superseded pass can resume.
                if (!isActive) return@LaunchedEffect
                cgEga = walked.getOrNull()
                cgEgaLoading = false
            }
            // §8.4: last outcome is local so reopen does not re-announce a fit already read.
            val backtests by container.backtests.collectAsState()
            val backtestSensors by container.backtestSensors.collectAsState(emptyList())
            val ctx = LocalContext.current
            var backtestExport by remember(modelId) { mutableStateOf<String?>(null) }
            val backtestPdf = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("application/pdf"),
            ) { uri ->
                if (uri == null) { backtestExport = ctx.getString(R.string.app_export_cancelled) }
                else scope.launch {
                    backtestExport = runCatching {
                        val wrote = ctx.contentResolver.openOutputStream(uri)?.use {
                            container.writeBacktestPdf(modelId, it)
                        } ?: refuse(R.string.app_could_not_open_file)
                        ctx.getString(if (wrote) R.string.app_export_report_done else R.string.app_export_no_backtest)
                    }.getOrElse { ctx.getString(R.string.app_export_failed, it.detail(ctx)) }
                }
            }
            val bandCalibrations by container.bandCalibrations.collectAsState()
            val bandCalibration: BandCalibration? = bandCalibrations[modelId]
            var fitOutcome by remember(modelId) { mutableStateOf<BandCalibrationOutcome?>(null) }
            var fitting by remember(modelId) { mutableStateOf(false) }
            var fitTick by remember(modelId) { mutableStateOf(0) }
            LaunchedEffect(modelId, fitTick) {
                if (fitTick == 0) return@LaunchedEffect
                fitting = true
                val outcome = runCatching { container.fitBandCalibration(modelId) }
                // Uninterruptible: a cancelled fit resumes here, must not overwrite its successor.
                if (!isActive) return@LaunchedEffect
                fitOutcome = outcome.getOrNull()
                fitting = false
            }
            ModelDetailScreen(
                state = inference,
                modelId = modelId,
                accuracy = accuracy,
                accuracyLoading = loading,
                // Zeroing the tick is a key change, which cancels a walk still running.
                onRecomputeAccuracy = { reloadTick++; cgEgaTick = 0 },
                lattices = lattices,
                trendBinEdges = container.trendBinEdges,
                cgEga = cgEga,
                cgEgaLoading = cgEgaLoading,
                onComputeCgEga = { cgEgaTick++ },
                bandCalibration = bandCalibration,
                bandCalibrationFitting = fitting,
                bandCalibrationOutcome = fitOutcome,
                onFitBandCalibration = { if (!fitting) fitTick++ },
                onDropBandCalibration = { scope.launch { container.dropBandCalibration(modelId) } },
                backtest = backtests[modelId],
                backtestSensors = backtestSensors,
                onBacktest = { days -> container.startBacktest(modelId, days) },
                onCancelBacktest = { container.cancelBacktest(modelId) },
                onExportBacktest = {
                    backtestExport = null
                    backtestPdf.launch("t1dm-backtest-${backtests[modelId]?.days?.let { "${it}d" } ?: "all"}.pdf")
                },
                backtestExportStatus = backtestExport,
            )
        }
        composable("meals") {
            val iobCob by container.iobCob.collectAsState()
            val sensitivity = rememberSensitivity(container)
            val glucoseUnit by container.statsRepository.unitSpace.collectAsState(UnitSpace.MgDl)
            val recent by container.recentMeals.collectAsState(emptyList())
            val intake by remember { container.mealIntakeSince(System.currentTimeMillis() - MEAL_TOTAL_DAYS * 86_400_000L) }
                .collectAsState(emptyList())
            val totals = remember(intake) { dailyMealTotals(intake).takeLast(MEAL_TOTAL_DAYS) }

            MealsScreen(
                iobCob = iobCob,
                sensitivity = sensitivity,
                unit = glucoseUnit,
                recentMeals = recent,
                previewCurve = container.previewCarbCurve,
                onSearchFoods = { q -> container.mealsController.searchGiFoods(q) },
                onLogMeal = { grams, gi, note, macros ->
                    container.appScope.launch { onLogged(container.logCarb(grams, gi, note, macros)) }
                },
                dailyTotals = totals,
            ) {
                // Inside the screen's own scroll column; wrapped around it, measures zero height.
                TextButton(onClick = { navHaptics.perform(HapticEvent.NavSwitch); navController.navigate("meals/builder") }) {
                    Text(stringResource(R.string.app_link_meal_builder))
                }
            }
        }
        composable("meals/builder") {
            val scope = rememberCoroutineScope()
            val saved by container.savedMeals.collectAsState(emptyList())
            val custom by container.customFoods.collectAsState(emptyList())
            MealBuilderScreen(
                savedMeals = saved,
                customFoods = custom,
                onSearch = { q -> container.mealsController.searchFoods(q) },
                onResolve = { comps -> container.mealsController.resolvePreview(comps) },
                onLogMeal = { comps -> container.appScope.launch { onLogged(container.logBuilderMeal(comps)) } },
                onSaveMeal = { name, comps -> scope.launch { container.mealsController.saveMeal(name, comps) } },
                onSaveFood = { food -> scope.launch { container.mealsController.saveCustomFood(food) } },
                onEditMeal = { id ->
                    navHaptics.perform(HapticEvent.NavSwitch)
                    navController.navigate("meals/builder/meal/$id")
                },
                onEditFood = { id ->
                    navHaptics.perform(HapticEvent.NavSwitch)
                    navController.navigate("meals/builder/food/$id")
                },
                onDeleteMeal = { id -> scope.launch { container.mealsController.deleteSavedMeal(id) } },
                onDeleteFood = { id -> scope.launch { container.mealsController.deleteCustomFood(id) } },
            )
        }
        composable("meals/builder/meal/{mealId}") { entry ->
            val mealId = entry.arguments?.getString("mealId")?.toLongOrNull() ?: return@composable
            // Null until list emits: popping the initial empty value makes route unreachable.
            val saved: List<SavedMeal>? by container.savedMeals.collectAsState(null)
            val meal = saved?.firstOrNull { it.id == mealId }
            val ascend = rememberSingleAscent(navController)
            // Deleted from under the editor: leave rather than hold a Save on a gone row.
            LaunchedEffect(saved, meal) { if (saved != null && meal == null) ascend() }
            if (meal == null) return@composable
            MealEditorScreen(
                meal = meal,
                onSearch = { q -> container.mealsController.searchFoods(q) },
                onResolve = { comps -> container.mealsController.resolvePreview(comps) },
                // The container's scope: the pop that follows would cancel this composition's.
                onSave = { name, comps ->
                    container.appScope.launch { container.mealsController.updateMeal(mealId, name, comps) }
                    ascend()
                },
                onSaveAsNew = { name, comps ->
                    container.appScope.launch { container.mealsController.saveMeal(name, comps) }
                    ascend()
                },
                onCancel = ascend,
            )
        }
        composable("meals/builder/food/{foodId}") { entry ->
            val foodId = entry.arguments?.getString("foodId")?.toLongOrNull() ?: return@composable
            // Only USER foods are listed here, so a miss means deleted.
            val custom: List<Food>? by container.customFoods.collectAsState(null)
            val food = custom?.firstOrNull { it.id == foodId }
            val ascend = rememberSingleAscent(navController)
            LaunchedEffect(custom, food) { if (custom != null && food == null) ascend() }
            if (food == null) return@composable
            FoodEditorScreen(
                food = food,
                onSave = { edited ->
                    container.appScope.launch { container.mealsController.updateCustomFood(edited) }
                    ascend()
                },
                onDelete = {
                    container.appScope.launch { container.mealsController.deleteCustomFood(foodId) }
                    ascend()
                },
                onCancel = ascend,
            )
        }
        composable("insulin") {
            val scope = rememberCoroutineScope()
            val iobCob by container.iobCob.collectAsState()
            val sensitivity = rememberSensitivity(container)
            val glucoseUnit by container.statsRepository.unitSpace.collectAsState(UnitSpace.MgDl)
            // Read once: panel owns selection here; re-seeding mid-entry moves the chip.
            val presetCatalog by produceState(emptyList<InsulinPresetSpec>()) { value = container.insulinPresetCatalog() }
            val rapidLabel by produceState<String?>(null) { value = container.resolvedRapidLabel() }
            val basalLabel by produceState<String?>(null) { value = container.resolvedBasalLabel() }
            InsulinScreen(
                iobCob = iobCob,
                sensitivity = sensitivity,
                unit = glucoseUnit,
                presetCatalog = presetCatalog,
                initialRapidLabel = rapidLabel,
                initialBasalLabel = basalLabel,
                previewCurve = container.previewDoseCurve,
                onLogBolus = { units, label -> container.appScope.launch { onLogged(container.logBolus(units, label)) } },
                onLogBasal = { units, label -> container.appScope.launch { onLogged(container.logBasal(units, label)) } },
            ) {
                TextButton(onClick = { navHaptics.perform(HapticEvent.NavSwitch); navController.navigate("insulin/types") }) {
                    Text(stringResource(R.string.app_link_insulin_types))
                }
                TextButton(onClick = { navHaptics.perform(HapticEvent.NavSwitch); navController.navigate("insulin/bolusCalc") }) {
                    Text(stringResource(R.string.app_link_bolus_advisor))
                }
            }
        }
        composable("insulin/bolusCalc") {
            val scope = rememberCoroutineScope()
            val ctx = LocalContext.current
            val ss = container.settingsStore
            val ui by container.bolusAdvice.collectAsState()
            val targetLow by ss.calcTargetLow.collectAsState(70.0)
            val targetHigh by ss.calcTargetHigh.collectAsState(180.0)
            val targetMid by ss.calcTargetMid.collectAsState(110.0)
            val objective by ss.calcObjective.collectAsState(SettingsStore.OBJ_KOVATCHEV)
            val insulinLabel by produceState<String?>(null) { value = container.resolvedRapidLabel() }
            val ready = ui as? BolusAdviceUi.Ready
            val lastCurveWrite by container.lastCurveWriteMs.collectAsState()
            val computedAt = ready?.computedAtMs
            // Keyed: a new result must not be judged against the previous result's clock.
            var nowMs by remember(computedAt) { mutableLongStateOf(System.currentTimeMillis()) }
            LaunchedEffect(computedAt) {
                if (computedAt == null) return@LaunchedEffect
                val left = computedAt + AdviceGate.TTL_MS - System.currentTimeMillis()
                if (left > 0L) delay(left)
                nowMs = System.currentTimeMillis()
            }
            BolusCalculatorScreen(
                result = ready?.result,
                targetLowMgdl = targetLow,
                targetHighMgdl = targetHigh,
                initialTargetMgdl = targetMid,
                resultTargetMgdl = ready?.targetMgdl,
                objectiveLabel = stringResource(
                    (CALC_OBJECTIVES.firstOrNull { it.first == objective } ?: CALC_OBJECTIVES.first()).second,
                ),
                stale = ready?.let { AdviceGate.staleness(it.computedAtMs, lastCurveWrite, nowMs) },
                isComputing = ui is BolusAdviceUi.Running,
                insulinLabel = insulinLabel,
                onAccept = { c ->
                    val now = System.currentTimeMillis()
                    val current = container.bolusAdvice.value as? BolusAdviceUi.Ready
                    if (current == null || current !== ready ||
                        !AdviceGate.fresh(current.computedAtMs, container.lastCurveWriteMs.value, now)
                    ) {
                        nowMs = now
                    } else {
                        scope.launch {
                            // A 0 U / carb-rescue acceptance writes no dose, so there is no handle.
                            container.acceptAdvisedBolus(c.doseU)?.let { h ->
                                onLogged(
                                    h.copy(
                                        caveats = h.caveats +
                                            UiText.res(R.string.app_log_caveat_recommendation_cleared),
                                    ),
                                )
                            }
                        }
                        // Clears `bolusAdvice` back to Idle; an Undo cannot bring the card back.
                        DoseCalcService.cancel(ctx)
                    }
                },
                onRecompute = { target -> DoseCalcService.recommend(ctx, targetMgdl = target) },
            )
        }
        composable("insulin/types") {
            val scope = rememberCoroutineScope()
            val types by container.insulinTypes.collectAsState(emptyList())
            InsulinTypeBuilderScreen(
                types = types,
                onResolve = { type, units -> container.insulinController.resolvePreview(type, units) },
                maxActionMin = ChannelBuilder.PAD_MIN,
                onSaveType = { type -> scope.launch { container.insulinController.saveCustomType(type) } },
                onDeleteType = { id -> scope.launch { container.insulinController.deleteCustomType(id) } },
                onLogDose = { type, units -> container.appScope.launch { onLogged(container.logTypedDose(type, units)) } },
            )
        }
        composable("exercise") {
            val ctx = LocalContext.current
            val sessions by container.exercise.sessions.collectAsState(emptyList())
            val active by container.exercise.active.collectAsState()
            val bodyMassKg by container.exercise.bodyMassKg.collectAsState(null)
            val degraded by container.exerciseDegraded.collectAsState()
            // SAVEABLE: a low-memory kill can land on the permission dialog with no configChanges.
            var pendingKind by rememberSaveable { mutableStateOf<ExerciseKind?>(null) }
            val locationLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions(),
            ) { grants ->
                val kind = pendingKind
                pendingKind = null
                when {
                    kind == null -> Unit
                    // Either grant opens a bout: seconds are recorded whatever the receiver does.
                    grants.values.any { it } ->
                        container.appScope.launch { container.exercise.start(kind) }
                    // Permanent denial shows no system dialog; this is the only feedback there is.
                    else -> container.exerciseRefusal.value = ExerciseService.NO_PERMISSION
                }
            }
            ExerciseScreen(
                sessions = sessions,
                active = active,
                degraded = degraded,
                bodyMassKg = bodyMassKg,
                onSetBodyMassKg = { kg -> container.appScope.launch { container.exercise.setBodyMassKg(kg) } },
                onStart = { kind ->
                    // A refusal must not outlive the attempt that produced it.
                    container.exerciseRefusal.value = null
                    // FINE specifically: coarse fixes fuzz to ~2 km, and the bucketer refuses each.
                    if (ExerciseService.hasPreciseLocation(ctx)) {
                        container.appScope.launch { container.exercise.start(kind) }
                    } else {
                        pendingKind = kind
                        locationLauncher.launch(ExerciseService.LOCATION_PERMISSIONS)
                    }
                },
                onStop = { container.appScope.launch { container.exercise.stop() } },
                onOpen = { id ->
                    navHaptics.perform(HapticEvent.NavSwitch)
                    navController.navigate("exercise/$id")
                },
                onDelete = { id -> container.appScope.launch { container.exercise.delete(id) } },
                previewExerciseCurve = container.previewExerciseCurve,
                // Container scope: write and its re-forecast must survive leaving the panel.
                onReplay = { session, startMs ->
                    container.appScope.launch { container.replayExercise(session, startMs) }
                },
            )
        }
        composable("exercise/{sessionId}") { entry ->
            val id = entry.arguments?.getString("sessionId")?.toLongOrNull() ?: return@composable
            val unit by container.statsRepository.unitSpace.collectAsState(UnitSpace.MgDl)
            val range by container.graphRange.collectAsState(com.t1dm.data.settings.BgRange.DEFAULT)
            // Keyed on the id, not Unit: the list this is reached from re-sorts under it.
            val session by produceState<ExerciseSession?>(null, id) {
                value = container.exercise.session(id)
            }
            val track by produceState(emptyList<TrackPoint>(), id) {
                value = container.exercise.track(id)
            }
            // Once per open: an unfinished bout's window must not move on every recomposition.
            val openedAtMs = remember(id) { System.currentTimeMillis() }
            // The window the SCREEN draws, resolved once so load and viewport cannot disagree.
            val window = session?.let { reviewWindow(it, openedAtMs) }
            val frame by produceState(GraphFrame.EMPTY, window, unit) {
                val w = window
                value = if (w == null) GraphFrame.EMPTY
                else graphFrameOf(
                    container.sessionReadings(w.first, w.last),
                    unit,
                    kovatchevFClinicalBatch = container.nativeCore::kovatchevFClinicalBatch,
                )
            }
            // Not the live Logs feed: bounded at a few hundred rows, empty for an old bout.
            val sessionLogs by produceState(emptyList<LoggedEntry>(), window) {
                val w = window ?: return@produceState
                container.loggedEntriesIn(w.first, w.last)
                    .catch { emit(emptyList()) }
                    .collect { value = it }
            }
            val insulins by container.insulinChoices.collectAsState(emptyList())
            // Initial true would let the first frame fetch before the stored value arrives.
            val mapTiles by container.settingsStore.mapTilesAllowed.collectAsState(false)
            ExerciseSessionScreen(
                session = session,
                gridMs = T1dmRepository.GRID_MS,
                nowMs = openedAtMs,
                track = track,
                logEntries = sessionLogs,
                insulins = insulins,
                onEditLog = { entry, edit ->
                    container.appScope.launch { container.applyLogEdit(entry, edit) }
                },
                onDeleteLog = { entry ->
                    container.appScope.launch { container.deleteLoggedEntry(entry) }
                },
                frame = frame,
                unit = unit,
                kovatchevF = container.nativeCore::kovatchevF,
                thresholds = container.alarmConfig.thresholds,
                rangeMinMgdl = range.minMgdl,
                rangeMaxMgdl = range.maxMgdl,
                mapTiles = mapTiles,
            )
        }
        composable("cgm") {
            val cgm by container.cgmPanel.collectAsState()
            val placements by container.sensorPlacements.collectAsState(emptyMap())
            val ctx = LocalContext.current
            val spots = remember(placements) {
                placements.mapNotNull { (id, p) -> bodySpot(ctx, p)?.let { id to it } }.toMap()
            }
            var provisioningId by remember { mutableStateOf<String?>(null) }
            CgmScreen(
                state = cgm,
                onMakeAuthoritative = { id -> container.makeAuthoritativeCgm(id) },
                onStartReading = { id -> container.activateCgm(id) },
                onStopReading = { id -> container.deactivateCgm(id) },
                onRemove = { id -> container.hideCgm(id) },
                onActivate = { id -> container.activateCgmSensor(id) },
                onBind = { id -> container.bindCgmSensor(id) },
                onScan = { container.rescanCgm() },
                onReconnect = { id -> container.reconnectCgm(id) },
                onFetchHistory = { id -> container.fetchCgmHistory(id) },
                onRecoverKey = { id -> container.recoverCgmKey(id) },
                onRepairHistory = { id -> container.repairCgmHistory(id) },
                onProvision = { id -> provisioningId = id },
                onOpenLog = { id -> navController.navigate("cgm/log/${android.net.Uri.encode(id)}") },
                bodySpots = spots,
                onPlaceOnBody = { id -> navController.navigate("twin/place/${android.net.Uri.encode(id)}") },
            )
            provisioningId?.let { id ->
                val row = cgm.sensors.firstOrNull { it.id == id }
                Libre3Provision(container, name = row?.name ?: id, onDismiss = { provisioningId = null })
            }
        }
        composable("cgm/log/{sensorId}") { entry ->
            val id = entry.arguments?.getString("sensorId") ?: return@composable
            val cgm by container.cgmPanel.collectAsState()
            val row = cgm.sensors.firstOrNull { it.id == id }
            val name = row?.name ?: id
            // At most ~3 folds a second however fast a handshake or a pull writes.
            val lines by produceState<List<com.t1dm.core.model.CgmLogEntry>?>(null, id) {
                container.cgmLog(id).conflate().collect {
                    value = it
                    delay(CGM_LOG_REFRESH_MS)
                }
            }
            val scope = rememberCoroutineScope()
            val ctx = LocalContext.current
            val fontSp by container.settingsStore.cgmLogFontSp.collectAsState(com.t1dm.feature.cgm.CGM_LOG_FONT_SP_DEFAULT)
            var saveNote by remember { mutableStateOf<String?>(null) }
            val savePicker = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("text/plain"),
            ) { uri ->
                if (uri == null) return@rememberLauncherForActivityResult
                scope.launch {
                    val ok = container.exportCgmLog(id, name, uri)
                    saveNote = ctx.getString(if (ok) R.string.app_cgm_log_saved else R.string.app_cgm_log_save_failed)
                }
            }
            val save = {
                savePicker.launch(cgmLogFileName(id, System.currentTimeMillis(), java.time.ZoneId.systemDefault()))
            }
            var provisioning by remember { mutableStateOf(false) }
            val consoleHost = remember(id) {
                com.t1dm.app.cgm.AppCgmConsoleHost(container, id, onSave = save, onProvision = { provisioning = true })
            }
            CgmLogScreen(
                name = name,
                entries = lines,
                onSave = save,
                saveNote = saveNote,
                fontSp = fontSp,
                onFontSp = { sp -> scope.launch { container.settingsStore.setCgmLogFontSp(sp) } },
                sensor = row,
                panel = cgm,
                console = consoleHost,
                onExit = {
                    if (!navController.popBackStack("cgm", inclusive = false)) {
                        navController.navigate("cgm") { launchSingleTop = true }
                    }
                },
            )
            if (provisioning) Libre3Provision(container, name, onDismiss = { provisioning = false })
        }
        composable("security") {
            val devices by container.linkDevices.collectAsState()
            val pairing by container.linkPairing.collectAsState()
            val res = LocalContext.current.resources
            SecurityScreen(
                state = SecurityPanelState(
                    devices = devices.map { it.toPanelDevice(res) },
                    pairing = pairing?.toPanelDevice(res),
                ),
                onPair = container::pairLink,
                onCancelPairing = container::cancelLinkPairing,
                onConfirmSas = container::confirmLinkSas,
                onRotate = { container.rotateLinkKeys(it) },
                onUnpair = { container.unpairLink(it) },
            )
        }
        composable("settings") {
            val inf by container.inferenceState.collectAsState(InferenceState())
            val scope = rememberCoroutineScope()
            val recentSearches by container.settingsStore.recentSearches.collectAsState(emptyList())
            val gamesFound by container.settingsStore.gamesFound.collectAsState(false)
            SettingsScreen(
                onOpenDisplay = { navController.navigate("settings/display") },
                onOpenGraph = { navController.navigate("settings/graph") },
                onOpenGames = { navController.navigate("settings/games") },
                onOpenAlarmThresholds = { navController.navigate("settings/alarms") },
                onOpenSignalSafety = { navController.navigate("settings/signal") },
                onOpenAlerts = { navController.navigate("settings/alerts") },
                onOpenForecast = { navController.navigate("settings/forecast") },
                onOpenCalculator = { navController.navigate("settings/calculator") },
                onOpenCurveParams = { navController.navigate("settings/curves") },
                onOpenModels = { navController.navigate("models") },
                onOpenCgm = { navController.navigate("settings/cgm") },
                onOpenNightscout = { navController.navigate("settings/nightscout") },
                onOpenLink = { navController.navigate("settings/link") },
                onOpenPolyphemus = { navController.navigate("settings/polyphemus") },
                onOpenPower = { navController.navigate("settings/power") },
                onOpenBackground = { navController.navigate("settings/background") },
                onOpenPrivacy = { navController.navigate("settings/privacy") },
                onOpenPermissions = { navController.navigate("settings/permissions") },
                onOpenTrackers = { navController.navigate("settings/trackers") },
                onOpenData = { navController.navigate("settings/data") },
                onOpenAbout = { navController.navigate("about") },
                onOpenBiohacker = { navController.navigate("settings/biohacker") },
                onOpenDeviceTemp = { navController.navigate("settings/temperature") },
                recentSearches = recentSearches,
                onOpenKnob = { knob ->
                    // Before navigating: the destination reads the anchor on its first composition.
                    settingsFocus.request(knob.id.takeIf { knob.anchored })
                    navController.navigate(settingsRouteFor(knob.screen))
                },
                onRecordSearch = { q -> scope.launch { container.settingsStore.pushRecentSearch(q) } },
                onClearRecentSearches = { scope.launch { container.settingsStore.clearRecentSearches() } },
                biohackerModeSupported = BiohackerFlavor.SUPPORTED,
                gamesFound = gamesFound,
            )
        }
        composable("settings/biohacker") {
            val scope = rememberCoroutineScope()
            // Seeded from the hot snapshot, so an engaged mode never flashes the warning first.
            val biohacker by container.biohackerMode.collectAsState(container.biohackerModeSnapshot)
            BiohackerModeScreen(
                active = biohacker,
                onActivate = { scope.launch { container.setBiohackerMode(true) } },
                onDeactivate = { scope.launch { container.setBiohackerMode(false) } },
            )
        }
        composable("about") {
            AboutScreen(
                info = container.aboutInfo(),
                onDrive = { openGame(GameKind.Drive) },
                onGolf = { openGame(GameKind.Golf) },
            )
        }
        composable("settings/graph") {
            val scope = rememberCoroutineScope()
            val range by container.graphRange.collectAsState(com.t1dm.data.settings.BgRange.DEFAULT)
            val windowHours by container.graphWindowHours.collectAsState(GraphSettingsStore.DEFAULT_WINDOW_HOURS)
            val savgolWindow by container.savgolWindow.collectAsState(SettingsStore.DEFAULT_SAVGOL_WINDOW)
            val smoothingPreview by container.smoothingPreviewMgdl.collectAsState(DoubleArray(0))
            GraphSettingsScreen(
                minMgdl = range.minMgdl,
                maxMgdl = range.maxMgdl,
                windowHours = windowHours,
                windowPresets = GraphSettingsStore.WINDOW_PRESETS,
                onChange = { min, max -> scope.launch { container.setGraphRange(min, max) } },
                onSetWindow = { h -> scope.launch { container.setGraphWindowHours(h) } },
                smoothingWindow = savgolWindow,
                smoothingStops = SettingsStore.SAVGOL_STOPS,
                onSetSmoothing = { w -> scope.launch { container.setSmoothingWindow(w) } },
                smoothingPreviewMgdl = smoothingPreview,
                smoothMgdl = { arr, w -> container.nativeCore.causalSmooth(arr.toList(), 20.0, 500.0, w).toDoubleArray() },
            )
        }
        composable("settings/display") {
            val scope = rememberCoroutineScope()
            val ctx = LocalContext.current
            val statsState by container.statsViewModel.state.collectAsState()
            val ss = container.settingsStore
            val diabeticMode by ss.diabeticMode.collectAsState(false)
            val animations by ss.animationsEnabled.collectAsState(true)
            val volumeNav by ss.volumeNavEnabled.collectAsState(true)
            val showSensorNames by ss.showSensorNames.collectAsState(SettingsStore.DEFAULT_SHOW_SENSOR_NAMES)
            val themeId by ss.themeId.collectAsState(SettingsStore.DEFAULT_THEME)
            val fontId by ss.fontId.collectAsState(SettingsStore.DEFAULT_FONT)
            val tempUnit by container.temperatureUnit.collectAsState(com.t1dm.core.model.TempUnit.CELSIUS)
            val bgAlphaPct by ss.backgroundAlphaPct.collectAsState(com.t1dm.app.settings.SettingsStore.DEFAULT_BG_ALPHA_PCT)
            val hapticsKey by ss.hapticsLevel.collectAsState(SettingsStore.DEFAULT_HAPTICS)
            // preview takes strength explicitly so the tap is felt before the kv round-trips.
            val haptics = LocalT1dmHaptics.current
            val themeOptions = remember { BundledPalettes.distinctBy { it.id }.map { it.id to it.displayName } }
            val fontOptions = T1dmFontId.entries.map { it.storageKey to it.label() }
            val hapticOptions = HapticStrength.entries.map { it.name to stringResource(it.labelRes) }
            val languageOptions = remember { AppLanguage.entries.map { it.tag to it.nativeName } }
            // Read per composition: a switch recreates the activity, so nothing here outlives it.
            val language = AppLocale.current().tag
            DisplaySettingsScreen(
                diabeticMode = diabeticMode,
                onSetDiabeticMode = { on -> scope.launch { ss.setDiabeticMode(on) } },
                languageOptions = languageOptions,
                selectedLanguage = language,
                onSelectLanguage = { tag -> AppLanguage.of(tag)?.let(AppLocale::set) },
                unitSpace = statsState.unitSpace,
                targetLow = statsState.targetRange.lowMgdl,
                targetHigh = statsState.targetRange.highMgdl,
                animationsEnabled = animations,
                volumeNavEnabled = volumeNav,
                showSensorNames = showSensorNames,
                backgroundAlphaPct = bgAlphaPct,
                themeOptions = themeOptions,
                selectedThemeId = themeId,
                fontOptions = fontOptions,
                selectedFontId = fontId,
                temperatureUnit = tempUnit,
                hapticOptions = hapticOptions,
                selectedHaptic = hapticsKey,
                onSetUnitSpace = { container.setUnitSpace(it) },
                onSetTargetRange = { lo, hi -> container.statsViewModel.setTargetRange(lo, hi) },
                onSetAnimationsEnabled = { on -> scope.launch { ss.setAnimationsEnabled(on) } },
                onSetVolumeNavEnabled = { on -> scope.launch { ss.setVolumeNavEnabled(on) } },
                onSetShowSensorNames = { on -> scope.launch { ss.setShowSensorNames(on) } },
                onSetBackgroundAlpha = { pct -> scope.launch { ss.setBackgroundAlphaPct(pct) } },
                onSelectTheme = { id -> scope.launch { ss.setThemeId(id) } },
                onSelectFont = { id -> scope.launch { ss.setFontId(id) } },
                onSetTemperatureUnit = { u -> scope.launch { container.setTemperatureUnit(u) } },
                onSelectHaptic = { n -> scope.launch { ss.setHapticsLevel(HapticStrength.forKey(n)) } },
                onPreviewHaptic = { n -> haptics.preview(HapticStrength.forKey(n), HapticEvent.Confirm) },
            )
        }
        composable("settings/alarms") {
            val scope = rememberCoroutineScope()
            val ul by container.settingsStore.alarmUrgentLow.collectAsState(55)
            val lo by container.settingsStore.alarmLow.collectAsState(70)
            val hi by container.settingsStore.alarmHigh.collectAsState(180)
            val uh by container.settingsStore.alarmUrgentHigh.collectAsState(250)
            AlarmThresholdsScreen(
                urgentLow = ul, low = lo, high = hi, urgentHigh = uh,
                onChange = { a, b, c, d -> scope.launch { container.saveAlarmThresholds(a, b, c, d) } },
            )
        }
        composable("settings/signal") {
            val scope = rememberCoroutineScope()
            val lossMin by container.settingsStore.lossMin.collectAsState(20)
            val lossEsc by container.settingsStore.lossEscalatedMin.collectAsState(12)
            val weakOn by container.settingsStore.weakSignalEnabled.collectAsState(true)
            val weakDbm by container.settingsStore.weakSignalDbm.collectAsState(-90)
            val weakSustain by container.settingsStore.weakSignalSustainMin.collectAsState(3)
            SignalSafetyScreen(
                lossMin = lossMin,
                lossEscalatedMin = lossEsc,
                weakSignalEnabled = weakOn,
                weakSignalDbm = weakDbm,
                weakSignalSustainMin = weakSustain,
                onSetLoss = { a, b -> scope.launch { container.saveLossWindows(a, b) } },
                onSetWeakSignal = { e, d, s -> scope.launch { container.saveWeakSignal(e, d, s) } },
            )
        }
        composable("settings/alerts") {
            val scope = rememberCoroutineScope()
            val warnVib by container.settingsStore.warningVibration.collectAsState(VibrationPreset.DOUBLE.name)
            val critVib by container.settingsStore.criticalVibration.collectAsState(VibrationPreset.INSISTENT.name)
            val warnSound by container.settingsStore.warningSoundOn.collectAsState(false)
            val critSound by container.settingsStore.criticalSoundOn.collectAsState(true)
            val bypass by container.settingsStore.bypassDnd.collectAsState(true)
            val cadence by container.settingsStore.repeatCadenceMin.collectAsState(5)
            val minActuation by container.settingsStore.minActuationMin.collectAsState(5)
            val snoozeMin by container.snoozeMin.collectAsState(SettingsStore.DEFAULT_SNOOZE_MIN)
            AlertsSettingsScreen(
                vibrationOptions = VibrationPreset.entries.map { it.name },
                warningVibration = warnVib,
                criticalVibration = critVib,
                warningSoundOn = warnSound,
                criticalSoundOn = critSound,
                bypassDnd = bypass,
                repeatCadenceMin = cadence,
                minActuationMin = minActuation,
                snoozeMin = snoozeMin,
                onSetWarningVibration = { n -> scope.launch { container.saveWarningVibration(VibrationPreset.valueOf(n)) } },
                onSetCriticalVibration = { n -> scope.launch { container.saveCriticalVibration(VibrationPreset.valueOf(n)) } },
                onSetWarningSoundOn = { on -> scope.launch { container.saveWarningSoundOn(on) } },
                onSetCriticalSoundOn = { on -> scope.launch { container.saveCriticalSoundOn(on) } },
                onSetBypassDnd = { on -> scope.launch { container.saveBypassDnd(on) } },
                onSetRepeatCadence = { m -> scope.launch { container.saveRepeatCadence(m) } },
                onSetMinActuation = { m -> scope.launch { container.saveMinActuationMin(m) } },
                onSetSnoozeMin = { m -> scope.launch { container.setSnoozeMin(m) } },
                onPreviewVibration = { n -> container.previewVibration(n) },
            )
        }
        composable("settings/calculator") {
            val scope = rememberCoroutineScope()
            val ss = container.settingsStore
            val objective by ss.calcObjective.collectAsState(SettingsStore.OBJ_KOVATCHEV)
            val tLow by ss.calcTargetLow.collectAsState(70.0)
            val tHigh by ss.calcTargetHigh.collectAsState(180.0)
            val tMid by ss.calcTargetMid.collectAsState(110.0)
            val hypoW by ss.calcHypoWeight.collectAsState(3.0)
            val hyperW by ss.calcHyperWeight.collectAsState(1.0)
            val predLow by ss.calcPredictedLow.collectAsState(70.0)
            val iobCeil by ss.calcIobCeiling.collectAsState(12.0)
            val gridMax by ss.calcGridMaxU.collectAsState(15.0)
            val gridStep by ss.calcGridStepU.collectAsState(0.5)
            val rPred by ss.railPredictedLow.collectAsState(true)
            val rIob by ss.railIobCeiling.collectAsState(true)
            val rConfirm by ss.railConfirm.collectAsState(true)
            val rHypo by ss.railHypoTreatment.collectAsState(true)
            CalculatorSettingsScreen(
                objectiveOptions = CALC_OBJECTIVES.map { (key, label) -> key to stringResource(label) },
                objective = objective,
                targetLow = tLow, targetHigh = tHigh, targetMid = tMid,
                hypoWeight = hypoW, hyperWeight = hyperW,
                predictedLow = predLow, iobCeiling = iobCeil,
                gridMaxU = gridMax, gridStepU = gridStep,
                railPredictedLow = rPred, railIobCeiling = rIob,
                railConfirm = rConfirm, railHypoTreatment = rHypo,
                onSetObjective = { k -> scope.launch { ss.setCalcObjective(k) } },
                onSetTarget = { lo, hi, mid -> scope.launch { ss.setCalcTarget(lo, hi, mid) } },
                onSetAsymmetry = { hypo, hyper -> scope.launch { ss.setCalcAsymmetry(hypo, hyper) } },
                onSetPredictedLow = { v -> scope.launch { ss.setCalcPredictedLow(v) } },
                onSetIobCeiling = { v -> scope.launch { ss.setCalcIobCeiling(v) } },
                onSetGrid = { mx, st -> scope.launch { ss.setCalcGrid(mx, st) } },
                onSetRailPredictedLow = { on -> scope.launch { ss.setRail(SettingsStore.RAIL_PREDICTED_LOW, on) } },
                onSetRailIobCeiling = { on -> scope.launch { ss.setRail(SettingsStore.RAIL_IOB, on) } },
                onSetRailConfirm = { on -> scope.launch { ss.setRail(SettingsStore.RAIL_CONFIRM, on) } },
                onSetRailHypoTreatment = { on -> scope.launch { ss.setRail(SettingsStore.RAIL_HYPO, on) } },
            )
        }
        composable("settings/curves") {
            val scope = rememberCoroutineScope()
            val hi = CurveEngine.Presets.carbGammaForGi(100.0)
            val lo = CurveEngine.Presets.carbGammaForGi(0.0)
            val carbEnc by container.settingsStore.carbBezier.collectAsState(null)
            val insEnc by container.settingsStore.insulinBezier.collectAsState(null)
            val carbCurve = remember(carbEnc) { BezierCurve.decode(carbEnc) ?: BezierCurve.default(180.0) }
            val insulinCurve = remember(insEnc) { BezierCurve.decode(insEnc) ?: BezierCurve.default(300.0) }
            val carbEquiv by container.settingsStore.carbEquivPerMin
                .collectAsState(ExerciseDisposal.DEFAULT_CARB_EQUIV_PER_MIN)
            val insulinPresets by produceState(emptyList<InsulinPresetSpec>()) { value = container.insulinPresetCatalog() }
            CurveParamsScreen(
                params = CurveParams(
                    insulinPresets = insulinPresets,
                    carbHighGiK = hi.first, carbHighGiTheta = hi.second,
                    carbLowGiK = lo.first, carbLowGiTheta = lo.second,
                    exerciseK = ExerciseDisposal.K, exerciseTheta = ExerciseDisposal.THETA,
                ),
                carbCurve = carbCurve,
                insulinCurve = insulinCurve,
                onSaveCarbCurve = { c -> scope.launch { container.settingsStore.setCarbBezier(BezierCurve.encode(c)) } },
                onSaveInsulinCurve = { c -> scope.launch { container.settingsStore.setInsulinBezier(BezierCurve.encode(c)) } },
                exerciseCarbEquivPerMin = carbEquiv,
                exerciseCarbEquivRange =
                    ExerciseDisposal.MIN_CARB_EQUIV_PER_MIN..ExerciseDisposal.MAX_CARB_EQUIV_PER_MIN,
                onSetExerciseCarbEquivPerMin = { g ->
                    scope.launch { container.settingsStore.setCarbEquivPerMin(g) }
                },
            )
        }
        composable("settings/games") {
            val scope = rememberCoroutineScope()
            val props by container.settingsStore.gameProps.collectAsState(GamePropDensity.Sparse)
            val music by container.settingsStore.runMusic.collectAsState(true)
            val effects by container.settingsStore.runEffects.collectAsState(true)
            val stats by container.settingsStore.runStats.collectAsState(false)
            val prefs = RunPrefs(music, effects, stats)
            val bests by container.gameBests.collectAsState()
            GameSettingsScreen(
                hasBests = bests.drivePerKm > 0 || bests.golfVsPar != null,
                onResetBests = container::clearGameBests,
                props = props,
                onSetProps = { d -> scope.launch { container.settingsStore.setGameProps(d) } },
                run = prefs,
                onSetRun = { p ->
                    scope.launch {
                        if (p.music != prefs.music) container.settingsStore.setRunMusic(p.music)
                        if (p.effects != prefs.effects) container.settingsStore.setRunEffects(p.effects)
                        if (p.stats != prefs.stats) container.settingsStore.setRunStats(p.stats)
                    }
                },
            )
        }
        composable("settings/background") {
            val context = LocalContext.current
            var access by remember { mutableStateOf(BackgroundControls.read(context)) }
            // Every fix happens on a system page; the state is re-read on the way back.
            LifecycleResumeEffect(Unit) {
                access = BackgroundControls.read(context)
                onPauseOrDispose {}
            }
            BackgroundSettingsScreen(access = access, onFix = { BackgroundControls.open(context, it) })
        }
        composable("settings/power") {
            val scope = rememberCoroutineScope()
            val enabled by container.settingsStore.lowPowerEnabled.collectAsState(true)
            val pct by container.settingsStore.lowPowerPercent.collectAsState(SettingsStore.DEFAULT_LOW_POWER_PCT)
            val osSaver by container.settingsStore.lowPowerUseOsSaver.collectAsState(true)
            PowerSettingsScreen(
                enabled = enabled, percent = pct, useOsSaver = osSaver,
                onSetEnabled = { on -> scope.launch { container.settingsStore.setLowPowerEnabled(on) } },
                onSetPercent = { p -> scope.launch { container.settingsStore.setLowPowerPercent(p) } },
                onSetUseOsSaver = { on -> scope.launch { container.settingsStore.setLowPowerUseOsSaver(on) } },
            )
        }
        composable("settings/privacy") {
            val activity = LocalContext.current.findMainActivity()
            val scope = rememberCoroutineScope()
            val ss = container.settingsStore
            val lockOn by ss.appLockEnabled.collectAsState(false)
            val timeoutMin by ss.appLockTimeoutMin.collectAsState(SettingsStore.APP_LOCK_TIMEOUTS_MIN.first())
            val blockScreenshots by ss.blockScreenshots.collectAsState(false)
            val hideRecents by ss.hideRecents.collectAsState(false)
            val offline by ss.offline.collectAsState(false)
            val nsUrl by ss.nightscoutUrl.collectAsState(null)
            val nsSwitch by ss.nightscoutSwitch.collectAsState(false)
            val nsLastSent by ss.nightscoutLastSentMs.collectAsState(null)
            val linkDevices by container.linkDevices.collectAsState()
            val backupFolderUri by ss.backupFolderUri.collectAsState(null)
            val backupFolder by ss.backupFolderLabel.collectAsState(null)
            val backupEncrypted by ss.backupEncrypted.collectAsState(false)
            val mapTiles by ss.mapTiles.collectAsState(true)
            val systemBackup by ss.systemBackup.collectAsState(false)
            val systemBackupE2eOnly by ss.systemBackupE2eOnly.collectAsState(true)
            val medHideNames by ss.medHideNames.collectAsState(true)
            val recordSteps by ss.recordSteps.collectAsState(false)
            val analyze by ss.analyze.collectAsState(false)
            val analyzeUrl by ss.analyzeUrl.collectAsState(null)
            val setRecordSteps = rememberRecordStepsSetter(container)
            // The secret is in the Keystore, not kv, so "sending" is asked of the config itself.
            val nsSending by produceState(false, nsUrl, nsSwitch) {
                value = runCatching { container.nightscoutConfigStore.current() != null }.getOrDefault(false)
            }
            var lockAvailable by remember { mutableStateOf(false) }
            LifecycleResumeEffect(Unit) {
                lockAvailable = activity != null && AppLockAuth.available(activity)
                onPauseOrDispose {}
            }
            PrivacySettingsScreen(
                lockAvailable = lockAvailable,
                lockEnabled = lockOn,
                timeoutMin = timeoutMin,
                timeoutOptionsMin = SettingsStore.APP_LOCK_TIMEOUTS_MIN,
                // Turning it on proves the prompt works here, so it cannot lock the user out.
                onSetLockEnabled = { on ->
                    if (!on) {
                        scope.launch { ss.setAppLockEnabled(false) }
                    } else {
                        activity?.authenticate { ok -> if (ok) container.appScope.launch { ss.setAppLockEnabled(true) } }
                    }
                },
                onSetTimeoutMin = { m -> scope.launch { ss.setAppLockTimeoutMin(m) } },
                blockScreenshots = blockScreenshots,
                onSetBlockScreenshots = { on -> scope.launch { ss.setBlockScreenshots(on) } },
                hideRecents = hideRecents,
                onSetHideRecents = { on -> scope.launch { ss.setHideRecents(on) } },
                offline = offline,
                onSetOffline = { on -> scope.launch { ss.setOffline(on) } },
                destinations = OutboundDestinations(
                    nightscoutUrl = nsUrl,
                    nightscoutSending = nsSending,
                    nightscoutLastSentMs = nsLastSent,
                    linkPaired = linkDevices.size,
                    backupFolder = backupFolder.takeIf { backupFolderUri != null },
                    backupEncrypted = backupEncrypted,
                    polyphemusUrl = analyzeUrl,
                    polyphemusOn = analyze,
                ),
                onOpenNightscout = { navController.navigate("settings/nightscout") },
                onOpenLink = { navController.navigate("security") },
                onOpenBackup = { navController.navigate("backup") { launchSingleTop = true } },
                mapTiles = mapTiles,
                onSetMapTiles = { on -> scope.launch { ss.setMapTiles(on) } },
                systemBackup = systemBackup,
                onSetSystemBackup = { on -> scope.launch { ss.setSystemBackup(on) } },
                systemBackupE2eOnly = systemBackupE2eOnly,
                onSetSystemBackupE2eOnly = { on -> scope.launch { ss.setSystemBackupE2eOnly(on) } },
                medHideNames = medHideNames,
                onSetMedHideNames = { on -> scope.launch { ss.setMedHideNames(on) } },
                recordSteps = recordSteps,
                onSetRecordSteps = setRecordSteps,
                onOpenPolyphemus = { navController.navigate("settings/polyphemus") { launchSingleTop = true } },
            )
        }
        composable("settings/polyphemus") {
            val ss = container.settingsStore
            val ctl = container.analyzeController
            val state by ctl.state.collectAsState()
            val enabled by ss.analyze.collectAsState(false)
            val offline by ss.offline.collectAsState(false)
            val url by ss.analyzeUrl.collectAsState(null)
            val cleartext by ss.analyzeCleartext.collectAsState(false)
            val keepFaces by ss.analyzeKeepFaces.collectAsState(true)
            val meteredOk by ss.analyzeMeteredOk.collectAsState(false)
            LaunchedEffect(enabled, offline, url) { if (enabled && !offline && url != null) ctl.refresh() }
            PolyphemusSettingsScreen(
                enabled = enabled,
                onSetEnabled = { on -> container.appScope.launch { ss.setAnalyze(on) } },
                offline = offline,
                url = url,
                cleartext = cleartext,
                urlLocked = state.signedIn,
                onSaveUrl = { u, plain -> container.appScope.launch { ctl.saveServer(u, plain) } },
                keepFaces = keepFaces,
                onSetKeepFaces = { on -> container.appScope.launch { container.analyzeSettings.setKeepFaces(on) } },
                meteredOk = meteredOk,
                onSetMeteredOk = { on -> container.appScope.launch { container.analyzeSettings.setMeteredOk(on) } },
                account = {
                    PolyphemusAccount(
                        state = state,
                        enabled = enabled,
                        offline = offline,
                        serverUrl = url,
                        actions = AccountActions(
                            fetch = ctl::fetch,
                            redeem = ctl::redeem,
                            setup = ctl::setup,
                            dismiss = ctl::dismiss,
                            cancel = ctl::cancel,
                            forget = ctl::forget,
                            discardLostKeys = ctl::discardLostKeys,
                            setLevel = ctl::setLevel,
                        ),
                    )
                },
            )
        }
        composable("settings/trackers") {
            val on by container.trackers.collectAsState(null)
            val recordSteps by container.settingsStore.recordSteps.collectAsState(false)
            val setRecordSteps = rememberRecordStepsSetter(container)
            val chosen = on ?: return@composable
            TrackersSettingsScreen(
                rows = trackerRows().map { (id, label) -> TrackerRow(id, stringResource(label), id in chosen) },
                onSet = { id, v -> container.appScope.launch { container.setTracker(id, v) } },
                recordSteps = recordSteps,
                onSetRecordSteps = setRecordSteps,
            )
        }
        composable("settings/permissions") {
            val context = LocalContext.current
            var rows by remember { mutableStateOf(emptyList<PermissionRow>()) }
            // Grants change on a system page; re-read on the way back.
            LifecycleResumeEffect(Unit) {
                rows = DeclaredPermissions.read(context)
                onPauseOrDispose {}
            }
            PermissionsScreen(
                rows = rows,
                onOpenSystem = {
                    val pkg = Uri.fromParts("package", context.packageName, null)
                    runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)) }
                },
            )
        }
        composable("settings/data") {
            val resetting by container.resetting.collectAsState()
            DataSettingsScreen(
                resetting = resetting,
                onOpenBackup = { navController.navigate("backup") { launchSingleTop = true } },
                onOpenExport = { navController.navigate("export") { launchSingleTop = true } },
                onOpenReport = { navController.navigate("report") { launchSingleTop = true } },
                onReset = container::eraseAllAndRestart,
            )
        }
        composable("backup") {
            BackupRoute(container, onNotice)
        }
        composable("export") {
            ExportRoute(container, emptyList())
        }
        composable("export/{types}") { entry ->
            ExportRoute(container, ExportKind.decode(entry.arguments?.getString("types").orEmpty()))
        }
        composable("report") {
            com.t1dm.app.stats.HealthReportRoute(container)
        }
        composable("settings/link") {
            val devices by container.linkDevices.collectAsState()
            LinkSettingsScreen(
                devices = devices.map { (it.deviceName ?: "-") to it.phase.name.lowercase().replace('_', ' ') },
                onOpenSecurity = { navController.navigate("security") },
            )
        }
        composable("settings/forecast") {
            val scope = rememberCoroutineScope()
            val ss = container.settingsStore
            val hours by container.warmupHoursSetting.collectAsState(24)
            val mode by ss.forecastMode.collectAsState(SettingsStore.FORECAST_MODE_ADAPTIVE)
            val period by ss.forecastPeriodMin.collectAsState(SettingsStore.DEFAULT_FORECAST_PERIOD_MIN)
            val logDebounce by ss.logReforecastDebounceS
                .collectAsState(SettingsStore.DEFAULT_LOG_REFORECAST_DEBOUNCE_S)
            val thermalOn by container.thermalGateEnabled.collectAsState(SettingsStore.DEFAULT_THERMAL_ON)
            val maxC by container.inferenceMaxTempC.collectAsState(SettingsStore.DEFAULT_MAX_TEMP_C)
            val warn by container.thermalWarnMarginC.collectAsState(SettingsStore.DEFAULT_WARN_MARGIN_C)
            ForecastSettingsScreen(
                warmupHoursValue = hours,
                onSetWarmupHours = { h -> scope.launch { container.setWarmupHours(h) } },
                adaptive = mode == SettingsStore.FORECAST_MODE_ADAPTIVE,
                periodMinutes = period,
                logDebounceSeconds = logDebounce,
                onSetAdaptive = { on ->
                    scope.launch {
                        ss.setForecastMode(if (on) SettingsStore.FORECAST_MODE_ADAPTIVE else SettingsStore.FORECAST_MODE_TIMED)
                    }
                },
                onSetPeriodMinutes = { m -> scope.launch { ss.setForecastPeriodMin(m) } },
                onSetLogDebounceSeconds = { sec -> scope.launch { ss.setLogReforecastDebounceS(sec) } },
                thermalOn = thermalOn,
                maxTempC = maxC,
                warnMarginC = warn,
                onSetThermalEnabled = { on -> scope.launch { container.setThermalGateEnabled(on) } },
                onSetMaxTempC = { c -> scope.launch { container.setInferenceMaxTempC(c) } },
                onSetWarnMarginC = { c -> scope.launch { container.setThermalWarnMarginC(c) } },
            )
        }
        composable("settings/temperature") {
            val scope = rememberCoroutineScope()
            val ss = container.settingsStore
            // One atomic config: each per-field edit re-saves the tuple with its siblings.
            val enabled by ss.overTempEnabled.collectAsState(SettingsStore.DEFAULT_OVERTEMP_ENABLED)
            val alertC by ss.overTempAlertC.collectAsState(SettingsStore.DEFAULT_OVERTEMP_ALERT_C)
            val clearC by ss.overTempClearC.collectAsState(SettingsStore.DEFAULT_OVERTEMP_CLEAR_C)
            val critical by ss.overTempCritical.collectAsState(SettingsStore.DEFAULT_OVERTEMP_CRITICAL)
            DeviceTempAlertScreen(
                enabled = enabled,
                alertC = alertC,
                clearC = clearC,
                critical = critical,
                onSetEnabled = { v -> scope.launch { container.saveOverTempConfig(v, alertC, clearC, critical) } },
                onSetAlertC = { v -> scope.launch { container.saveOverTempConfig(enabled, v, clearC, critical) } },
                onSetClearC = { v -> scope.launch { container.saveOverTempConfig(enabled, alertC, v, critical) } },
                onSetCritical = { v -> scope.launch { container.saveOverTempConfig(enabled, alertC, clearC, v) } },
            )
        }
        composable("settings/nightscout") {
            val scope = rememberCoroutineScope()
            var busy by remember { mutableStateOf(false) }
            var status by remember { mutableStateOf<String?>(null) }
            val lastError by container.nightscoutError.collectAsState()
            // Read once: the field below is uncontrolled after first composition anyway.
            var initial by remember { mutableStateOf<Triple<String, Boolean, Boolean>?>(null) }
            var cleartextHost by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(Unit) {
                cleartextHost = container.nightscoutConfigStore.cleartextHost()
                initial = Triple(
                    container.nightscoutConfigStore.url() ?: "",
                    container.nightscoutConfigStore.hasSecret(),
                    container.nightscoutConfigStore.enabled(),
                )
            }
            val holdMin by container.pushHoldMin.collectAsState(SettingsStore.DEFAULT_PUSH_HOLD_MIN)
            val offline by container.settingsStore.offline.collectAsState(false)
            val loaded = initial
            if (loaded != null) {
                NightscoutSettingsScreen(
                    initialUrl = loaded.first,
                    hasSecret = loaded.second,
                    initialEnabled = loaded.third,
                    busy = busy,
                    status = status,
                    lastError = lastError?.text(),
                    holdMin = holdMin,
                    holdMaxMin = SettingsStore.MAX_PUSH_HOLD_MIN,
                    cleartextHost = cleartextHost,
                    offline = offline,
                    onSave = { url, secret, enabled, allowCleartext ->
                        scope.launch {
                            busy = true
                            status = container.saveNightscoutBridge(url, secret, enabled, allowCleartext)
                            cleartextHost = container.nightscoutConfigStore.cleartextHost()
                            initial = Triple(url, loaded.second || secret.isNotBlank(), enabled)
                            busy = false
                        }
                    },
                    onTest = {
                        scope.launch {
                            busy = true
                            status = container.probeNightscout()
                            busy = false
                        }
                    },
                    onSetHoldMin = { m -> scope.launch { container.setPushHoldMin(m) } },
                    onRemove = {
                        scope.launch {
                            busy = true
                            // Runs on the app scope: leaving the screen must not stop it halfway.
                            container.removeNightscoutBridge().join()
                            val store = container.nightscoutConfigStore
                            status = null
                            cleartextHost = store.cleartextHost()
                            initial = Triple(store.url() ?: "", store.hasSecret(), store.enabled())
                            busy = false
                        }
                    },
                )
            }
        }
        composable("settings/cgm") {
            // The label, not the descriptor: it obeys the sensor-name privacy setting.
            val activeLabel by container.authoritativeSourceLabel.collectAsState(null)
            val latest by container.latestReading.collectAsState(null)
            val scope = rememberCoroutineScope()
            val cgm by container.cgmPanel.collectAsState()
            CgmSettingsScreen(
                activeSourceName = activeLabel,
                activeStatus = activeLabel?.let { stringResource(R.string.app_cgm_active) },
                activeRssi = latest?.rssi,
                // Absent, not defaulted, while there is no authoritative sensor on record.
                warmupMin = cgm.sensors.firstOrNull { it.authoritative }?.warmupWindowMin,
                onSetWarmupMin = { m -> scope.launch { container.setSensorWarmupMin(m) } },
            )
        }
        composable("logs") {
            val scope = rememberCoroutineScope()
            var logPage by rememberSaveable { mutableIntStateOf(0) }
            val pageFeed = remember(logPage) {
                val start = logPage * LOG_PAGE_ROWS
                val end = start + LOG_PAGE_ROWS
                // One row past the page: its presence is what enables ›.
                container.loggedEntryFeed(end + 1).map { rows ->
                    val slice = rows.subList(minOf(start, rows.size), minOf(end, rows.size))
                    LogPage(start, slice, hasNext = rows.size > end)
                }
            }
            val page by pageFeed.collectAsState(EMPTY_LOG_PAGE)
            // Emptied by deletes: step back until a page holds rows.
            LaunchedEffect(page) {
                if (page.entries.isEmpty() && page.start > 0) logPage = page.start / LOG_PAGE_ROWS - 1
            }
            val mood by container.latestMood.collectAsState(null)
            val insulins by container.insulinChoices.collectAsState(emptyList())
            LogsScreen(
                entries = page.entries,
                currentMood = mood,
                // Container scope: leaving the panel mid-write must not cancel the push.
                onPickMood = { m -> container.appScope.launch { container.saveMood(m) } },
                // Says nothing on success: the row leaving the list is the feedback.
                onDelete = { entry ->
                    container.appScope.launch { container.deleteLoggedEntry(entry) }
                },
                onEdit = { entry, edit -> container.appScope.launch { container.applyLogEdit(entry, edit) } },
                insulins = insulins,
                firstRow = page.start,
                hasNext = page.hasNext,
                onPrev = { if (logPage > 0) logPage -= 1 },
                onNext = { logPage += 1 },
            )
        }
    }
    }
}

/** Writes nothing. Solver runs on t1dm-game, never t1dm-inference or a shared default worker. */
@Composable
private fun DashboardGamePanel(
    container: AppContainer,
    modifier: Modifier,
    kind: GameKind,
    spanMinutes: Float,
    // The panel's own clock: a second derivation would drift from the axis the chart just drew.
    predictedClock: PredictedClock?,
    onReady: () -> Unit,
    onExit: () -> Unit,
    // The route's live values: a collect started here reads its defaults when the scene is built.
    range: com.t1dm.data.settings.BgRange,
    paintStrokes: List<com.t1dm.core.model.PaintStroke>,
) {
    val glucoseUnit by container.statsRepository.unitSpace.collectAsState(UnitSpace.MgDl)
    val propDensity by container.gameProps.collectAsState()
    val bests by container.gameBests.collectAsState()
    val alarm by container.alarmState.collectAsState()
    val predicted by container.predictiveAlertRaised.collectAsState()
    val biohacker by container.biohackerMode.collectAsState(false)
    // Fetched from the FFI so the art uses the same numbers the solver was built with.
    val tuning by produceState<CarTuning?>(null, kind) {
        value = if (kind != GameKind.Drive) null else withContext(container.dispatchers.default) {
            runCatching { container.nativeCore.defaultCarTuning() }.getOrNull()
        }
    }
    val golfTuning by produceState<GolfTuning?>(null, kind) {
        value = if (kind != GameKind.Golf) null else withContext(container.dispatchers.default) {
            runCatching { container.nativeCore.defaultGolfTuning() }.getOrNull()
        }
    }
    // CRITICAL only; biohacker mode fail-opens §3.6 PRESENTATION except over-temperature.
    val alarmRaised = (
        alarm.alarms.any { it.severity == AlarmSeverity.CRITICAL } ||
            alarm.overTemperature != null ||
            predicted
        ) && (!biohacker || alarm.overTemperature != null)
    when (kind) {
        GameKind.Drive -> GameScreen(
            modifier = modifier,
            thresholds = container.alarmConfig.thresholds,
            onReady = onReady,
            spanMinutes = spanMinutes,
            predictedClock = predictedClock,
            unit = glucoseUnit,
            kovatchevF = container.nativeCore::kovatchevF,
            rangeMinMgdl = range.minMgdl,
            rangeMaxMgdl = range.maxMgdl,
            paintStrokes = paintStrokes,
            carTuning = tuning,
            propDensity = propDensity,
            readingsFrom = container::gameReadings,
            openWorld = { terrain, t, o -> container.nativeCore.createGameWorld(terrain, t, o) },
            gameDispatcher = container.dispatchers.game,
            alarmRaised = alarmRaised,
            onExit = onExit,
            bests = bests,
            onResult = container::recordDriveRun,
        )
        GameKind.Golf -> GolfScreen(
            modifier = modifier,
            thresholds = container.alarmConfig.thresholds,
            onReady = onReady,
            spanMinutes = spanMinutes,
            predictedClock = predictedClock,
            unit = glucoseUnit,
            kovatchevF = container.nativeCore::kovatchevF,
            rangeMinMgdl = range.minMgdl,
            rangeMaxMgdl = range.maxMgdl,
            paintStrokes = paintStrokes,
            golfTuning = golfTuning,
            propDensity = propDensity,
            readingsFrom = container::gameReadings,
            openWorld = { terrain, t, o -> container.nativeCore.createGolfWorld(terrain, t, o) },
            gameDispatcher = container.dispatchers.game,
            alarmRaised = alarmRaised,
            onExit = onExit,
            bests = bests,
            onResult = container::recordGolfRound,
        )
    }
}
