package com.polyphemus.feature.exercise

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.text
import com.polyphemus.core.model.UiText
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.KeyValueTable
import com.polyphemus.core.design.LogEdit
import com.polyphemus.core.design.LoggedEntryDialog
import com.polyphemus.core.design.fadingEdges
import com.polyphemus.core.design.logTimeLabel
import com.polyphemus.core.design.panelCardColors
import com.polyphemus.core.design.rememberHapticDetent
import com.polyphemus.core.design.verticalScrollbar
import com.polyphemus.core.model.AlertThresholds
import com.polyphemus.core.model.EXERCISE_MAX_BOUT_MS
import com.polyphemus.core.model.ExerciseSession
import com.polyphemus.core.model.InsulinChoice
import com.polyphemus.core.model.LoggedEntry
import com.polyphemus.core.model.TrackPoint
import com.polyphemus.core.model.UnitSpace
import com.polyphemus.ui.graph.GraphFrame
import com.polyphemus.ui.graph.SessionScrubGraph
import com.polyphemus.ui.graph.scrubCursorOf
import com.polyphemus.ui.graph.rememberGraphText
import com.polyphemus.ui.graph.sessionScrubRows

/** session null = loading. */
@Composable
fun ExerciseSessionScreen(
    session: ExerciseSession?,
    gridMs: Long,
    /** Where an unfinished bout's window ends. */
    nowMs: Long,
    track: List<TrackPoint> = emptyList(),
    frame: GraphFrame = GraphFrame.EMPTY,
    unit: UnitSpace = UnitSpace.MgDl,
    kovatchevF: ((Double) -> Double)? = null,
    thresholds: AlertThresholds? = null,
    /** Loaded over exactly reviewWindow, not the live Logs feed (bounded at a few hundred rows). */
    logEntries: List<LoggedEntry> = emptyList(),
    insulins: List<InsulinChoice> = emptyList(),
    onEditLog: ((LoggedEntry, LogEdit) -> Unit)? = null,
    onDeleteLog: ((LoggedEntry) -> Unit)? = null,
    rangeMinMgdl: Int? = null,
    rangeMaxMgdl: Int? = null,
    /** Whether the map may fetch basemap tiles from the network. */
    mapTiles: Boolean = false,
) {
    if (session == null) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Text(
                stringResource(R.string.exercise_no_session),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
            )
        }
        return
    }

    val scroll = rememberScrollState()
    val window = reviewWindow(session, nowMs)
    val spanMs = window.last - window.first
    var fraction by remember(session.id) { mutableFloatStateOf(0f) }
    val cursorMs = scrubCursorOf(window.first, spanMs, fraction, gridMs)
    // Unsnapped: the grid is the glucose record's, and a 5-min hop skips most of a track.
    val trackMs = window.first + (fraction.coerceIn(0f, 1f).toDouble() * spanMs).toLong()
    val detent = rememberHapticDetent(HapticEvent.ScrubTick)
    val logMarkers = remember(logEntries) { logEntries.map { it.marker } }
    var tappedLogs by remember { mutableStateOf<List<LoggedEntry>>(emptyList()) }

    Column(
        Modifier.fillMaxSize().verticalScrollbar(scroll).fadingEdges(scroll).verticalScroll(scroll)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(kindLabel(session.kind), style = MaterialTheme.typography.titleMedium)
        Text(
            logTimeLabel(session.startMs, session.tzOffsetMin),
            style = MaterialTheme.typography.bodySmall,
        )
        Text(summaryLine(session), style = MaterialTheme.typography.bodyMedium)
        interruptedNote(session)?.let {
            Text(it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }

        if (track.isEmpty()) {
            Text(
                stringResource(R.string.exercise_no_track),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
            )
        } else {
            Card(colors = panelCardColors(), modifier = Modifier.fillMaxWidth()) {
                // The slider drives the dot, not the camera.
                ExerciseMap(
                    track,
                    Modifier.fillMaxWidth().height(MAP_HEIGHT),
                    cursor = trackPositionAt(track, trackMs),
                    tiles = mapTiles,
                )
            }
        }

        SessionScrubGraph(
            frame = frame,
            cursorMs = cursorMs,
            windowStartMs = window.first,
            windowSpanMs = spanMs,
            sessionStartMs = session.startMs,
            sessionEndMs = session.endMs ?: nowMs,
            modifier = Modifier.fillMaxWidth().height(GRAPH_HEIGHT),
            unit = unit,
            kovatchevF = kovatchevF,
            thresholds = thresholds,
            logMarkers = logMarkers,
            onMarkerTap = { hits -> tappedLogs = hits.mapNotNull { logEntries.getOrNull(it) } },
            tzOffsetMin = session.tzOffsetMin,
            rangeMinMgdl = rangeMinMgdl,
            rangeMaxMgdl = rangeMaxMgdl,
        )

        Slider(
            value = fraction,
            onValueChange = { f ->
                fraction = f
                // The grid slot, never the raw Float: a pointer-move stream saturates the LRA.
                if (gridMs > 0L) detent.at(scrubCursorOf(window.first, spanMs, f, gridMs) / gridMs)
            },
        )

        KeyValueTable(
            sessionScrubRows(frame, cursorMs, gridMs, unit, session.tzOffsetMin, rememberGraphText()),
            numeric = true,
        )
    }

    if (tappedLogs.isNotEmpty()) {
        LoggedEntryDialog(
            entries = tappedLogs,
            insulins = insulins,
            onEdit = onEditLog,
            onDelete = onDeleteLog,
        ) { tappedLogs = emptyList() }
    }
}

/** The bout itself, padded about its middle to REVIEW_MIN_SPAN_MS; unfinished runs to nowMs. */
fun reviewWindow(session: ExerciseSession, nowMs: Long): LongRange {
    val end = (session.endMs ?: nowMs).coerceAtLeast(session.startMs)
    val pad = (REVIEW_MIN_SPAN_MS - (end - session.startMs)).coerceAtLeast(0L)
    return (session.startMs - pad / 2)..(end + (pad - pad / 2))
}

/** Flag means only 'not the user': hit EXERCISE_MAX_BOUT_MS, else cut short by process death. */
internal fun interruptedNote(session: ExerciseSession): UiText? {
    if (!session.interrupted) return null
    val ranMs = (session.endMs ?: session.startMs) - session.startMs
    return if (ranMs >= EXERCISE_MAX_BOUT_MS) {
        UiText.res(R.string.exercise_ended_at_limit, EXERCISE_MAX_BOUT_MS / 3_600_000L)
    } else {
        UiText.res(R.string.exercise_ended_early)
    }
}

/** Six 5-min grid slots: fewer and a short bout's trace is one or two readings. */
private const val REVIEW_MIN_SPAN_MS = 30L * 60_000L

private val MAP_HEIGHT = 200.dp
private val GRAPH_HEIGHT = 200.dp
