package com.polyphemus.app.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat

internal const val STEPS_PERMISSION = Manifest.permission.ACTIVITY_RECOGNITION

internal fun Context.stepsGranted(): Boolean =
    ContextCompat.checkSelfPermission(this, STEPS_PERMISSION) == PackageManager.PERMISSION_GRANTED
