package com.t1dm.feature.meals

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AssistChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.t1dm.core.design.HapticEvent
import com.t1dm.core.design.rememberT1dmHaptics
import com.t1dm.core.model.MealPhotoRefusal
import com.t1dm.core.model.MealPhotoResult
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Fills the form only; never logs. A null [gi] leaves the caller's GI alone. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MealPhotoRow(
    analyze: suspend (Uri) -> MealPhotoResult,
    newPhotoUri: () -> Uri,
    release: () -> Unit,
    onPick: (grams: Double, gi: Double?) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = rememberT1dmHaptics()
    var result by remember { mutableStateOf<MealPhotoResult?>(null) }
    var running by remember { mutableStateOf(false) }
    var shot by rememberSaveable { mutableStateOf<Uri?>(null) }

    DisposableEffect(Unit) { onDispose { release() } }

    fun run(uri: Uri) {
        running = true
        scope.launch {
            result = runCatching { analyze(uri) }.getOrElse { MealPhotoResult.Refused(MealPhotoRefusal.FAILED) }
            running = false
            haptics.perform(if (result is MealPhotoResult.Done) HapticEvent.Commit else HapticEvent.Warn)
        }
    }

    val take = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) shot?.let(::run)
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
        uri?.let(::run)
    }

    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            enabled = !running,
            onClick = {
                haptics.perform(HapticEvent.Tap)
                val granted = ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                if (granted) launchTake() else askCamera.launch(Manifest.permission.CAMERA)
            },
        ) { Text(stringResource(R.string.meals_photo)) }
        OutlinedButton(
            enabled = !running,
            onClick = {
                haptics.perform(HapticEvent.Tap)
                pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
        ) { Text(stringResource(R.string.meals_gallery)) }
    }
    if (running) {
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
        return
    }
    when (val r = result) {
        null -> {}
        is MealPhotoResult.Refused -> Text(
            stringResource(
                when (r.reason) {
                    MealPhotoRefusal.NO_MODEL -> R.string.meals_photo_no_model
                    MealPhotoRefusal.UNREADABLE -> R.string.meals_photo_unreadable
                    MealPhotoRefusal.FAILED -> R.string.meals_photo_failed
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
        is MealPhotoResult.Done -> {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                r.carbsG?.let { g ->
                    AssistChip(
                        onClick = { haptics.perform(HapticEvent.Tap); onPick(g, null) },
                        label = { Text(stringResource(R.string.meals_photo_estimate, g.roundToInt())) },
                    )
                }
                r.dishes.forEach { d ->
                    AssistChip(
                        onClick = { haptics.perform(HapticEvent.Tap); onPick(d.carbsG, d.gi) },
                        label = {
                            Text(
                                stringResource(
                                    R.string.meals_photo_dish,
                                    d.name,
                                    (d.prob * 100).roundToInt(),
                                    d.carbsG.roundToInt(),
                                ),
                            )
                        },
                    )
                }
            }
            Text(
                if (r.dishes.isEmpty() && r.carbsG == null) {
                    stringResource(R.string.meals_photo_none)
                } else {
                    "${r.millis} ms"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
