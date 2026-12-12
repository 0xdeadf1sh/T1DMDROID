package com.polyphemus.feature.analyze

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.Executors
import kotlin.math.min
import androidx.compose.ui.geometry.Size as GeoSize

/** One still: JPEG bytes when CameraX gave a JPEG, else a bitmap; [rotation] turns it upright. */
class CameraShot(val jpeg: ByteArray?, val bitmap: Bitmap?, val rotation: Int)

/** Still capture through CameraX, 4:3 at up to ~12 MP; [square] draws the tongue guide. */
@Composable
fun AnalyzeCamera(
    front: Boolean,
    square: Boolean,
    onCaptured: (CameraShot) -> Unit,
    onError: (Int) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }
    if (!granted) {
        Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.analyze_camera_denied))
            Button(onClick = { ask.launch(Manifest.permission.CAMERA) }) { Text(stringResource(R.string.analyze_camera_allow)) }
            OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.analyze_cancel)) }
        }
        return
    }
    val owner = LocalLifecycleOwner.current
    val fail = onError
    var useFront by remember { mutableStateOf(front) }
    val capture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(
                        ResolutionStrategy(Size(4000, 3000), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
                    )
                    .build(),
            )
            .build()
    }
    val executor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) { onDispose { executor.shutdown() } }
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FIT_CENTER } }
    var busy by remember { mutableStateOf(false) }
    var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    LaunchedEffect(Unit) {
        provider = runCatching { ProcessCameraProvider.awaitInstance(context) }.getOrElse {
            onError(R.string.analyze_fail_camera)
            null
        }
    }
    DisposableEffect(provider, useFront) {
        val p = provider
        if (p != null) {
            val preview = Preview.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build(),
                )
                .build()
                .also { it.setSurfaceProvider(previewView.surfaceProvider) }
            val selector = if (useFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            p.unbindAll()
            runCatching { p.bindToLifecycle(owner, selector, preview, capture) }
                .onFailure { onError(R.string.analyze_fail_camera) }
        }
        onDispose { p?.unbindAll() }
    }
    Box(modifier.fillMaxSize()) {
        AndroidView({ previewView }, Modifier.fillMaxSize())
        if (square) {
            TongueGuide(Modifier.fillMaxSize())
            Text(
                stringResource(R.string.analyze_camera_tongue),
                color = Color.White,
                modifier = Modifier.align(Alignment.TopCenter).padding(16.dp),
            )
        }
        Row(
            Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        ) {
            OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.analyze_cancel)) }
            OutlinedButton(enabled = !busy, onClick = { useFront = !useFront }) { Text(stringResource(R.string.analyze_camera_flip)) }
            Button(
                enabled = !busy,
                onClick = {
                    busy = true
                    capture.takePicture(
                        executor,
                        object : ImageCapture.OnImageCapturedCallback() {
                            override fun onCaptureSuccess(image: ImageProxy) {
                                val shot = runCatching {
                                    image.use { img ->
                                        val rotation = img.imageInfo.rotationDegrees
                                        if (img.format == ImageFormat.JPEG) {
                                            val buf = img.planes[0].buffer
                                            CameraShot(ByteArray(buf.remaining()).also { buf.get(it) }, null, rotation)
                                        } else {
                                            CameraShot(null, img.toBitmap(), rotation)
                                        }
                                    }
                                }
                                busy = false
                                shot.onSuccess(onCaptured).onFailure { fail(R.string.analyze_fail_capture) }
                            }

                            override fun onError(exception: ImageCaptureException) {
                                busy = false
                                fail(R.string.analyze_fail_capture)
                            }
                        },
                    )
                },
            ) { Text(stringResource(R.string.analyze_camera_shoot)) }
        }
    }
}

/** Outer square: the crop, side = frame's shorter side. Inner: the tongue box, side / 1.35. */
@Composable
private fun TongueGuide(modifier: Modifier) {
    Canvas(modifier) {
        // FIT_CENTER shows the whole 3:4 portrait frame; the guide is drawn on it, not on the view.
        val frameW = min(size.width, size.height * 3f / 4f)
        val frameH = frameW * 4f / 3f
        val outer = min(frameW, frameH)
        val inner = outer / 1.35f
        val c = Offset(size.width / 2f, size.height / 2f)
        drawRect(Color.White, Offset(c.x - outer / 2f, c.y - outer / 2f), GeoSize(outer, outer), style = Stroke(2.dp.toPx()))
        drawRect(
            Color.White,
            Offset(c.x - inner / 2f, c.y - inner / 2f),
            GeoSize(inner, inner),
            style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 12f))),
        )
    }
}
