package com.polyphemus.feature.exercise

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.polyphemus.core.design.LocalPolyphemusSemantics
import com.polyphemus.core.model.TrackPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.MapTileProviderBasic
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Point
import org.osmdroid.views.MapView
import org.osmdroid.views.Projection
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.ScaleBarOverlay
import java.io.File

/** MapView is an opaque self-drawing ViewGroup holding a tile thread; onDetach is not optional. */
@Composable
fun ExerciseMap(
    track: List<TrackPoint>,
    modifier: Modifier = Modifier,
    cursor: TrackFix? = null,
    /** False: no tile request at all; tiles already cached still draw, the rest is plain. */
    tiles: Boolean = false,
) {
    val context = LocalContext.current
    // Composable-only getters, unreachable from `update`; the Int is what crosses.
    val ink = MaterialTheme.colorScheme.primary.toArgb()
    // Not the track's ink: a puck the colour of the line under it vanishes into it.
    val puckInk = LocalPolyphemusSemantics.current.secondary.toArgb()
    val plainArgb = MaterialTheme.colorScheme.surfaceContainerHighest.toArgb()
    val gridArgb = MaterialTheme.colorScheme.outlineVariant.toArgb()
    val labelArgb = MaterialTheme.colorScheme.onSurface.toArgb()
    val dpPx = LocalDensity.current.density

    val host = remember(context) { MapHost(context) }
    val tilesNow by rememberUpdatedState(tiles)
    DisposableEffect(host) { onDispose { host.release() } }
    // Read at open: the provider must know before the MapView's first draw asks for a tile.
    LaunchedEffect(host) { host.open(tilesNow) }

    val points = remember(track) { track.map { GeoPoint(it.lat, it.lon) } }
    val map = host.map
    if (map == null) {
        Box(modifier)
        return
    }

    // Constructed without the map: handed one, osmdroid attaches an info window, inflates a layout.
    val line = remember(map) {
        Polyline().also {
            it.outlinePaint.isAntiAlias = true
            map.overlays.add(it)
        }
    }

    // After the polyline, so the dot draws over it.
    val dot = remember(map) { CursorOverlay().also { map.overlays.add(it) } }

    val scale = remember(map) { ScaleBarOverlay(map).apply { setAlignBottom(true) } }
    val loading = remember(map) { map.overlayManager.tilesOverlay.let { it.loadingBackgroundColor to it.loadingLineColor } }
    LaunchedEffect(map, tiles, plainArgb, gridArgb, labelArgb) {
        map.setUseDataConnection(tiles)
        // osmdroid's loading pattern is a tile grid; recoloured, it is the plain backdrop.
        map.overlayManager.tilesOverlay.loadingBackgroundColor = if (tiles) loading.first else plainArgb
        map.overlayManager.tilesOverlay.loadingLineColor = if (tiles) loading.second else gridArgb
        scale.barPaint.color = labelArgb
        scale.textPaint.color = labelArgb
        map.overlays.remove(scale)
        if (!tiles) map.overlays.add(scale)
        map.invalidate()
    }
    val cursorPoint = remember(cursor) { cursor?.let { GeoPoint(it.lat, it.lon) } }

    // Fitting before measurement lands on a zero-sized viewport; registered once, not from update.
    val latest by rememberUpdatedState(points)
    // One-shot, and a plain holder so setting it cannot invalidate composition.
    val fitted = remember(map, points) { booleanArrayOf(false) }
    DisposableEffect(map) {
        val fit = MapView.OnFirstLayoutListener { _, _, _, _, _ ->
            if (!fitted[0] && latest.isNotEmpty()) {
                fitTo(map, latest)
                fitted[0] = true
            }
        }
        map.addOnFirstLayoutListener(fit)
        onDispose { map.removeOnFirstLayoutListener(fit) }
    }

    // Not in update: setPoints rebuilds a LinearRing per call, and update runs on cursor moves.
    LaunchedEffect(map, points, ink) {
        line.setPoints(points)
        line.outlinePaint.color = ink
        line.outlinePaint.strokeWidth = TRACK_WIDTH_PX
        map.invalidate()
    }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, map) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> map.onResume()
                Lifecycle.Event.ON_PAUSE -> map.onPause()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    AndroidView(
        factory = { map },
        modifier = modifier,
        update = { view ->
            dot.at = cursorPoint
            dot.fillArgb = puckInk
            dot.dpPx = dpPx
            if (!fitted[0] && view.width > 0 && view.height > 0 && points.isNotEmpty()) {
                fitTo(view, points)
                fitted[0] = true
            }
            // Deliberately no camera follow on a cursor change.
            view.invalidate()
        },
    )
}

/** Overlay, not Marker: Marker(mapView) inflates an info-window layout; draws through this one. */
private class CursorOverlay : Overlay() {
    var at: GeoPoint? = null
    var fillArgb: Int = 0
    var dpPx: Float = 1f

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = CURSOR_RING_ARGB
    }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = CURSOR_EDGE_ARGB
    }
    private val px = Point()

    override fun draw(canvas: Canvas, projection: Projection) {
        val p = at ?: return
        projection.toPixels(p, px)
        val x = px.x.toFloat()
        val y = px.y.toFloat()
        val r = CURSOR_RADIUS_DP * dpPx
        val ringW = CURSOR_RING_DP * dpPx
        val edgeW = CURSOR_EDGE_DP * dpPx
        fill.color = fillArgb
        ring.strokeWidth = ringW
        edge.strokeWidth = edgeW
        canvas.drawCircle(x, y, r, fill)
        canvas.drawCircle(x, y, r + ringW / 2f, ring)
        canvas.drawCircle(x, y, r + ringW + edgeW / 2f, edge)
    }
}

private const val CURSOR_RADIUS_DP = 8f
private const val CURSOR_RING_DP = 2f
private const val CURSOR_EDGE_DP = 1f

/** Raw white and black, outside the palette: they separate the puck from raster, not surface. */
private val CURSOR_RING_ARGB = 0xFFFFFFFF.toInt()
private val CURSOR_EDGE_ARGB = 0x99000000.toInt()

/** Provider built on IO, opens osmdroid's SQLite store; handover locks against release. */
private class MapHost(private val context: Context) {
    var map by mutableStateOf<MapView?>(null)
        private set

    private var provider: MapTileProviderBasic? = null
    private var released = false

    suspend fun open(tiles: Boolean) {
        withContext(Dispatchers.IO) { adopt(newTileProvider(context.applicationContext, tiles)) }
        // Under the lock too, so this and [release] cannot both detach the same provider.
        synchronized(this) {
            val tiles = provider ?: return
            map = newMapView(context, tiles)
        }
    }

    fun release() {
        synchronized(this) {
            released = true
            val view = map
            if (view != null) {
                view.onPause()
                view.onDetach()
            } else {
                provider?.detach()
            }
            provider = null
        }
    }

    private fun adopt(built: MapTileProviderBasic) {
        synchronized(this) {
            if (released) {
                built.detach()
            } else {
                provider = built
            }
        }
    }
}

/** Mandatory user agent: the OSM tile servers refuse an unnamed client. */
private fun newTileProvider(app: Context, tiles: Boolean): MapTileProviderBasic {
    Configuration.getInstance().apply {
        userAgentValue = app.packageName
        val base = File(app.cacheDir, "osmdroid")
        osmdroidBasePath = base
        osmdroidTileCache = File(base, "tiles").also { it.mkdirs() }
    }
    // Off skips the downloader module outright; the cache modules still answer.
    return MapTileProviderBasic(app, TileSourceFactory.MAPNIK).apply { setUseDataConnection(tiles) }
}

/** The tile source rides on the provider; setting it again here clears a cache never filled. */
private fun newMapView(context: Context, tiles: MapTileProviderBasic) = MapView(context, tiles).apply {
    setMultiTouchControls(true)
    zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
}

private fun fitTo(map: MapView, points: List<GeoPoint>) {
    if (points.isEmpty()) return
    val box = BoundingBox.fromGeoPoints(points)
    // A zero-span box asks osmdroid for infinite zoom.
    if (box.latitudeSpan <= 0.0 || box.longitudeSpanWithDateLine <= 0.0) {
        map.controller.setZoom(STILL_ZOOM)
        map.controller.setCenter(points.first())
    } else {
        map.zoomToBoundingBox(box, false, TRACK_PAD_PX)
    }
}

/** Street level. */
private const val STILL_ZOOM = 17.0

private const val TRACK_PAD_PX = 48

/** osmdroid paints in raw pixels, not dp. */
private const val TRACK_WIDTH_PX = 8f
