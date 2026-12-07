package com.t1dm.feature.meals

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.t1dm.core.design.HapticEvent
import com.t1dm.core.design.rememberT1dmHaptics
import com.t1dm.core.model.MealPhotoRefusal
import com.t1dm.core.model.MealPhotoResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

private const val MIN_SCAN_MS = 1600L
private const val PREVIEW_PX = 1280

/** Fills the form only; never logs. A null gi leaves the caller's GI alone. */
@Composable
internal fun MealPhotoRow(
    analyze: suspend (Uri) -> MealPhotoResult,
    newPhotoUri: () -> Uri,
    release: () -> Unit,
    onPick: (grams: Double, gi: Double?) -> Unit,
) {
    val ctx = LocalContext.current
    val haptics = rememberT1dmHaptics()
    var shot by rememberSaveable { mutableStateOf<Uri?>(null) }
    var scanning by remember { mutableStateOf<Uri?>(null) }

    DisposableEffect(Unit) { onDispose { release() } }

    val take = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) scanning = shot
    }
    fun launchTake() {
        val u = newPhotoUri()
        shot = u
        take.launch(u)
    }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchTake()
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        scanning = uri
    }

    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            enabled = scanning == null,
            onClick = {
                haptics.perform(HapticEvent.Tap)
                val granted = ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                if (granted) launchTake() else askCamera.launch(Manifest.permission.CAMERA)
            },
        ) { Text(stringResource(R.string.meals_photo)) }
        OutlinedButton(
            enabled = scanning == null,
            onClick = {
                haptics.perform(HapticEvent.Tap)
                pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
        ) { Text(stringResource(R.string.meals_gallery)) }
    }

    scanning?.let { uri ->
        MealScanDialog(uri, analyze, onDismiss = { scanning = null }) { g, gi ->
            scanning = null
            onPick(g, gi)
        }
    }
}

/** Top dish first; the carbs model only when no dish model answered. */
private fun MealPhotoResult.Done.pick(): Pair<Double, Double?>? =
    dishes.firstOrNull()?.let { it.carbsG to it.gi } ?: carbsG?.let { it to null }

@Composable
private fun MealScanDialog(
    uri: Uri,
    analyze: suspend (Uri) -> MealPhotoResult,
    onDismiss: () -> Unit,
    onApply: (grams: Double, gi: Double?) -> Unit,
) {
    val ctx = LocalContext.current
    val haptics = rememberT1dmHaptics()
    val image by produceState<ImageBitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val src = ImageDecoder.createSource(ctx.contentResolver, uri)
                ImageDecoder.decodeBitmap(src) { dec, info, _ ->
                    val s = PREVIEW_PX.toFloat() / max(info.size.width, info.size.height)
                    if (s < 1f) dec.setTargetSize((info.size.width * s).roundToInt(), (info.size.height * s).roundToInt())
                }.asImageBitmap()
            }.getOrNull()
        }
    }
    var result by remember(uri) { mutableStateOf<MealPhotoResult?>(null) }
    LaunchedEffect(uri) {
        val t0 = System.currentTimeMillis()
        val r = runCatching { analyze(uri) }.getOrElse { MealPhotoResult.Refused(MealPhotoRefusal.FAILED) }
        delay((MIN_SCAN_MS - (System.currentTimeMillis() - t0)).coerceAtLeast(0))
        result = r
        haptics.perform(if (r is MealPhotoResult.Done && r.pick() != null) HapticEvent.Commit else HapticEvent.Warn)
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth().padding(16.dp),
        ) {
            Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.fillMaxWidth().heightIn(max = 480.dp).clip(RoundedCornerShape(16.dp))
                        .then(image?.let { Modifier.aspectRatio(it.width.toFloat() / it.height) } ?: Modifier.aspectRatio(1f)),
                ) {
                    image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                    ScanOverlay(done = result != null)
                }
                val r = result
                AnimatedVisibility(r != null, enter = fadeIn(tween(400))) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            r?.let { scanText(it) }.orEmpty(),
                            style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center,
                            color = if (r is MealPhotoResult.Refused) MaterialTheme.colorScheme.error else Color.Unspecified,
                            modifier = Modifier.padding(top = 16.dp),
                        )
                        Button(
                            onClick = {
                                haptics.perform(HapticEvent.Tap)
                                val p = (r as? MealPhotoResult.Done)?.pick()
                                if (p != null) onApply(p.first, p.second) else onDismiss()
                            },
                            modifier = Modifier.padding(top = 12.dp),
                        ) { Text(stringResource(android.R.string.ok)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun scanText(r: MealPhotoResult): String = when (r) {
    is MealPhotoResult.Refused -> stringResource(
        when (r.reason) {
            MealPhotoRefusal.NO_MODEL -> R.string.meals_photo_no_model
            MealPhotoRefusal.UNREADABLE -> R.string.meals_photo_unreadable
            MealPhotoRefusal.FAILED -> R.string.meals_photo_failed
        },
    )
    is MealPhotoResult.Done -> {
        val d = r.dishes.firstOrNull()
        val g = r.carbsG
        when {
            d != null -> stringResource(R.string.meals_photo_detected, d.name, (d.prob * 100).roundToInt(), r.millis)
            g != null -> stringResource(R.string.meals_photo_estimated, g.roundToInt(), r.millis)
            else -> stringResource(R.string.meals_photo_none)
        }
    }
}

/** Sweeping scan band, grid and corner brackets; fades out once [done]. */
@Composable
private fun ScanOverlay(done: Boolean) {
    val accent = MaterialTheme.colorScheme.primary
    val t = rememberInfiniteTransition(label = "scan")
    val sweep by t.animateFloat(
        0f, 1f, infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Reverse), label = "sweep",
    )
    val pulse by t.animateFloat(0.4f, 1f, infiniteRepeatable(tween(500), RepeatMode.Reverse), label = "pulse")
    val shown by animateFloatAsState(if (done) 0f else 1f, tween(500), label = "shown")
    if (shown <= 0f) return
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Color.Black.copy(alpha = 0.25f * shown))
        grid(accent.copy(alpha = 0.18f * shown))
        val y = sweep * size.height
        val band = size.height * 0.22f
        drawRect(
            Brush.verticalGradient(listOf(Color.Transparent, accent.copy(alpha = 0.45f * shown)), y - band, y),
            Offset(0f, y - band), Size(size.width, band),
        )
        drawLine(accent.copy(alpha = shown), Offset(0f, y), Offset(size.width, y), 3.dp.toPx())
        brackets(accent.copy(alpha = pulse * shown))
    }
}

private fun DrawScope.grid(color: Color) {
    val step = size.minDimension / 8f
    var x = step
    while (x < size.width) { drawLine(color, Offset(x, 0f), Offset(x, size.height), 1f); x += step }
    var y = step
    while (y < size.height) { drawLine(color, Offset(0f, y), Offset(size.width, y), 1f); y += step }
}

private fun DrawScope.brackets(color: Color) {
    val m = 16.dp.toPx()
    val l = size.minDimension * 0.12f
    val w = size.width - m
    val h = size.height - m
    val sw = 4.dp.toPx()
    listOf(
        Offset(m, m) to Offset(1f, 1f), Offset(w, m) to Offset(-1f, 1f),
        Offset(m, h) to Offset(1f, -1f), Offset(w, h) to Offset(-1f, -1f),
    ).forEach { (c, d) ->
        drawLine(color, c, Offset(c.x + d.x * l, c.y), sw)
        drawLine(color, c, Offset(c.x, c.y + d.y * l), sw)
    }
}
