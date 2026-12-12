package com.polyphemus.core.design

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.polyphemus.core.model.BackendId
import com.polyphemus.core.model.TwinVital

@Composable
fun BackendId.label(): String = when (this) {
    BackendId.EXECUTORCH_XNNPACK_FP32 -> "XNNPACK CPU | fp32"
    BackendId.STUB -> stringResource(R.string.design_backend_stub)
    BackendId.UNKNOWN -> stringResource(R.string.design_backend_unknown)
}

@StringRes
fun TwinVital.labelRes(): Int = when (this) {
    TwinVital.HEART_RATE -> R.string.design_vital_hr
    TwinVital.RMSSD -> R.string.design_vital_rmssd
    TwinVital.RESP_RATE -> R.string.design_vital_resp
    TwinVital.TREMOR -> R.string.design_vital_tremor
    TwinVital.BLINK_RATE -> R.string.design_vital_blinks
    TwinVital.PERCLOS -> R.string.design_vital_perclos
}
