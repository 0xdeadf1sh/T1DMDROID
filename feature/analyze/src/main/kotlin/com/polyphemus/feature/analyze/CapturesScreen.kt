package com.polyphemus.feature.analyze

import android.graphics.Bitmap
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.polyphemus.analyze.AnalyzeState
import com.polyphemus.analyze.Fail
import com.polyphemus.analyze.JobInfo
import com.polyphemus.analyze.Keys
import com.polyphemus.analyze.store.Report
import com.polyphemus.analyze.face.FaceCovariates
import com.polyphemus.analyze.specialist.SkinMeta
import com.polyphemus.analyze.store.Capture
import com.polyphemus.analyze.store.CaptureKind
import com.polyphemus.core.model.TwinVital
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What the gallery can ask for; the app routes each to the capture store or the controller. */
class CapturesActions(
    val thumb: suspend (String) -> Bitmap?,
    val image: suspend (Capture) -> Bitmap?,
    val delete: (Set<String>) -> Unit,
    val runFace: (Capture, FaceCovariates) -> Unit,
    val runSpecialist: (Capture, SkinMeta?) -> Unit,
    val cancel: () -> Unit,
    val dismiss: () -> Unit,
    val openSettings: () -> Unit,
    val openReport: (String) -> Unit,
    /** Switch on, server saved when given, then redeem and setup; false when the URL is refused. */
    val connect: suspend (url: String?, allowCleartext: Boolean, code: String?) -> Boolean,
)

/** Where analysis stands before a job can be sent. */
class AnalyzeGate(val enabled: Boolean, val offline: Boolean, val serverUrl: String?, val cleartext: Boolean) {
    val serverSet: Boolean get() = !serverUrl.isNullOrBlank()
}

/** Grid of captures; a tap enlarges one with its details, a long press starts a selection. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CapturesScreen(
    captures: List<Capture>,
    /** Newest first; each names the capture it came from. */
    reports: List<Report>,
    state: AnalyzeState,
    gate: AnalyzeGate,
    actions: CapturesActions,
    modifier: Modifier = Modifier,
    openId: String? = null,
    /** Opens the analyze prompt once, on this capture. */
    askId: String? = null,
) {
    val thumbs = remember { ThumbCache() }
    var openedId by rememberSaveable { mutableStateOf(openId) }
    var selected by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var askDelete by remember { mutableStateOf<Set<String>?>(null) }
    val open = openedId?.let { id -> captures.indexOfFirst { it.id == id }.takeIf { it >= 0 } }
    val analysed = remember(reports) { reports.mapTo(HashSet()) { it.capture } }

    askDelete?.let { ids ->
        AlertDialog(
            onDismissRequest = { askDelete = null },
            text = { Text(stringResource(R.string.captures_delete_confirm, ids.size)) },
            confirmButton = {
                TextButton(onClick = {
                    actions.delete(ids)
                    selected = selected - ids
                    if (openedId in ids) openedId = null
                    askDelete = null
                }) { Text(stringResource(R.string.analyze_delete)) }
            },
            dismissButton = { TextButton(onClick = { askDelete = null }) { Text(stringResource(R.string.analyze_cancel)) } },
        )
    }

    if (open != null) {
        BackHandler { openedId = null }
        CaptureDetail(
            captures, reports, open, state, gate, actions, thumbs, askId,
            onPage = { openedId = captures[it].id },
            onDelete = { askDelete = setOf(it) },
            modifier,
        )
        return
    }

    Column(modifier.fillMaxSize()) {
        if (selected.isNotEmpty()) {
            BackHandler { selected = emptySet() }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.captures_selected, selected.size), Modifier.weight(1f))
                TextButton(onClick = { selected = captures.mapTo(HashSet()) { it.id } }) { Text(stringResource(R.string.captures_all)) }
                TextButton(onClick = { askDelete = selected }) { Text(stringResource(R.string.analyze_delete)) }
            }
        }
        if (captures.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(stringResource(R.string.captures_empty)) }
            return@Column
        }
        LazyVerticalGrid(
            GridCells.Adaptive(112.dp),
            Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(captures, key = { it.id }) { c ->
                val on = c.id in selected
                val toggle = { selected = if (on) selected - c.id else selected + c.id }
                Box(
                    Modifier
                        .aspectRatio(1f)
                        .combinedClickable(
                            onClick = { if (selected.isEmpty()) openedId = c.id else toggle() },
                            onLongClick = toggle,
                        )
                        .then(if (on) Modifier.border(3.dp, MaterialTheme.colorScheme.secondary) else Modifier),
                ) {
                    Thumb(c.id, thumbs, actions.thumb, Modifier.fillMaxSize())
                    if (c.id in analysed) {
                        Text(
                            stringResource(modelText(c.kind.model)),
                            Modifier.align(Alignment.BottomStart).background(MaterialTheme.colorScheme.background.copy(alpha = 0.7f))
                                .padding(horizontal = 4.dp),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Thumb(id: String, cache: ThumbCache, load: suspend (String) -> Bitmap?, modifier: Modifier) {
    val img by produceState(cache.get(id), id) { if (value == null) value = load(id)?.asImageBitmap()?.also { cache.put(id, it) } }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
        img?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

@Composable
private fun CaptureDetail(
    captures: List<Capture>,
    reports: List<Report>,
    start: Int,
    state: AnalyzeState,
    gate: AnalyzeGate,
    actions: CapturesActions,
    thumbs: ThumbCache,
    askId: String?,
    onPage: (Int) -> Unit,
    onDelete: (String) -> Unit,
    modifier: Modifier,
) {
    val pager = rememberPagerState(start) { captures.size }
    var zoomed by remember { mutableStateOf(false) }
    var immersive by rememberSaveable { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf(askId) }
    var sentFor by rememberSaveable { mutableStateOf<String?>(null) }
    val page by rememberUpdatedState(onPage)
    val count by rememberUpdatedState(captures.size)
    LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect { if (it < count) page(it) } }
    val c = captures.getOrNull(pager.currentPage) ?: return
    // The result just decrypted for the capture sent from here opens as its report.
    LaunchedEffect(state.outcome, reports) {
        val job = state.outcome?.job ?: return@LaunchedEffect
        if (job.capture.isEmpty() || job.capture != sentFor) return@LaunchedEffect
        val r = reports.firstOrNull { it.capture == job.capture && it.job.submittedAt == job.submittedAt } ?: return@LaunchedEffect
        sentFor = null
        actions.dismiss()
        actions.openReport(r.id)
    }

    Column(modifier.fillMaxSize()) {
        HorizontalPager(pager, Modifier.fillMaxWidth().weight(1f), userScrollEnabled = !zoomed, key = { captures[it].id }) { page ->
            ZoomImage(captures[page], thumbs, actions, onZoom = { zoomed = it }, onTap = { immersive = !immersive })
        }
        if (immersive) return@Column
        val scroll = rememberScrollState()
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(kindText(c.kind)) + " · " + takenText(c.takenAt),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                )
                TextButton(onClick = { onDelete(c.id) }) { Text(stringResource(R.string.analyze_delete)) }
            }
            Vitals(c.vitals)
            if (sentFor == c.id) StatusLines(state, actions.cancel)
            if (!(state.busy && sentFor == c.id)) {
                Button(enabled = !state.busy, onClick = {
                    actions.dismiss()
                    asking = c.id
                }) { Text(stringResource(R.string.captures_analyze)) }
            }
            reports.filter { it.capture == c.id }.forEach { r ->
                Row(Modifier.fillMaxWidth().clickable { actions.openReport(r.id) }.padding(vertical = 8.dp)) {
                    JobLine(JobInfo(r.model, r.modality, r.job.submittedAt, resumed = false, capture = r.capture))
                }
            }
        }
    }

    val target = asking?.let { id -> captures.firstOrNull { it.id == id } }
    if (target != null) {
        AnalyzePrompt(target, state, gate, actions, onSent = { sentFor = target.id }, onDismiss = { asking = null })
    }
}

/** Pinch and pan once zoomed; a double tap toggles 1x and 2.5x; a single tap reports [onTap]. */
@Composable
private fun ZoomImage(c: Capture, thumbs: ThumbCache, actions: CapturesActions, onZoom: (Boolean) -> Unit, onTap: () -> Unit) {
    val full by produceState<ImageBitmap?>(null, c.id) { value = actions.image(c)?.asImageBitmap() }
    val img = full ?: thumbs.get(c.id)
    var scale by remember(c.id) { mutableFloatStateOf(1f) }
    var offset by remember(c.id) { mutableStateOf(Offset.Zero) }
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .pointerInput(c.id) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = {
                        scale = if (scale > 1f) 1f else 2.5f
                        offset = Offset.Zero
                        onZoom(scale > 1f)
                    },
                )
            }
            .pointerInput(c.id) {
                // One finger at 1x is left to the pager, so swiping still turns the page.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.count { it.pressed } > 1 || scale > 1f) {
                            scale = (scale * event.calculateZoom()).coerceIn(1f, 6f)
                            offset = if (scale == 1f) Offset.Zero else offset + event.calculatePan()
                            onZoom(scale > 1f)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        img?.let {
            Image(
                it,
                null,
                Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
                contentScale = ContentScale.Fit,
            )
        }
    }
}

@Composable
private fun Vitals(v: Map<String, Double>) {
    TwinVital.entries.forEach { t ->
        val x = v[t.key] ?: return@forEach
        Row(Modifier.fillMaxWidth()) {
            Text(t.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text("%.${t.digits}f %s".format(Locale.ROOT, x, t.unit), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Null when a job can be sent now. */
internal fun blockReason(s: AnalyzeState, g: AnalyzeGate, kind: CaptureKind): Fail? = when {
    !s.supported -> Fail.NO_FHE
    !g.enabled -> Fail.OFF
    g.offline -> Fail.OFFLINE
    !g.serverSet -> Fail.NO_SERVER
    !s.signedIn -> Fail.SIGNED_OUT
    s.keys == Keys.LOST -> Fail.KEYS_LOST
    s.keys != Keys.READY -> Fail.NO_KEYS
    else -> s.models.firstOrNull { it.id == kind.model }.let { m ->
        when {
            m == null || !m.available -> Fail.UNAVAILABLE
            else -> m.reason
        }
    }
}

private fun kindText(k: CaptureKind) = when (k) {
    CaptureKind.FACE -> R.string.analyze_model_face
    CaptureKind.EYE -> R.string.analyze_model_eye
    CaptureKind.SKIN -> R.string.analyze_model_skin
}

private fun takenText(ms: Long): String =
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT))

/** Decoded thumbnails, bounded by bytes. */
private class ThumbCache {
    private val lru = object : LruCache<String, ImageBitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    fun get(id: String): ImageBitmap? = lru.get(id)

    fun put(id: String, b: ImageBitmap) {
        lru.put(id, b)
    }
}
