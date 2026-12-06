package com.t1dm.core.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.t1dm.core.i18n.resolve
import com.t1dm.core.model.UiText

@Composable
@ReadOnlyComposable
fun UiText.text(): String {
    LocalConfiguration.current
    return resolve(LocalContext.current.resources)
}
